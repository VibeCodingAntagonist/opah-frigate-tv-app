package app.opah.tv.playback

import android.content.Context
import android.media.AudioFormat
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.webrtc.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** A separate outgoing peer exists only for the current press. The video receiver stays independent. */
@UnstableApi
internal class CameraTalkback(
    private val context: Context,
    private val live: AuthenticatedHttpLive,
    client: OkHttpClient,
    private val input: TalkbackInput,
) {
    private val stopped = AtomicBoolean()
    private val failed = AtomicBoolean()
    private val connected = AtomicBoolean()
    private val capturing = AtomicBoolean()
    private val samples = AtomicLong()
    private val packets = AtomicLong()
    private val signaling = FrigateRtcSignaling(live.uri, client, { !stopped.get() && live.canTalk() }) { failed.set(true) }
    private val observer = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) {
            connected.set(state == PeerConnection.IceConnectionState.CONNECTED || state == PeerConnection.IceConnectionState.COMPLETED)
            if (state in setOf(PeerConnection.IceConnectionState.DISCONNECTED, PeerConnection.IceConnectionState.FAILED,
                    PeerConnection.IceConnectionState.CLOSED)) failed.set(true)
        }
        override fun onIceCandidate(candidate: IceCandidate) = signaling.localCandidate(candidate)
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    fun stopCapture() {
        stopped.set(true)
        capturing.set(false)
        input.close()
    }

    suspend fun run(onSending: () -> Unit) = coroutineScope {
        check(!stopped.get() && live.canTalk() && live.refreshAuthorization())
        val speaker = live.speakerCodecs()
        check(!stopped.get() && speaker.isNotEmpty() && live.canTalk())
        ReceiveOnlyWebRtcPlayer.initialize(context.applicationContext)
        val module = JavaAudioDeviceModule.builder(context.applicationContext).setInputSampleRate(48_000)
            .setAudioBufferCallback { buffer, format, channels, rate, _, timestamp ->
                buffer.clear()
                val count = if (!capturing.get() || stopped.get() || failed.get() || !connected.get()) 0
                    else if (!live.canTalk()) -1
                    else if (format != AudioFormat.ENCODING_PCM_16BIT || rate != 48_000 || channels != 1) -1
                    else try { input.read(buffer) } catch (_: RuntimeException) { -1 }
                if (count < 0 || count > buffer.capacity()) failed.set(true)
                val valid = if (capturing.get() && !stopped.get() && !failed.get()) count.coerceIn(0, buffer.capacity()) else 0
                if (valid > 0) samples.addAndGet(valid.toLong() / 2)
                buffer.position(valid)
                while (buffer.remaining() >= 8) buffer.putLong(0)
                while (buffer.hasRemaining()) buffer.put(0)
                buffer.clear()
                timestamp
            }.createAudioDeviceModule()
        // Opah opens one explicitly routed input after negotiation. The SDK must never open its own recorder.
        module.setAudioRecordEnabled(false)
        var factory: PeerConnectionFactory? = null
        var peer: PeerConnection? = null
        var source: AudioSource? = null
        var track: AudioTrack? = null
        try {
            val engine = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory()
            factory = engine
            val settings = PeerConnection.RTCConfiguration(emptyList()).apply { sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN }
            val sender = checkNotNull(engine.createPeerConnection(settings, observer))
            peer = sender
            sender.setAudioRecording(false)
            sender.setAudioPlayout(false)
            val microphone = engine.createAudioSource(MediaConstraints())
            source = microphone
            val outgoing = engine.createAudioTrack("opah-talk", microphone)
            track = outgoing
            outgoing.setEnabled(false)
            val direction = RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
            val tx = sender.addTransceiver(outgoing, RtpTransceiver.RtpTransceiverInit(direction))
            val codecs = engine.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO).codecs
                .filter { codec -> speaker.any { it.equals(codec.name, ignoreCase = true) } }
            check(codecs.isNotEmpty() && tx.setCodecPreferences(codecs).isSuccess)
            val exchange = launch {
                try { signaling.negotiate(sender) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed.set(true) }
            }
            try {
                val start = SystemClock.elapsedRealtime()
                var announced = false
                var nextStats = start
                while (!stopped.get() && live.canTalk() && !failed.get()) {
                    val now = SystemClock.elapsedRealtime()
                    if (!announced && now - start >= 12_000L) break
                    if (!capturing.get() && connected.get() && tx.currentDirection == direction) {
                        input.start()
                        capturing.set(true)
                        sender.setAudioRecording(true)
                        check(outgoing.setEnabled(true))
                    }
                    if (!announced && capturing.get() && now >= nextStats) {
                        nextStats = now + 150
                        sender.getStats(RTCStatsCollectorCallback { report ->
                            val sent = report.statsMap.values.firstOrNull { it.type == "outbound-rtp" && it.members["kind"] == "audio" }
                            packets.set((sent?.members?.get("packetsSent") as? Number)?.toLong() ?: 0L)
                        })
                        if (samples.get() > 0 && packets.get() > 0) {
                            announced = true
                            onSending()
                        }
                    }
                    delay(40)
                }
            } finally { exchange.cancel() }
            check(stopped.get())
        } finally {
            stopCapture()
            signaling.close()
            track?.setEnabled(false)
            peer?.close()
            peer?.dispose()
            track?.dispose()
            source?.dispose()
            factory?.dispose()
            module.release()
        }
    }
}
