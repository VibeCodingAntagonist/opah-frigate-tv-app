package app.opah.tv.playback

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/** One authenticated exchange for one peer. Ownership and camera access are checked on each message. */
internal class FrigateRtcSignaling(
    private val uri: String,
    private val client: OkHttpClient,
    private val authorized: () -> Boolean,
    private val fail: (HttpsLiveFailure) -> Unit,
) {
    private val events = Channel<Signal>(64)
    private val closed = java.util.concurrent.atomic.AtomicBoolean()
    private val opened = CompletableDeferred<Unit>()
    private var socket: WebSocket? = null
    var connected = false
        private set

    fun localCandidate(candidate: IceCandidate) = receive(Signal.Local(candidate.sdp))

    private fun receive(signal: Signal) {
        if (!closed.get() && !events.trySend(signal).isSuccess) fail(HttpsLiveFailure.FAILED)
    }

    fun close() {
        closed.set(true)
        socket?.cancel()
        events.close()
    }

    private sealed interface Signal {
        data class Local(val candidate: String) : Signal
        data class Remote(val json: String) : Signal
    }

    private class Description : SdpObserver {
        val created = CompletableDeferred<SessionDescription>()
        val installed = CompletableDeferred<Unit>()
        override fun onCreateSuccess(description: SessionDescription) { created.complete(description) }
        override fun onSetSuccess() { installed.complete(Unit) }
        override fun onCreateFailure(error: String) { created.completeExceptionally(IllegalStateException("Offer unavailable")) }
        override fun onSetFailure(error: String) { installed.completeExceptionally(IllegalStateException("Description unavailable")) }
    }

    suspend fun negotiate(receiver: PeerConnection) {
        val request = Request.Builder().url(uri).build()
        val ws = httpLiveClient(client).newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.length <= 128 * 1024) receive(Signal.Remote(text))
                else fail(HttpsLiveFailure.FAILED)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                fail(if (response?.code in setOf(401, 403)) HttpsLiveFailure.ACCESS_CHANGED else HttpsLiveFailure.UNAVAILABLE)
                opened.completeExceptionally(IllegalStateException("Signaling unavailable"))
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                fail(HttpsLiveFailure.UNAVAILABLE)
            }
        })
        socket = ws
        fun send(type: String, value: String) {
            check(authorized() && ws.send(JSONObject().put("type", type).put("value", value).toString()))
        }
        withTimeout(12_000) {
            opened.await()
            connected = true
            val create = Description()
            receiver.createOffer(create, MediaConstraints())
            val offer = create.created.await()
            val local = Description()
            receiver.setLocalDescription(local, offer)
            local.installed.await()
            send("webrtc/offer", offer.description)
        }
        var answered = false
        val pending = mutableListOf<IceCandidate>()
        for (event in events) {
            check(authorized())
            when (event) {
                is Signal.Local -> send("webrtc/candidate", event.candidate)
                is Signal.Remote -> {
                    val message = JSONObject(event.json)
                    when (message.optString("type")) {
                        "webrtc/answer" -> {
                            check(!answered)
                            val remote = Description()
                            receiver.setRemoteDescription(remote, SessionDescription(SessionDescription.Type.ANSWER, message.getString("value")))
                            withTimeout(8_000) { remote.installed.await() }
                            answered = true
                            pending.forEach { check(receiver.addIceCandidate(it)) }
                            pending.clear()
                        }
                        "webrtc/candidate" -> {
                            val line = message.getString("value")
                            if (line.isEmpty()) continue
                            val candidate = IceCandidate("0", 0, line)
                            if (answered) check(receiver.addIceCandidate(candidate))
                            else { check(pending.size < 64); pending.add(candidate) }
                        }
                        "error" -> error("Camera declined this connection")
                    }
                }
            }
        }
    }

}
