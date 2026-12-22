package app.opah.tv.setup

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.model.FrigateUserProfile
import app.opah.tv.data.network.FrigateApiClient
import app.opah.tv.data.network.ProxyConnection
import app.opah.tv.data.network.SessionCookieStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** Credential checks never borrow, replace, or clear the installed connection's cookies. */
internal class FrigateSetupCheck {
    suspend fun checkProxy(profile: ConnectionProfile, connection: ProxyConnection): FrigateUserProfile = withTimeout(12_000) {
        val client = connection.client
        val api = FrigateApiClient(client, connection, proxyTransport = { client to connection })
        val user = api.login(profile, connection.password)
        val version = api.getVersion(profile)
        check(app.opah.tv.playback.supportsAuthorizedHttpsLive(version)) { "This Frigate version cannot play live video through a proxy" }
        val cameras = app.opah.tv.data.FrigateJsonParsers().parseCameras(api.getConfig(profile), emptyMap(), user.allowedCameras)
        val uri = cameras.asSequence().flatMap { it.streams.asSequence() }
            .mapNotNull { app.opah.tv.playback.httpLiveUri(profile.apiBaseUrl, it.streamName) }.firstOrNull()
        if (uri != null) {
            val upgraded = withTimeoutOrNull(5_000) {
                suspendCancellableCoroutine { continuation ->
                    val completed = AtomicBoolean()
                    val socket = client.newWebSocket(Request.Builder().url(uri).build(), object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.close(1000, null)
                            if (completed.compareAndSet(false, true)) continuation.resume(true)
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (completed.compareAndSet(false, true)) continuation.resume(false)
                        }
                    })
                    continuation.invokeOnCancellation {
                        completed.set(true)
                        client.dispatcher.executorService.execute(socket::cancel)
                    }
                }
            }
            check(upgraded == true) { "The proxy signed in but could not open live video" }
        }
        user
    }

    suspend fun check(profile: ConnectionProfile, password: String): FrigateUserProfile {
        val jar = object : CookieJar, SessionCookieStore {
            private var cookies = emptyList<Cookie>()
            @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { this.cookies = cookies.toList() }
            @Synchronized override fun loadForRequest(url: HttpUrl) = cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
            @Synchronized override fun clear() { cookies = emptyList() }
            @Synchronized override fun hasUnexpiredSession() = cookies.any { it.expiresAt > System.currentTimeMillis() }
        }
        val client = FrigateApiClient.defaultClient(if (profile.withoutSignIn) CookieJar.NO_COOKIES else jar)
        val api = FrigateApiClient(client, jar)
        try {
            return withTimeout(10_000) {
                val user = api.login(profile, password)
                api.getVersion(profile)
                user
            }
        } finally {
            withContext(NonCancellable) { withTimeoutOrNull(2_000) { runCatching { api.logout(profile) } } }
            jar.clear(); client.connectionPool.evictAll()
        }
    }
}
