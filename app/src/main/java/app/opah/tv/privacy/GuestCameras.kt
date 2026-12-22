package app.opah.tv.privacy

import app.opah.tv.data.model.ConnectionProfile
import java.security.MessageDigest

/** Bind local choices to the actual signed-in identity, including a proxy's reported user. */
internal fun guestAccountKey(profile: ConnectionProfile?, username: String?): String? {
    if (profile == null || username.isNullOrBlank()) return null
    val fields = listOf(profile.apiBaseUrl, profile.username, profile.withoutSignIn.toString(),
        profile.proxyId.orEmpty(), username)
    val bytes = fields.joinToString("") { "${it.length}:$it" }.toByteArray()
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val hex = "0123456789abcdef"
    return buildString(64) {
        for (byte in digest) {
            val value = byte.toInt() and 0xff
            append(hex[value ushr 4])
            append(hex[value and 15])
        }
    }
}

internal fun guestCameras(
    authorized: Set<String>,
    privateIds: Set<String>,
    selected: Set<String>,
    ownerAccount: String?,
    currentAccount: String?,
): Set<String> = if (currentAccount == null || currentAccount != ownerAccount) emptySet()
    else authorized.intersect(selected) - privateIds
