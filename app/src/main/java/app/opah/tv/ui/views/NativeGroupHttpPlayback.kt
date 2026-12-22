package app.opah.tv.ui.views

import android.content.Context
import android.view.View
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.opah.tv.data.model.DeviceDiagnostics
import app.opah.tv.device.DeviceDiagnosticsPlaybackResourceCapacityMapper
import app.opah.tv.playback.AuthenticatedHttpLive
import app.opah.tv.playback.HttpsLiveFailure
import app.opah.tv.playback.HttpsLivePlayer
import app.opah.tv.playback.LivePlaybackOptions
import app.opah.tv.playback.compatibility.*
import app.opah.tv.playback.liveFailureStatus
import app.opah.tv.playback.media3.*
import app.opah.tv.playback.runAuthorizedLiveSession
import app.opah.tv.ui.CameraGroupStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Each tile owns its ticket, decoder reservation, WebSocket, watchdog and output. */
@UnstableApi
internal class NativeGroupHttpPlayback(
    private val context: Context,
    device: DeviceDiagnostics?,
    private val identity: CompatibilityIdentityFactory,
    private val client: OkHttpClient,
    private val prepare: suspend (CameraGroupStream) -> AuthenticatedHttpLive?,
    streams: List<CameraGroupStream>,
) {
    private val owner = Any()
    private val sessions = mutableMapOf<String, Session>()
    private class Session(val ticket: AuthenticatedHttpLive) {
        private val mutex = Mutex()
        suspend fun refresh() = mutex.withLock { ticket.isAuthorized() && ticket.refreshAuthorization() && ticket.isAuthorized() }
    }
    private val resources = PlaybackResourceLeaseCoordinator(groupCapacity(device, streams))

    suspend fun refreshVisible(names: Set<String>): Boolean {
        val before = sessions.toMap()
        if (before.keys != names || before.isEmpty()) return false
        return before.values.all { it.refresh() } && sessions == before && before.values.all { it.ticket.isAuthorized() }
    }

    fun close() { sessions.values.forEach { it.ticket.close() } }

    suspend fun play(tile: CameraGroupStream, output: PlayerView, attached: (ExoPlayer) -> Unit,
        playing: (Boolean) -> Unit): HttpsLiveFailure {
        val option = tile.alternateStream ?: return HttpsLiveFailure.UNAVAILABLE
        val live = prepare(tile) ?: return HttpsLiveFailure.ACCESS_CHANGED
        val attempt = PlaybackAttemptId(PlaybackSessionId(UUID.randomUUID().toString()), 1)
        val key = tile.camera.name
        try {
            val scope = identity.derive(CompatibilityIdentityDomain.PLAYBACK_SOURCE, mapOf("camera" to key, "stream" to option.streamName))
            val codec = when (option.metadata?.videoCodec) {
                app.opah.tv.data.model.VideoCodec.AVC -> VideoCodec.AVC
                app.opah.tv.data.model.VideoCodec.HEVC -> VideoCodec.HEVC
                else -> VideoCodec.UNKNOWN
            }
            val media = PlaybackMediaMetadata(codec, width = option.metadata?.width?.takeIf { it > 0 },
                height = option.metadata?.height?.takeIf { it > 0 })
            val candidate = PlaybackCandidate(PlaybackRouteId(scope.value), PlaybackStreamId(scope.value), scope, media,
                AudioMode.VIDEO_ONLY, TransportMode.DEFAULT, DecoderMode.PREFER_HARDWARE, CandidateOrigin.DISCOVERED_BASELINE, alternativeConnection = true)
            val purpose = PlaybackPurpose.CAMERA_GROUP
            val decoder = resources.acquire(attempt, purpose, candidate, PlaybackResourcePolicy.defaultFor(purpose))
                as? PlaybackResourceLeaseResult.Granted ?: return HttpsLiveFailure.BUSY
            try {
                if (!live.isAuthorized()) return HttpsLiveFailure.ACCESS_CHANGED
                val target = PlayerViewMedia3VideoOutputTarget(output, { player ->
                    player.volume = 0f
                    output.visibility = View.INVISIBLE
                    attached(player)
                }, {})
                val lease = ProcessMedia3VideoOutputRegistry.instance.acquireGroup(owner, target, attempt)
                    ?: return HttpsLiveFailure.BUSY
                val backend = try { HttpsLivePlayer(context, live.clientFor(client), lease, live.isAuthorized, localTransport = live.localTransport) }
                catch (error: Exception) { lease.finish { true }; throw error }
                val session = Session(live)
                sessions[key] = session
                try {
                    return stream(session, backend, playing)
                } finally {
                    if (sessions[key] === session) sessions.remove(key)
                    backend.close()
                }
            } finally { withContext(NonCancellable) { resources.release(attempt, decoder.lease) } }
        } finally { live.close() }
    }

    private suspend fun stream(session: Session, backend: HttpsLivePlayer, playing: (Boolean) -> Unit): HttpsLiveFailure = coroutineScope {
        val live = session.ticket
        val frames = AtomicLong()
        var rendered = false
        var failure: HttpsLiveFailure? = null
        backend.player.setVideoFrameMetadataListener { _, _, _, _ -> frames.incrementAndGet() }
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (live.isAuthorized()) { rendered = true; playing(true) }
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (rendered && live.isAuthorized()) playing(isPlaying)
            }
            override fun onPlayerError(error: PlaybackException) {
                failure = if (liveFailureStatus(error) in setOf("HTTP 401","HTTP 403")) HttpsLiveFailure.ACCESS_CHANGED else HttpsLiveFailure.UNAVAILABLE
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) failure = HttpsLiveFailure.UNAVAILABLE
            }
        }
        val refresh = launch {
            while (true) {
                delay(30_000)
                if (!session.refresh()) { failure = HttpsLiveFailure.ACCESS_CHANGED; break }
            }
        }
        backend.player.addListener(listener)
        try {
            runAuthorizedLiveSession(live.isAuthorized, { backend.prepare(live.uri, LivePlaybackOptions(videoOnly = true)) },
                { rendered }, { failure }, {}, frames::get) ?: HttpsLiveFailure.UNAVAILABLE
        } finally {
            refresh.cancel()
            backend.player.removeListener(listener)
        }
    }
}

internal fun groupCapacity(device: DeviceDiagnostics?, streams: List<CameraGroupStream>): PlaybackResourceCapacity {
    val baseline = device?.let(DeviceDiagnosticsPlaybackResourceCapacityMapper::map) ?: PlaybackResourceCapacity.conservative()
    // This model rendered four 1080p AVC feeds on the ONN. Other configurations retain their reported budget.
    val measured = device?.model == "onn 4K Pro Streaming Device" && device.apiLevel == 34 && streams.isNotEmpty() &&
        streams.all { it.alternateStream?.metadata?.videoCodec == app.opah.tv.data.model.VideoCodec.AVC }
    return if (measured) baseline.copy(maximumConcurrentDecoders = 4, maximumAggregatePixels = 4L * 1920 * 1080)
        else baseline
}
