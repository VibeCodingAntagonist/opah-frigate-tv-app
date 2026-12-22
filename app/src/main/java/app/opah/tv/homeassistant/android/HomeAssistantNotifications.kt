package app.opah.tv.homeassistant.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.opah.tv.R
import app.opah.tv.data.model.AppSettings
import app.opah.tv.homeassistant.*
import app.opah.tv.notifications.AndroidNotificationIdentity
import app.opah.tv.notifications.android.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.HttpUrl
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

internal enum class HomeAssistantActionResult(val message: String) {
    READY("Choose Send request to continue"),
    SENT("Request sent — Home Assistant decides what happens next"),
    UNCERTAIN("Request may have been sent — check Home Assistant"),
    UNAVAILABLE("This Home Assistant action is no longer available"),
    NEEDS_PIN("Enter the Opah PIN to send this request"),
    PIN_REJECTED("The PIN did not work"),
    INVALID_REPLY("Enter a reply"),
    OPENED("Link opened"),
    NO_HANDLER("Open this address on another device"),
    PLAYED("Clip finished"),
    CLIP_UNAVAILABLE("This clip could not be played"),
    READ("Message read"),
    SILENT("This TV could not read the message aloud"),
}

internal class HomeAssistantActionDetails(
    val title: String,
    val isReply: Boolean,
    val host: String?,
    val dashboard: Boolean,
    val clip: Boolean,
    val readText: String?,
)

