package app.opah.tv.homeassistant

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/** Only a dashboard path may inherit the configured server and its reverse-proxy prefix. */
internal class HomeAssistantLink private constructor(private val path: String?, private val external: HttpUrl?) {
    val isDashboard: Boolean get() = path != null
    val destinationKey: String get() = path ?: requireNotNull(external).toString()

    fun resolve(server: String): HttpUrl? {
        val base = runCatching { homeAssistantBaseUrl(server) }.getOrNull() ?: return null
        if (path != null) return base.haEndpoint(path)
        return external
    }

    override fun toString() = "HomeAssistantLink([redacted])"

    companion object {
        private val dashboard = Regex("""/(?:lovelace|dashboard)(?:-[A-Za-z0-9_-]+)?(?:/[A-Za-z0-9_-]+)*/?""")
        private val secretKeys = setOf("access_token", "refresh_token", "token", "auth", "authsig", "api_key", "password")

        fun parse(reference: String): HomeAssistantLink? {
            if (reference.length !in 1..2048 || reference.any {
                    it.isWhitespace() || it.isISOControl() || it == '\\' || Character.getType(it) == Character.FORMAT.toInt()
                }) return null
            if (dashboard.matches(reference)) return HomeAssistantLink(reference.drop(1), null)
            val uri = runCatching { URI(reference) }.getOrNull() ?: return null
            if (!uri.scheme.equals("https", ignoreCase = true) || uri.host == null || uri.rawUserInfo != null) return null
            val url = reference.toHttpUrlOrNull() ?: return null
            if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.queryParameterNames.any { it.lowercase() in secretKeys }) return null
            return HomeAssistantLink(null, url)
        }
    }
}

internal const val HA_REPLY_LIMIT = 500

internal fun validHomeAssistantReply(reply: String?): Boolean =
    !reply.isNullOrBlank() && reply.length <= HA_REPLY_LIMIT && reply.none(Char::isISOControl)
