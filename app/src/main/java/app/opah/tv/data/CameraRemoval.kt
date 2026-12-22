package app.opah.tv.data

import app.opah.tv.data.model.FrigateUserProfile
import app.opah.tv.data.network.FrigateGateway
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode

internal data class CameraRemovalReview(val camera: String, val cameraRevision: String,
    val remainingCameras: String, val roles: List<String>, val removedRoles: List<String>,
    val keepsStream: Boolean, val blocked: String?)

@Serializable
internal data class CameraRemovalRequest(val id: String, val camera: String, val remainingCameras: String,
    val recordings: Int? = null, val events: Int? = null)

internal data class CameraRemovalResult(val request: CameraRemovalRequest, val absent: Boolean, val keepsStream: Boolean,
    val scopeChanged: Boolean = false) {
    val message: String get() = buildList {
        if (absent) {
            add("Frigate no longer lists this camera")
            if (request.recordings != null && request.events != null)
                add("Frigate reported " + request.recordings + " recording entries and " + request.events + " events removed")
            else add("The media cleanup result could not be confirmed")
            add("Use Check media files to review recordings left on disk")
            if (keepsStream) add("The saved live stream remains in Frigate’s configuration")
        } else if (scopeChanged) add("Camera access changed since this request • Check the result in Frigate")
        else add("A camera with this ID is still present • Check Frigate before making another change")
    }.joinToString("\n")
}

internal class CameraRemoval(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val owner: FrigateUserProfile, private val locallyAvailable: (String) -> Boolean,
    private val receipt: suspend () -> CameraRemovalRequest?,
    private val change: suspend (CameraRemovalRequest?,CameraRemovalRequest?) -> Unit,
    private val refresh: suspend (FrigateUserProfile) -> Unit) {
    private fun remaining(cameras: Set<String>,camera: String) = configurationDigest((cameras - camera).sorted().joinToString("\u0000"))

    suspend fun pending(): CameraRemovalRequest? {
        access.confirmAccount()
        return receipt().also { access.check(false); check(it == null || locallyAvailable(it.camera)) }
    }

    suspend fun review(camera: String): CameraRemovalReview {
        require(camera in owner.allowedCameras && editableConfigCamera(camera) && locallyAvailable(camera))
        access.confirmAccount()
        check(receipt()==null)
        val roles = CameraRoles(api,access,owner.allowedCameras).read()
        val saved = api.getSavedConfiguration(access.profile)
        access.check(false)
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(saved)
            val cameras = live.getValue("cameras").jsonObject
            val savedCameras = raw.keys(listOf("cameras"))
            check(camera in cameras && camera in savedCameras && owner.allowedCameras.containsAll(cameras.keys + savedCameras))
            val changedRoles = mutableListOf<String>()
            val removedRoles = mutableListOf<String>()
            var unsafeRole = false
            val rolePath = listOf("auth","roles")
            val effectiveRoles = live.getValue("auth").jsonObject.getValue("roles").jsonObject
            for (name in raw.keys(rolePath) + effectiveRoles.keys) {
                val allowed = (raw.node(rolePath + name) as? SequenceNode)?.value?.map { (it as ScalarNode).value }?.toSet().orEmpty()
                val active = (effectiveRoles[name] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()
                if (camera !in allowed && camera !in active) continue
                changedRoles += name
                if (allowed != active) unsafeRole = true
                if (allowed == setOf(camera)) {
                    removedRoles += name
                    if (name in setOf("viewer","admin") || !roles.review(name).canRemove) unsafeRole = true
                }
            }
            val collision = (savedCameras + cameras.keys).any { it != camera && it.startsWith(camera + "-") }
            val sharedStream = cameras.filterKeys { it != camera }.values.any { definition ->
                val streams = (definition.jsonObject["live"] as? JsonObject)?.get("streams") as? JsonObject
                streams?.values?.any { (it as? JsonPrimitive)?.contentOrNull == camera } == true
            }
            val blocked = when {
                camera.lowercase() in sharedMediaFolders ||
                    camera in raw.keys(listOf("classification","custom")) -> "This camera ID shares a media folder with another Frigate feature"
                collision -> "Another camera shares this snapshot filename prefix"
                sharedStream -> "Another camera uses this live stream"
                unsafeRole -> "Update this camera’s access roles before removal to preserve other accounts’ permissions"
                else -> null
            }
            CameraRemovalReview(camera,requireNotNull(raw.fingerprint(listOf("cameras",camera))),
                remaining(owner.allowedCameras,camera),changedRoles.sorted(),removedRoles.sorted(),
                camera in raw.keys(listOf("go2rtc","streams")),blocked)
        }
        access.check(false)
        return result
    }

    suspend fun remove(reviewed: CameraRemovalReview): CameraRemovalResult {
        check(reviewed.blocked == null && review(reviewed.camera) == reviewed)
        access.check(true)
        val request = CameraRemovalRequest(UUID.randomUUID().toString(),reviewed.camera,reviewed.remainingCameras)
        change(null,request)
        access.check(true)
        val report = try {
            val body = Json.parseToJsonElement(api.removeCameraKeepingExports(access.profile,reviewed.camera)).jsonObject
            if (body["success"]?.jsonPrimitive?.booleanOrNull == true) body["cleanup"] as? JsonObject else null
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        val recordings = (report?.get("recordings") as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
        val events = (report?.get("events") as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
        val acknowledged = if (recordings == null || events == null) request else {
            request.copy(recordings=recordings,events=events).also { change(request,it) }
        }
        return status(acknowledged)
    }

    suspend fun status(request: CameraRemovalRequest): CameraRemovalResult {
        access.check(false)
        check(receipt()==request && locallyAvailable(request.camera))
        val user = api.refreshSession(access.profile)
        check(user.username==owner.username && user.role.equals("admin",true))
        access.check(false)
        if (remaining(user.allowedCameras,request.camera) != request.remainingCameras) {
            // The account may have gained or lost unrelated cameras. A fresh session may retire
            // its own receipt, but cannot attribute this change to the pending removal.
            access.confirmAccount()
            return CameraRemovalResult(request, absent = false, keepsStream = false, scopeChanged = true)
        }
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject.getValue("cameras").jsonObject
        check(user.allowedCameras.containsAll(live.keys))
        access.check(false)
        val saved = api.getSavedConfiguration(access.profile)
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(saved)
            CameraRemovalResult(request,request.camera !in user.allowedCameras && request.camera !in live &&
                raw.node(listOf("cameras",request.camera)) == null,request.camera in raw.keys(listOf("go2rtc","streams")))
        }
        access.check(false)
        if (result.absent && request.camera in owner.allowedCameras) refresh(user)
        return result
    }

    suspend fun finish(result: CameraRemovalResult) {
        check(status(result.request)==result)
        access.check(false)
        change(result.request,null)
    }
}
