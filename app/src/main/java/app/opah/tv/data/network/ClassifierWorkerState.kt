package app.opah.tv.data.network

import app.opah.tv.data.model.ConnectionProfile
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Frigate publishes the current map in response to the read-only modelState topic. */
internal suspend fun readClassifierWorkerState(client: OkHttpClient, profile: ConnectionProfile, model: String): String? {
    val reply = CompletableDeferred<String?>()
    val request = Request.Builder().url(ptzWebSocketUrl(profile)).build()
    val socket = client.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (!webSocket.send("""{"topic":"modelState","payload":"modelState","retain":false}"""))
                reply.completeExceptionally(IOException("Status connection closed"))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (reply.isCompleted || text.length > 262144) return
            val envelope = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
            if ((envelope["topic"] as? JsonPrimitive)?.contentOrNull != "model_state") return
            try {
                val payload = envelope.getValue("payload")
                val states = if (payload is JsonObject) payload else Json.parseToJsonElement(payload.jsonPrimitive.content).jsonObject
                val state = (states[model] as? JsonPrimitive)?.contentOrNull
                reply.complete(state)
            } catch (_: Exception) { reply.completeExceptionally(IOException("Unreadable worker status")) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            reply.completeExceptionally(IOException("Worker status unavailable"))
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            reply.completeExceptionally(IOException("Worker status closed"))
        }
    })
    try {
        val state = withTimeoutOrNull(7000) { reply.await().orEmpty() } ?: throw IOException("Worker status timed out")
        return state.ifEmpty { null }
    } finally {
        socket.cancel()
        reply.cancel()
    }
}
