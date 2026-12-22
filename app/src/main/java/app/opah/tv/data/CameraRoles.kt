package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

internal fun editableCameraRole(name: String) = name.isNotEmpty() && name.lowercase() !in setOf("admin","viewer") &&
    name.any(Char::isLetterOrDigit) && name.all { it == '_' || it.isLetterOrDigit() }

internal fun cameraForRole(name: String) = name.isNotBlank() && !name.startsWith(REPLAY_CAMERA_PREFIX) && name.none(Char::isISOControl)

internal data class CameraRoleReview(val account: String, val name: String, val cameras: Set<String>,
    val saved: Set<String>?, val running: Set<String>?, val members: Set<String>, val usesProxy: Boolean,
    val similarName: Boolean) {
    val exists get() = saved != null || running != null
    val consistent get() = saved == running
    val canRemove get() = exists && consistent && members.isEmpty() && !usesProxy && editableCameraRole(name)
}

private data class ProxyRoles(val default: String?, val mapped: Set<String>, val direct: Boolean) {
    fun uses(name: String) = direct || name == default || name in mapped
}

internal data class RoleDirectory(val account: String, val cameras: Set<String>, val entries: Map<String,CameraRoleReview>,
    val proxyNames: Set<String>, val directRoles: Boolean) {
    fun review(name: String): CameraRoleReview = entries[name] ?: CameraRoleReview(account,name,cameras,
        null,null,emptySet(),directRoles || name in proxyNames,entries.keys.any { it.equals(name,true) })
}

internal class CameraRoles(private val api: FrigateGateway, private val access: ServerAdminAccess, private val allowed: Set<String>) {
    suspend fun read(): RoleDirectory {
        access.confirmAccount()
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        val auth = live.getValue("auth").jsonObject
        val activeRoles = auth.getValue("roles").jsonObject.filterKeys { it !in setOf("admin","viewer") }
            .mapValues { (_,value) -> value.jsonArray.map { it.jsonPrimitive.content }.toSet() }
        val cameras = live.getValue("cameras").jsonObject.keys
        check(allowed.containsAll(cameras))
        val proxy = live["proxy"] as? JsonObject
        val headers = proxy?.get("header_map") as? JsonObject
        val mapping = (headers?.get("role_map") as? JsonObject).orEmpty().keys
        val liveProxy = ProxyRoles((proxy?.get("default_role") as? JsonPrimitive)?.contentOrNull,mapping,
            !(headers?.get("role") as? JsonPrimitive)?.contentOrNull.isNullOrBlank() && mapping.isEmpty())
        access.check(false)
        val raw = api.getSavedConfiguration(access.profile)
        val (savedRoles, savedProxy) = withContext(Dispatchers.Default) {
            val config = SavedFrigateConfig.parse(raw)
            check(allowed.containsAll(config.keys(listOf("cameras"))))
            val path = listOf("auth","roles")
            val saved = config.keys(path).associateWith { name ->
                val seq = config.node(path+name) as? SequenceNode ?: error("Could not read the role’s camera list")
                check(seq.tag == Tag.SEQ)
                seq.value.map { v ->
                    check(v is ScalarNode && v.anchor == null && v.tag == Tag.STR)
                    v.value
                }.toSet()
            }
            val header = listOf("proxy","header_map")
            val mapNode = config.node(header+"role_map")
            val mapped = when {
                mapNode == null || mapNode.tag == Tag.NULL -> emptySet()
                mapNode is MappingNode -> config.keys(header+"role_map")
                else -> error("Could not read proxy role assignments")
            }
            saved to ProxyRoles(config.text(listOf("proxy","default_role")),mapped,
                !config.text(header+"role").isNullOrBlank() && mapped.isEmpty())
        }
        access.check(false)
        val users = parseLocalAccounts(api.getLocalAccounts(access.profile))
        access.check(false)
        val selectable = cameras.filterTo(sortedSetOf(),::cameraForRole)
        val names = (savedRoles.keys + activeRoles.keys + users.map { it.role }) - setOf("admin","viewer")
        val entries = names.sorted().associateWith { name -> CameraRoleReview(access.account,name,selectable,
            savedRoles[name],activeRoles[name],users.filter { it.role == name }.mapTo(sortedSetOf()) { it.name },
            liveProxy.uses(name) || savedProxy.uses(name),names.any { it != name && it.equals(name,true) }) }
        return RoleDirectory(access.account,selectable,entries,liveProxy.mapped + savedProxy.mapped +
            setOfNotNull(liveProxy.default,savedProxy.default), liveProxy.direct || savedProxy.direct)
    }

    suspend fun save(reviewed: CameraRoleReview, cameras: Set<String>?): String {
        require(editableCameraRole(reviewed.name))
        val now = read().review(reviewed.name)
        if (now != reviewed || !now.consistent) return "This role changed • Review its current access"
        if (cameras == null && !now.canRemove) return "Move assigned accounts and sign-in mappings before removing this role"
        if (cameras != null) {
            require(cameras.isNotEmpty() && now.cameras.containsAll(cameras))
            if (now.similarName || !now.exists && now.members.isNotEmpty()) return "This role name is already in use"
            if (now.saved != null && !now.cameras.containsAll(now.saved)) return "Review the unavailable cameras in Frigate before editing this role"
        }
        if (cameras == now.saved) return "Frigate already has this camera access"
        access.check(true)
        try { api.setCameraRole(access.profile,now.name,cameras) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* A lost reply can follow a live permission change. Read both copies before another edit. */ }
        val after = read().review(now.name)
        return when {
            after.saved != cameras || after.running != cameras -> "Frigate has not confirmed this change • Review the saved and current access"
            cameras == null && after.members.isNotEmpty() -> "Role removed • A local account still names this role"
            cameras == null -> "Frigate removed the role"
            else -> "Frigate is using the selected camera access"
        }
    }
}
