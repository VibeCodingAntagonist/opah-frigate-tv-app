package app.opah.tv.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule

internal data class WebRtcReception(
    val signalingConnected: Boolean = false,
    val iceConnected: Boolean = false,
    val decodedFrames: Long = 0,
    val renderedFrames: Long = 0,
    val firstFrameMillis: Long? = null,
    val receivedAudioPackets: Long = 0,
)

/** One foreground receiver. All SDK control and disposal run on the main thread. */
@UnstableApi
internal class ReceiveOnlyWebRtcPlayer(
    context: Context,
    private val live: AuthenticatedHttpLive,
    private val client: OkHttpClient,
) {
    val picture = AspectRatioFrameLayout(context)
    private val surface = SurfaceView(context)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val active = AtomicBoolean(true)
    private val frames = AtomicLong()
    private val rendered = AtomicLong()
    private val first = AtomicLong(-1)
    private val packets = AtomicLong()
    private val connected = AtomicBoolean()
    private val fault = java.util.concurrent.atomic.AtomicReference<HttpsLiveFailure?>()
    private val signaling = FrigateRtcSignaling(live.uri, client, { active.get() && live.isAuthorized() }) {
        fault.compareAndSet(null, it)
    }
    private val start = SystemClock.elapsedRealtime()
    private val renderer = SurfaceEglRenderer("Opah live")
    private var rendererReady = false
    private var egl: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private var hasAudioFocus = false
    private var releaseFocus: (() -> Unit)? = null
    private var wantsAudio = false
    private var paused = false
    @Volatile private var allowFrames = true
    @Volatile private var dimensions = 0L
    private var shownDimensions = 0L
    val isPaused get() = paused

    private val output = VideoSink { frame ->
        if (active.get() && allowFrames && live.isAuthorized()) {
            dimensions = (frame.rotatedWidth.toLong() shl 32) or frame.rotatedHeight.toLong()
            frames.incrementAndGet()
            first.compareAndSet(-1, SystemClock.elapsedRealtime() - start)
            renderer.onFrame(frame)
        }
    }

    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            connected.set(state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED)
            if (state == PeerConnection.IceConnectionState.FAILED) fault.compareAndSet(null, HttpsLiveFailure.UNAVAILABLE)
        }
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidate(candidate: IceCandidate) = signaling.localCandidate(candidate)
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
        override fun onTrack(transceiver: RtpTransceiver) {
            if (active.get()) (transceiver.receiver.track() as? VideoTrack)?.addSink(output)
        }
    }

    private fun createPeer() {
        val context = picture.context.applicationContext
        initialize(context)
        val shared = EglBase.create().also { egl = it }
        renderer.init(shared.eglBaseContext, null, EglBase.CONFIG_PLAIN, GlRectDrawer())
        rendererReady = true
        renderer.addRenderListener { rendered.incrementAndGet() }
        surface.holder.addCallback(renderer)
        if (surface.holder.surface.isValid) renderer.surfaceCreated(surface.holder)
        picture.addView(surface)
        val device = JavaAudioDeviceModule.builder(context).setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
        ).createAudioDeviceModule()
        val localFactory = try {
            PeerConnectionFactory.builder().setAudioDeviceModule(device)
                .setVideoDecoderFactory(DefaultVideoDecoderFactory(shared.eglBaseContext)).createPeerConnectionFactory()
        } finally { device.release() }
        factory = localFactory
        val configuration = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val receiver = checkNotNull(localFactory.createPeerConnection(configuration, observer))
        peer = receiver
        receiver.setAudioRecording(false)
        receiver.setAudioPlayout(false)
        val receive = RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
        receiver.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, receive)
        receiver.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO, receive)
    }

    suspend fun run(muted: Boolean, update: (WebRtcReception) -> Unit): HttpsLiveFailure = coroutineScope {
        createPeer()
        setAudio(!muted)
        val exchange = launch {
            try { signaling.negotiate(checkNotNull(peer)) }
            catch (_: kotlinx.coroutines.TimeoutCancellationException) { fault.compareAndSet(null, HttpsLiveFailure.TIMEOUT) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { fault.compareAndSet(null, HttpsLiveFailure.UNAVAILABLE) }
        }
        val refresh = launch {
            while (true) {
                delay(30_000)
                if (!live.refreshAuthorization()) { fault.set(HttpsLiveFailure.ACCESS_CHANGED); break }
            }
        }
        val stats = launch {
            while (true) {
                peer?.getStats(RTCStatsCollectorCallback { report ->
                    val total = report.statsMap.values.filter { it.type == "inbound-rtp" && it.members["kind"] == "audio" }
                        .sumOf { (it.members["packetsReceived"] as? Number)?.toLong() ?: 0L }
                    packets.set(total)
                })
                delay(1_000)
            }
        }
        try {
            runAuthorizedLiveSession(
                authorized = { active.get() && live.isAuthorized() }, start = {},
                firstFrame = { rendered.get() > 0 }, failure = fault::get, close = {},
                progress = {
                    val size = dimensions
                    if (size != 0L && size != shownDimensions) {
                        shownDimensions = size
                        picture.setAspectRatio((size ushr 32).toFloat() / size.toInt())
                    }
                    update(WebRtcReception(signaling.connected, connected.get(), frames.get(), rendered.get(),
                        first.get().takeIf { it >= 0 }, packets.get()))
                    rendered.get()
                }, wantsPlayback = { !paused }, elapsedMillis = SystemClock::elapsedRealtime
            ) ?: HttpsLiveFailure.FAILED
        } finally { exchange.cancel(); refresh.cancel(); stats.cancel() }
    }

    fun setPaused(value: Boolean) {
        paused = value
        allowFrames = !paused
        updatePlayout()
    }

    fun setAudio(enabled: Boolean) {
        wantsAudio = enabled
        if (!enabled) {
            releaseFocus?.invoke()
            releaseFocus = null
            hasAudioFocus = false
        } else if (releaseFocus == null) {
            val listener = AudioManager.OnAudioFocusChangeListener { change ->
                if (active.get()) {
                    hasAudioFocus = change == AudioManager.AUDIOFOCUS_GAIN
                    updatePlayout()
                }
            }
            if (Build.VERSION.SDK_INT >= 26) {
                val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(listener).build()
                hasAudioFocus = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                if (hasAudioFocus) releaseFocus = { audio.abandonAudioFocusRequest(request) }
            } else {
                @Suppress("DEPRECATION")
                hasAudioFocus = audio.requestAudioFocus(listener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                @Suppress("DEPRECATION")
                if (hasAudioFocus) releaseFocus = { audio.abandonAudioFocus(listener) }
            }
        }
        updatePlayout()
    }

    private fun updatePlayout() {
        peer?.setAudioPlayout(wantsAudio && hasAudioFocus && !paused && active.get() && live.isAuthorized())
    }

    fun close(): Boolean {
        if (!active.getAndSet(false)) return true
        picture.visibility = android.view.View.INVISIBLE
        signaling.close()
        releaseFocus?.invoke()
        peer?.close()
        peer?.dispose()
        factory?.dispose()
        if (rendererReady) {
            surface.holder.removeCallback(renderer)
            renderer.release()
        }
        egl?.release()
        return true
    }

    companion object {
        private var initialized = false
        @Synchronized internal fun initialize(context: Context) {
            if (!initialized) {
                PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
                initialized = true
            }
        }
    }
}
