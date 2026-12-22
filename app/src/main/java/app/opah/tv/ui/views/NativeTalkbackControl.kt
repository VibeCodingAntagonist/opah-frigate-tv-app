package app.opah.tv.ui.views

import android.Manifest
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import app.opah.tv.playback.AuthenticatedHttpLive
import app.opah.tv.playback.CameraTalkback
import app.opah.tv.playback.TalkbackRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@UnstableApi
internal class NativeTalkbackControl(
    private val activity: ComponentActivity,
    private val button: TextView,
    private val input: () -> TalkbackRoute?,
    private val foreground: () -> Boolean,
    private val message: (String) -> Unit,
) {
    private var live: AuthenticatedHttpLive? = null
    private var client: OkHttpClient? = null
    private var candidateId: Int? = null
    private var discovery: Job? = null
    private var held: CameraTalkback? = null
    private var sending: Job? = null
    private var abandonAudio: (() -> Unit)? = null
    private val lifecycleObserver = object : DefaultLifecycleObserver {
        override fun onPause(owner: LifecycleOwner) = release()
    }

    init {
        button.visibility = View.GONE
        button.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        val original = button.onFocusChangeListener
        button.onFocusChangeListener = View.OnFocusChangeListener { v, focused ->
            original?.onFocusChange(v, focused)
            if (!focused) release()
        }
    }

    fun attach(session: AuthenticatedHttpLive, http: OkHttpClient) {
        detach()
        live = session
        client = http
        activity.lifecycle.addObserver(lifecycleObserver)
        discovery = activity.lifecycleScope.launch {
            var nextCheck = 0L
            var lastId: Int? = null
            while (live === session) {
                val id = if (session.canTalk() && foreground()) input()?.id else null
                if (id != lastId || id == null) {
                    candidateId = null
                    button.visibility = View.GONE
                    release()
                    lastId = id
                    nextCheck = 0L
                }
                if (id != null && SystemClock.elapsedRealtime() >= nextCheck) {
                    val available = try { session.speakerCodecs().isNotEmpty() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { false }
                    if (live !== session) return@launch
                    candidateId = id.takeIf { available && session.canTalk() && foreground() && input()?.id == id }
                    button.visibility = if (candidateId == null) View.GONE else View.VISIBLE
                    if (candidateId == null) release()
                    nextCheck = SystemClock.elapsedRealtime() + 30_000
                }
                delay(750)
            }
        }
    }

    fun press() {
        val session = live ?: return
        val http = client ?: return
        val route = input() ?: return
        if (held != null || route.id != candidateId || !button.hasFocus() || !button.isShown ||
            !button.hasWindowFocus() || !foreground() || !session.canTalk() ||
            !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        if (route.permissionNeeded) {
            message("Allow microphone access, then hold OK again")
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 806)
            return
        }
        val call = CameraTalkback(activity, session, http, route.open())
        held = call
        if (!takeAudioFocus(call)) {
            release()
            message("Audio is in use on this TV")
            return
        }
        label("Connecting")
        sending = activity.lifecycleScope.launch {
            try {
                call.run { if (held === call) label("Talking") }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (held === call) message("Couldn’t talk to this camera") }
            catch (_: LinkageError) { if (held === call) message("Talk is unavailable on this TV") }
            finally {
                call.stopCapture()
                if (held === call) clearHold()
            }
        }
    }

    private fun label(text: String) {
        button.text = text
        button.contentDescription = text
    }

    @Suppress("DEPRECATION")
    private fun takeAudioFocus(call: CameraTalkback): Boolean {
        val manager = activity.getSystemService(AudioManager::class.java)
        val listener = AudioManager.OnAudioFocusChangeListener { change ->
            if (change < 0 && held === call) release()
        }
        val gain = AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        val result = if (Build.VERSION.SDK_INT >= 26) {
            val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val request = AudioFocusRequest.Builder(gain).setAudioAttributes(attributes)
                .setOnAudioFocusChangeListener(listener).build()
            abandonAudio = { manager.abandonAudioFocusRequest(request) }
            manager.requestAudioFocus(request)
        } else {
            abandonAudio = { manager.abandonAudioFocus(listener) }
            manager.requestAudioFocus(listener, AudioManager.STREAM_VOICE_CALL, gain)
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun clearHold() {
        held = null
        abandonAudio?.invoke()
        abandonAudio = null
        label("Hold to talk")
    }

    fun release() {
        val call = held ?: return
        call.stopCapture()
        clearHold()
        sending?.cancel()
        sending = null
    }

    fun detach() {
        release()
        activity.lifecycle.removeObserver(lifecycleObserver)
        discovery?.cancel()
        discovery = null
        live = null
        client = null
        candidateId = null
        button.visibility = View.GONE
    }
}
