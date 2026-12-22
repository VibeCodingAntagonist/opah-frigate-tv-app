package app.opah.tv.data.network

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.security.ProxySecrets
import app.opah.tv.data.security.SecureSessionStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Credentials
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.Locale

internal class ProxyCredentials private constructor(internal val headers: Map<String, String>) {
    companion object {
        fun basic(username: String, password: String): ProxyCredentials {
            require(username.isNotBlank() && ':' !in username && password.isNotBlank()) {
                "Enter your proxy username and app password"
            }
            require((username + password).all { it in ' '..'~' }) { "Proxy credentials contain unsupported characters" }
            return ProxyCredentials(mapOf("Authorization" to Credentials.basic(username, password)))
        }

        fun custom(pairs: List<Pair<String, String>>): ProxyCredentials {
            require(pairs.isNotEmpty()) { "Add a proxy authentication header" }
            val names = mutableSetOf<String>()
            val headers = pairs.associate { (name, value) ->
                val normalized = name.lowercase(Locale.ROOT)
                require(name.length <= 128 && headerName.matches(name) && normalized !in reserved &&
                    !reservedPrefixes.any(normalized::startsWith)) { "Enter a valid proxy authentication header name" }
                require(names.add(normalized)) { "Use each header name once" }
                require(value.length in 1..4096 && value.isNotBlank() && value.all { it in ' '..'~' }) {
                    "Enter a valid proxy authentication header value"
                }
                name to value
            }
            return ProxyCredentials(headers)
        }

        private val headerName = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private val reserved = setOf(
            "host", "cookie", "set-cookie", "connection", "upgrade", "transfer-encoding", "content-length",
            "content-type", "forwarded", "origin", "referer", "te", "trailer", "range", "expect",
            "x-proxy-secret", "x-real-ip", "x-original-url", "x-original-method",
        )
        private val reservedPrefixes = listOf("proxy-", "sec-", "x-forwarded-", "x-authentik-", "x-frigate-", "remote-")
    }
}

/** Owns expiring, origin-bound clients. Staged connections use their own transport and cookie jar. */
internal class FrigateProxyConnections(private val direct: OkHttpClient, private val store: SecureSessionStore) {
    @Volatile private var installed: ProxyConnection? = null
    @Volatile private var staged: ProxyConnection? = null

    fun current(profile: ConnectionProfile): ProxyConnection? = installed?.takeIf { it.profile == profile }
        ?: staged?.takeIf { it.profile == profile }

    fun client(profile: ConnectionProfile): OkHttpClient = if (profile.proxyId == null) direct else requireCurrent(profile).client

    fun requireCurrent(profile: ConnectionProfile): ProxyConnection = current(profile)
        ?: throw AuthenticationExpiredException("Sign in to the proxy again")

    fun stage(profile: ConnectionProfile, credentials: ProxyCredentials, password: String) =
        ProxyConnection(profile, ProxySecrets(profile.apiBaseUrl, credentials.headers, password), direct)

    suspend fun <T> install(connection: ProxyConnection, prepare: suspend () -> T, save: suspend () -> Unit): T {
        val id = checkNotNull(connection.profile.proxyId)
        check(staged == null)
        staged = connection
        try {
            val result = prepare()
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                connection.enablePersistence { store.writeProxy(id, it) }
                save()
                val previous = installed
                installed = connection
                previous?.close()
            }
            return result
        } catch (error: Throwable) {
            connection.close()
            store.clearProxy(id)
            throw error
        } finally {
            staged = null
        }
    }

    @Synchronized
    fun restore(profile: ConnectionProfile): ProxyConnection {
        current(profile)?.let { return it }
        val id = checkNotNull(profile.proxyId)
        val record = store.readProxy(id)?.takeIf { it.baseUrl == profile.apiBaseUrl }
            ?: throw AuthenticationExpiredException("Enter your proxy sign-in details again")
        return ProxyConnection(profile, record, direct).also { connection ->
            connection.enablePersistence { store.writeProxy(id, it) }
            installed?.close()
            installed = connection
        }
    }

    @Synchronized
    fun retire(id: String?) {
        if (id == null) return
        installed?.takeIf { it.profile.proxyId == id }?.let { it.close(); installed = null }
        store.clearProxy(id)
    }
}

internal class ProxyConnection(
    val profile: ConnectionProfile,
    private val secrets: ProxySecrets,
    base: OkHttpClient,
) : CookieJar, SessionCookieStore {
    private val origin = profile.apiBaseUrl.toHttpUrl()
    @Volatile private var active = true
    private var persistence: ((ProxySecrets) -> Unit)? = null
    private val cookies = secrets.cookies.mapNotNull { runCatching { it.toCookie() }.getOrNull() }.toMutableList()
    private val dispatcher = Dispatcher()
    private val pool = ConnectionPool()
    val password get() = secrets.password
    val client = base.newBuilder()
        .dispatcher(dispatcher)
        .connectionPool(pool)
        .cookieJar(this)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            val request = chain.request()
            if (!active || !accepts(request.url)) throw IOException("Proxy request outside the saved connection")
            val authorized = request.newBuilder()
            secrets.headers.forEach { (name, value) -> authorized.header(name, value) }
            chain.proceed(authorized.build()).also { response ->
                if (!active) {
                    response.close()
                    throw IOException("Proxy connection changed")
                }
            }
        }
        .build()

    init { require(origin.isHttps && origin.port != 5000 && profile.proxyId != null) }

    private fun accepts(url: HttpUrl): Boolean = url.isHttps && url.host == origin.host && url.port == origin.port &&
        (origin.encodedPath == "/" || url.encodedPath == origin.encodedPath || url.encodedPath.startsWith("${origin.encodedPath}/"))

    @Synchronized
    fun enablePersistence(save: (ProxySecrets) -> Unit) {
        save(record())
        persistence = save
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!active || !accepts(url)) return
        val now = System.currentTimeMillis()
        val before = this.cookies.toList()
        this.cookies.removeAll { it.expiresAt <= now }
        cookies.forEach { cookie ->
            this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > now) this.cookies.add(cookie)
        }
        if (before != this.cookies) persistence?.invoke(record())
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> = if (active && accepts(url)) {
        val now = System.currentTimeMillis()
        cookies.filter { it.expiresAt > now && it.matches(url) }
    } else emptyList()

    @Synchronized
    override fun clear() {
        if (active && cookies.removeAll(::isFrigateSession)) persistence?.invoke(record())
    }

    @Synchronized
    override fun hasUnexpiredSession(): Boolean = active && cookies.any {
        isFrigateSession(it) && it.expiresAt > System.currentTimeMillis()
    }

    @Synchronized
    fun close() {
        if (!active) return
        active = false
        persistence = null
        cookies.clear()
        dispatcher.executorService.execute {
            dispatcher.cancelAll()
            pool.evictAll()
        }
    }

    private fun record() = ProxySecrets(secrets.baseUrl, secrets.headers, secrets.password, cookies.map { it.toPersisted() })

    private fun isFrigateSession(cookie: Cookie): Boolean = cookie.name == "frigate_token" ||
        (!cookie.name.startsWith("authentik", ignoreCase = true) && cookie.value.count { it == '.' } == 2)
}
