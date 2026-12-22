package app.opah.tv.data

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal data class ServerAdminAccess(
    val profile: ConnectionProfile,
    val username: String,
    val account: String,
    val check: (destructive: Boolean) -> Unit,
    val confirmAccount: suspend () -> Unit,
)

internal data class LocalServerAccount(val name: String, val role: String)
internal data class LocalAccountList(val enabled: Boolean, val roles: List<String>, val accounts: List<LocalServerAccount>)

internal fun parseLocalAccounts(raw: String): List<LocalServerAccount> {
    val users = Json.parseToJsonElement(raw).jsonArray.map { entry ->
        val user = entry.jsonObject
        LocalServerAccount(user.getValue("username").jsonPrimitive.content, user.getValue("role").jsonPrimitive.content)
    }.sortedBy { it.name }
    require(users.distinctBy { it.name }.size == users.size)
    return users
}

internal class LocalAccounts(private val api: FrigateGateway, private val access: ServerAdminAccess) {
    suspend fun load(): LocalAccountList {
        access.confirmAccount()
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject.getValue("auth").jsonObject
        access.check(false)
        if (!config.getValue("enabled").jsonPrimitive.boolean) return LocalAccountList(false, emptyList(), emptyList())
        val roles = (listOf("admin", "viewer") + (config["roles"] as? JsonObject)?.keys.orEmpty()).distinct().sorted()
        access.check(false)
        val users = parseLocalAccounts(api.getLocalAccounts(access.profile))
        access.check(false)
        return LocalAccountList(true, roles, users)
    }

    suspend fun changeRole(original: LocalServerAccount, role: String): String {
        require(original.name != "admin")
        val fresh = load()
        check(fresh.enabled && role in fresh.roles)
        val current = fresh.accounts.singleOrNull { it.name == original.name }
        if (current == null) return "This local account no longer exists"
        if (current.role == role) return "Frigate already shows this role"
        if (current != original) return "The role changed in Frigate • Open the account to review it"
        access.check(true)
        var acknowledged = true
        try {
            api.setLocalAccountRole(access.profile, original.name, role)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            acknowledged = false
        }
        access.check(false)
        if (original.name == access.username) {
            val user = api.refreshSession(access.profile)
            check(user.username == access.username)
            return if (user.role == role) "Frigate confirmed your new role" else "Your new role is unconfirmed"
        }
        val observed = load().accounts.singleOrNull { it.name == original.name }
        return when {
            observed?.role == role -> "Frigate confirmed the new role"
            observed != current -> "The account changed in Frigate • Open it to review the result"
            acknowledged -> "Frigate has not confirmed the new role"
            else -> "The request was interrupted • Frigate still shows the previous role"
        }
    }

    suspend fun create(name: String, role: String, password: String): String {
        require(validLocalUsername(name) && password.codePointCount(0, password.length) >= 12)
        val before = load()
        check(before.enabled && role in before.roles)
        if (before.accounts.any { it.name == name }) return "This account already exists"
        access.check(true)
        val reply = try {
            Json.parseToJsonElement(api.createLocalAccount(access.profile, name, password, role))
                .jsonObject["username"]?.jsonPrimitive?.content == name
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        val current = load().accounts.find { it.name == name }
        return when {
            current?.role == role && reply -> "Frigate created the account"
            current?.role == role -> "A matching account exists • Check its sign-in before changing it"
            current != null -> "The account has a different role • Review it in Frigate"
            else -> "Frigate did not confirm this account"
        }
    }

    suspend fun changePassword(reviewed: LocalServerAccount, password: String): String {
        require(password.codePointCount(0, password.length) >= 12)
        val list = load()
        if (!list.enabled || reviewed !in list.accounts) return "The account changed • Review it again"
        access.check(true)
        val acknowledged = try {
            Json.parseToJsonElement(api.setLocalPassword(access.profile, reviewed.name, password))
                .jsonObject["success"]?.jsonPrimitive?.booleanOrNull == true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        access.check(false)
        return if (acknowledged) "Frigate accepted the new password"
        else "Password change unconfirmed • Try signing in separately before another reset"
    }

    suspend fun remove(reviewed: LocalServerAccount): String {
        require(reviewed.name != "admin")
        val before = load()
        check(before.enabled)
        if (before.accounts.none { it.name == reviewed.name }) return "This account is already absent"
        if (reviewed !in before.accounts) return "The role changed • Review this account again"
        access.check(true)
        val reply = try {
            Json.parseToJsonElement(api.deleteLocalAccount(access.profile, reviewed.name))
                .jsonObject["success"]?.jsonPrimitive?.booleanOrNull == true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        if (access.username == reviewed.name) return if (reply) "Frigate accepted removal of your account"
            else "Check your account from a separate administrator sign-in"
        return if (load().accounts.none { it.name == reviewed.name }) "Frigate confirmed the account is gone"
        else "Frigate still lists this account • Review it before trying again"
    }
}

internal fun validLocalUsername(name: String): Boolean = name.length in 1..256 && name.any { it != '.' } &&
    name.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' }