internal class HomeAssistantNotifications(
    context: Context,
    private val store: HomeAssistantSessionStore,
    private val overlays: TvAlertOverlayPresenter,
    private val appearance: Flow<AppSettings>,
    private val richPolicy: () -> HomeAssistantRichPolicy = { HomeAssistantRichPolicy() },
    private val connected: () -> Boolean = { false },
    private val api: HomeAssistantApiClient = HomeAssistantApiClient(),
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val openAction: (String) -> Unit = { HomeAssistantActionIntents.open(context, it, overlay = true) },
    private val disclosure: () -> HomeAssistantDisclosure,
    private val pause: app.opah.tv.notifications.NotificationPauseGate = app.opah.tv.notifications.NotificationPauseGate.NONE,
    private val verifyActionPin: suspend (CharArray) -> Long? = { null },
    private val speaker: HomeAssistantSpeaker = HomeAssistantSpeechPlayer(context),
    private val localHour: () -> Int = { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) },
) : HomeAssistantNotificationSink {
    private val context = context.applicationContext
    private val notifications = NotificationManagerCompat.from(this.context)
    private val epoch = AtomicLong()
    private val lock = Any()
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val images = HomeAssistantImages(api.client)
    private val book = HomeAssistantNoticeBook()
    private val pending = linkedMapOf<String, String>()
    private val resources = mutableMapOf<String, Resources>()
    private class Resources(val expires: Runnable, val presentationRevision: Long, val authority: String?) {
        var image: Job? = null
        var call: Call? = null
        var playback: Job? = null
        var speech: Job? = null
    }

    // Text-only entry points cannot confer a registration capability.
    override suspend fun show(server: String, message: HomeAssistantMessage.Show) = present(server, null, message)
    override suspend fun show(session: HomeAssistantSession, message: HomeAssistantMessage.Show) =
        present(session.server, homeAssistantRegistrationKey(session), message)

    private suspend fun present(server: String, origin: String?, message: HomeAssistantMessage.Show): Boolean {
        val admission = pause.snapshot()
        if (admission.paused) return false
        val key = homeAssistantNotificationKey(server, message.tag)
        val delivery = UUID.randomUUID().toString()
        val received = now()
        val expected = epoch.get()
        synchronized(lock) {
            pending[key] = delivery
            while (pending.size > 32) pending.remove(pending.keys.first())
        }
        val theme = readTvAlertOverlayAppearance(appearance)
        synchronized(lock) {
            val session = session(server) ?: return false
            if (!pause.snapshot().permits(admission.revision) || epoch.get() != expected || pending[key] != delivery || !canPost()) {
                if (pending[key] == delivery) pending.remove(key)
                return false
            }
            val notice = homeAssistantNotice(message, session.showDetails, disclosure()) ?: return false
            val policy = richPolicy()
            val bound = origin != null && origin == homeAssistantRegistrationKey(session)
            if (origin != null && !bound) return false
            val retained = if (bound && notice.details) message.copy(actions = policy.buttons(session, message))
                else message.copy(image = null, video = null, actions = emptyList())
            val (entry, removed) = book.put(key, homeAssistantRegistrationKey(session), policy.epoch, retained, received)
            pending[key] = entry.id
            removed.forEach { release(it, cancelNotification = it.key != key) }
            val expires = Runnable { synchronized(lock) { book.remove(entry.id)?.let { release(it) } } }
            resources[entry.id] = Resources(expires, admission.revision, policy.imageAuthority)
            handler.postDelayed(expires, (entry.expiresAt - now()).coerceAtLeast(0))
            val buttons = if (bound && notice.details && connected()) {
                entry.message.actions.mapIndexedNotNull { index, action ->
                    if (!policy.canOfferAction(action)) return@mapIndexedNotNull null
                    val ticket = entry.ticket(index)
                    TvAlertOverlayButton(ACTION_KINDS[index], action.title, ticket) {
                        synchronized(lock) {
                            if (actionStatus(ticket) != HomeAssistantActionResult.UNAVAILABLE) openAction(ticket)
                        }
                    }
                }
            } else emptyList()
            publish(entry, session, theme, notice, buttons, null, expected, updateOnly = false)
            if (bound && notice.details && connected() && policy.canReadAutomatically(session, message, localHour()) &&
                resources.values.none { it.speech != null }) {
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    val owner = currentCoroutineContext().job
                    try {
                        speakWhile(message.body) {
                            synchronized(lock) {
                                val current = richPolicy()
                                val registered = session(server)
                                registered != null && connected() && valid(entry, expected, true) &&
                                    current.imageAuthority == policy.imageAuthority &&
                                    current.canReadAutomatically(registered, message, localHour())
                            }
                        }
                    } finally {
                        synchronized(lock) { resources[entry.id]?.takeIf { it.speech === owner }?.speech = null }
                    }
                }
                resources[entry.id]?.speech = job
                job.start()
            }
            if (bound && notice.details && session.showImages && policy.images != HomeAssistantImageDisclosure.NONE && message.image != null && connected()) {
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    synchronized(lock) {
                        if (!valid(entry, expected, notice.details) || richPolicy().images != policy.images ||
                            richPolicy().imageAuthority != policy.imageAuthority) return@launch
                    }
                    val bitmap = images.fetch(session, message.image, policy.images) ?: return@launch
                    synchronized(lock) {
                        if (valid(entry, expected, notice.details) && richPolicy().images == policy.images &&
                            richPolicy().imageAuthority == policy.imageAuthority && session(server)?.showImages == true)
                            publish(entry, session, theme, notice, buttons, bitmap, expected, updateOnly = true, imagePolicy = policy)
                    }
                }
                resources[entry.id]?.image = job
                job.start()
            }
            return true
        }
    }

    @SuppressLint("MissingPermission")
    private fun publish(entry: HomeAssistantNoticeBook.Entry, session: HomeAssistantSession, theme: AppSettings,
        notice: HomeAssistantNotice, buttons: List<TvAlertOverlayButton>, bitmap: Bitmap?, expected: Long, updateOnly: Boolean,
        imagePolicy: HomeAssistantRichPolicy? = null) {
        if (!valid(entry, expected, notice.details)) return
        AndroidNotificationChannels.create(context)
        val builder = NotificationCompat.Builder(context, AndroidNotificationChannels.HOME_ASSISTANT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notifications).setContentTitle(notice.title).setContentText(notice.body)
            .setOnlyAlertOnce(true).setSilent(updateOnly).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setTimeoutAfter((entry.expiresAt - now()).coerceAtLeast(1))
            .setDeleteIntent(HomeAssistantActionIntents.dismiss(context, entry.id))
            .extend(NotificationCompat.TvExtender().setChannelId(AndroidNotificationChannels.HOME_ASSISTANT_CHANNEL_ID).setSuppressShowOverApps(true))
        if (bitmap == null) builder.setStyle(NotificationCompat.BigTextStyle().bigText(notice.body)) else {
            builder.setLargeIcon(bitmap).setStyle(NotificationCompat.BigPictureStyle().bigPicture(bitmap).setSummaryText(notice.body))
        }
        buttons.forEach { button ->
            builder.addAction(0, button.label, HomeAssistantActionIntents.pending(context, button.binding))
        }
        val revision = resources[entry.id]?.presentationRevision ?: return
        if (pause.withPermit(revision) { notifications.notify(entry.key, NOTIFICATION_ID, builder.build()); true } != true) return
        overlays.showHomeAssistant(session.server, entry.message.tag, AndroidNotificationIdentity(entry.key, NOTIFICATION_ID),
            notice.title, notice.body, theme, bitmap, buttons, onDismiss = { dismiss(entry.id) }, updateOnly = updateOnly) {
            synchronized(lock) {
                val current = richPolicy()
                valid(entry, expected, notice.details) && (bitmap == null || imagePolicy != null && current.images == imagePolicy.images &&
                    current.imageAuthority == imagePolicy.imageAuthority) &&
                    buttons.all { actionStatus(it.binding) != HomeAssistantActionResult.UNAVAILABLE }
            }
        }
    }

    fun actionStatus(ticket: String): HomeAssistantActionResult = synchronized(lock) { actionStatusLocked(ticket) }

    private fun actionStatusLocked(ticket: String, verifiedEpoch: Long? = null, playback: Job? = null): HomeAssistantActionResult {
        val session = runCatching { store.read() }.getOrNull() ?: return HomeAssistantActionResult.UNAVAILABLE
        val policy = richPolicy()
        if (!session.enabled || !session.showDetails || !connected() ||
            disclosure() != HomeAssistantDisclosure.DETAILS || !canPost()) return HomeAssistantActionResult.UNAVAILABLE
        val (entry, action) = book.action(ticket, now(), homeAssistantRegistrationKey(session), policy.epoch)
            ?: return HomeAssistantActionResult.UNAVAILABLE
        if (!policy.canOfferAction(action)) return HomeAssistantActionResult.UNAVAILABLE
        val owner = resources[entry.id] ?: return HomeAssistantActionResult.UNAVAILABLE
        if (!pause.snapshot().permits(owner.presentationRevision) || owner.playback !== playback) return HomeAssistantActionResult.UNAVAILABLE
        if (action.local != null && owner.authority != policy.imageAuthority) return HomeAssistantActionResult.UNAVAILABLE
        val enabled = when (action.local) {
            HomeAssistantLocalAction.PLAY_CLIP -> session.allowClips
            HomeAssistantLocalAction.READ_ALOUD -> session.speech != HomeAssistantSpeech.OFF
            null -> session.allowActions
        }
        if (!enabled) return HomeAssistantActionResult.UNAVAILABLE
        if (pending[entry.key] != entry.id) return HomeAssistantActionResult.UNAVAILABLE
        return if (policy.requiresPin(action) && verifiedEpoch != policy.epoch) {
            HomeAssistantActionResult.NEEDS_PIN
        } else HomeAssistantActionResult.READY
    }

    fun actionDetails(ticket: String): HomeAssistantActionDetails? = synchronized(lock) {
        if (actionStatusLocked(ticket) == HomeAssistantActionResult.UNAVAILABLE) return null
        val session = runCatching { store.read() }.getOrNull() ?: return null
        val (entry, action) = book.action(ticket, now(), homeAssistantRegistrationKey(session), richPolicy().epoch) ?: return null
        val host = action.link?.let { it.resolve(session.server)?.host ?: return null }
        HomeAssistantActionDetails(action.title, action.isReply, host, action.link?.isDashboard == true,
            action.local == HomeAssistantLocalAction.PLAY_CLIP,
            entry.message.body.takeIf { action.local == HomeAssistantLocalAction.READ_ALOUD })
    }

    /** Consume before submission; no queue, automatic retry, or implied automation confirmation. */
    suspend fun executeAction(
        ticket: String,
        pin: CharArray? = null,
        reply: String? = null,
        playClip: (suspend (ByteArray, () -> Boolean) -> Boolean)? = null,
        openLink: ((HttpUrl) -> Boolean)? = null,
    ): HomeAssistantActionResult {
        val verifiedEpoch = try {
            val expectedEpoch = synchronized(lock) {
                when (val status = actionStatusLocked(ticket)) {
                    HomeAssistantActionResult.READY -> null
                    HomeAssistantActionResult.NEEDS_PIN -> {
                        if (pin == null) return status
                        richPolicy().epoch
                    }
                    else -> return status
                }
            }
            if (expectedEpoch == null) null else {
                val verified = verifyActionPin(requireNotNull(pin)) ?: return HomeAssistantActionResult.PIN_REJECTED
                if (verified != expectedEpoch) return HomeAssistantActionResult.UNAVAILABLE
                verified
            }
        } finally {
            pin?.fill('\u0000')
        }
        currentCoroutineContext().ensureActive()
        if (reply == null) {
            val details = actionDetails(ticket) ?: return HomeAssistantActionResult.UNAVAILABLE
            if (details.clip && playClip != null) return play(ticket, verifiedEpoch, playClip)
            if (details.readText != null) return read(ticket, verifiedEpoch)
        }
        val prepared = synchronized(lock) {
            val admission = actionStatusLocked(ticket, verifiedEpoch)
            if (admission != HomeAssistantActionResult.READY) return admission
            val session = runCatching { store.read() }.getOrNull() ?: return HomeAssistantActionResult.UNAVAILABLE
            val (entry, action) = book.action(ticket, now(), homeAssistantRegistrationKey(session), richPolicy().epoch) ?: return HomeAssistantActionResult.UNAVAILABLE
            if (action.local != null) return HomeAssistantActionResult.UNAVAILABLE
            if (action.id == "URI") {
                val destination = action.link?.resolve(session.server) ?: return HomeAssistantActionResult.UNAVAILABLE
                if (reply != null || openLink == null) return HomeAssistantActionResult.UNAVAILABLE
                // The activity can still show the address while this notice is valid if no browser exists.
                if (!openLink(destination)) return HomeAssistantActionResult.NO_HANDLER
                book.remove(entry.id)?.let { release(it) }
                return HomeAssistantActionResult.OPENED
            }
            if (action.isReply && !validHomeAssistantReply(reply)) return HomeAssistantActionResult.INVALID_REPLY
            if (!action.isReply && reply != null) return HomeAssistantActionResult.UNAVAILABLE
            val call = api.notificationActionCall(session, entry.message, action, reply)
            if (!book.consume(entry)) return HomeAssistantActionResult.UNAVAILABLE
            resources[entry.id]?.apply { image?.cancel(); this.call = call }
            notifications.cancel(entry.key, NOTIFICATION_ID)
            overlays.dismiss(AndroidNotificationIdentity(entry.key, NOTIFICATION_ID))
            entry to call
        }
        return try {
            if (api.sendNotificationAction(prepared.second)) HomeAssistantActionResult.SENT else HomeAssistantActionResult.UNCERTAIN
        } finally { synchronized(lock) { book.remove(prepared.first.id)?.let { release(it) } } }
    }

    private suspend fun speakWhile(text: String, allowed: () -> Boolean): Boolean = coroutineScope {
        if (!allowed()) return@coroutineScope false
        val owner = currentCoroutineContext().job
        val guard = launch {
            while (isActive) {
                delay(300)
                if (!allowed()) { owner.cancel(); break }
            }
        }
        try { speaker.read(text, allowed) } finally { guard.cancel() }
    }

    private suspend fun read(ticket: String, verifiedEpoch: Long?): HomeAssistantActionResult = coroutineScope {
        val job = currentCoroutineContext().job
        val entry = synchronized(lock) {
            val status = actionStatusLocked(ticket, verifiedEpoch)
            if (status != HomeAssistantActionResult.READY) return@coroutineScope status
            val session = store.read() ?: return@coroutineScope HomeAssistantActionResult.UNAVAILABLE
            val (entry, action) = book.action(ticket, now(), homeAssistantRegistrationKey(session), richPolicy().epoch)
                ?: return@coroutineScope HomeAssistantActionResult.UNAVAILABLE
            if (action.local != HomeAssistantLocalAction.READ_ALOUD || !entry.message.spoken)
                return@coroutineScope HomeAssistantActionResult.UNAVAILABLE
            if (resources.values.any { it.speech != null }) return@coroutineScope HomeAssistantActionResult.SILENT
            resources.getValue(entry.id).speech = job
            entry
        }
        try {
            val finished = speakWhile(entry.message.body) {
                job.isActive && synchronized(lock) {
                    actionStatusLocked(ticket, verifiedEpoch) == HomeAssistantActionResult.READY
                }
            }
            synchronized(lock) {
                resources[entry.id]?.speech = null
                if (finished) book.remove(entry.id)?.let { release(it) }
            }
            if (finished) HomeAssistantActionResult.READ else HomeAssistantActionResult.SILENT
        } finally {
            synchronized(lock) { resources[entry.id]?.takeIf { it.speech === job }?.speech = null }
        }
    }

    /** Reserve one notice for the entire download and player lifetime. No second action can use it. */
    private suspend fun play(ticket: String, verifiedEpoch: Long?, render: suspend (ByteArray, () -> Boolean) -> Boolean) =
        withTimeoutOrNull(75_000) {
            val job = currentCoroutineContext().job
            val (session, entry, reference) = synchronized(lock) {
                if (resources.values.any { it.playback != null }) return@withTimeoutOrNull HomeAssistantActionResult.CLIP_UNAVAILABLE
                val status = actionStatusLocked(ticket, verifiedEpoch)
                if (status != HomeAssistantActionResult.READY) return@withTimeoutOrNull status
                val session = store.read() ?: return@withTimeoutOrNull HomeAssistantActionResult.UNAVAILABLE
                val (entry, action) = book.action(ticket, now(), homeAssistantRegistrationKey(session), richPolicy().epoch)
                    ?: return@withTimeoutOrNull HomeAssistantActionResult.UNAVAILABLE
                val path = entry.message.video?.takeIf { action.local == HomeAssistantLocalAction.PLAY_CLIP }
                    ?: return@withTimeoutOrNull HomeAssistantActionResult.UNAVAILABLE
                notifications.cancel(entry.key, NOTIFICATION_ID)
                overlays.dismiss(AndroidNotificationIdentity(entry.key, NOTIFICATION_ID))
                resources.getValue(entry.id).apply { image?.cancel(); speech?.cancel(); playback = job }
                Triple(session, entry, path)
            }
            val allowed = { job.isActive && synchronized(lock) {
                actionStatusLocked(ticket, verifiedEpoch, job) == HomeAssistantActionResult.READY
            } }
            try {
                val data = images.fetchClip(session, reference, allowed)
                    ?: return@withTimeoutOrNull HomeAssistantActionResult.CLIP_UNAVAILABLE
                try {
                    if (allowed() && render(data, allowed)) HomeAssistantActionResult.PLAYED
                    else HomeAssistantActionResult.CLIP_UNAVAILABLE
                } finally { data.fill(0) }
            } finally {
                synchronized(lock) {
                    resources[entry.id]?.playback = null
                    book.remove(entry.id)?.let { release(it) }
                }
            }
        } ?: HomeAssistantActionResult.CLIP_UNAVAILABLE

    fun dismiss(id: String) = synchronized(lock) { book.dismiss(id)?.let { release(it) }; Unit }
    override fun clear(server: String, tag: String) = synchronized(lock) {
        val key = homeAssistantNotificationKey(server, tag)
        pending.remove(key)
        book.removeKey(key).forEach { release(it) }
        notifications.cancel(key, NOTIFICATION_ID)
        overlays.dismiss(AndroidNotificationIdentity(key, NOTIFICATION_ID))
    }
    override fun clearAll() = synchronized(lock) {
        epoch.incrementAndGet()
        pending.clear()
        book.clear().forEach { release(it) }
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .filter { it.tag?.startsWith("opah_ha_") == true && it.id == NOTIFICATION_ID }
            .forEach { notifications.cancel(it.tag, it.id) }
        overlays.dismissHomeAssistant()
    }
    override fun hideOverlay() = clearAll()

    private fun release(entry: HomeAssistantNoticeBook.Entry, cancelNotification: Boolean = true) {
        resources.remove(entry.id)?.let {
            handler.removeCallbacks(it.expires)
            it.image?.cancel()
            it.call?.cancel()
            it.playback?.cancel()
            it.speech?.cancel()
        }
        if (pending[entry.key] == entry.id) pending.remove(entry.key)
        if (cancelNotification) { notifications.cancel(entry.key, NOTIFICATION_ID); overlays.dismiss(AndroidNotificationIdentity(entry.key, NOTIFICATION_ID)) }
    }
    private fun session(server: String) = runCatching { store.read() }.getOrNull()?.takeIf { it.enabled && it.server == server }
    private fun valid(entry: HomeAssistantNoticeBook.Entry, expected: Long, details: Boolean): Boolean {
        val session = runCatching { store.read() }.getOrNull() ?: return false
        val policy = disclosure()
        return resources[entry.id]?.playback == null && pause.snapshot().permits(resources[entry.id]?.presentationRevision ?: -1) && expected == epoch.get() && pending[entry.key] == entry.id && session.enabled && canPost() &&
            policy != HomeAssistantDisclosure.NONE && (!details || session.showDetails && policy == HomeAssistantDisclosure.DETAILS) &&
            book.current(entry, now(), homeAssistantRegistrationKey(session), richPolicy().epoch)
    }
    private fun canPost(): Boolean = !pause.snapshot().paused && notifications.areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        (Build.VERSION.SDK_INT < 26 || context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(AndroidNotificationChannels.HOME_ASSISTANT_CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE)

    private companion object {
        const val NOTIFICATION_ID = 2
        val ACTION_KINDS = listOf(TvAlertOverlayActionKind.HA_FIRST, TvAlertOverlayActionKind.HA_SECOND, TvAlertOverlayActionKind.HA_THIRD)
    }
}
