package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

/** A profile-scoped receipt. Only a salted digest of the source is kept on the TV. */
@Serializable
internal data class CameraEnrollmentRequest(val id: String, val salt: String, val sourceDigest: String)

internal enum class CameraEnrollmentStatus(val message: String) {
    AVAILABLE("Camera ID available"),
    OCCUPIED("A camera or stream already uses this ID"),
    SAVED("Camera saved • Restart Frigate, then refresh the camera list"),
    RUNNING("Frigate lists the new camera and live stream"),
    UNCONFIRMED("The camera has not appeared • Check Frigate before starting again"),
    CHANGED("The camera or stream differs from this request • Review it in Frigate")
}

// Frigate stores these shared collections alongside camera-specific media.
internal val sharedMediaFolders = setOf("faces", "previews", "review", "export", "thumbs", "triggers", "replay")

internal fun newCameraId(id: String): Boolean = id.length in 1..64 && editableConfigCamera(id) &&
    id.any(Char::isLetterOrDigit) && !id.all(Char::isDigit) && id.toIntOrNull() == null &&
    id.lowercase() !in sharedMediaFolders && id.lowercase() !in setOf("birdseye", "exports", "train")

internal fun cameraSourceAddress(source: String, id: String): Boolean {
    if (source.length !in 8..4096 || source.any { it.isWhitespace() || it.isISOControl() }) return false
    val uri = runCatching { URI(source) }.getOrNull() ?: return false
    return uri.scheme in setOf("rtsp", "rtsps") && !uri.host.isNullOrBlank() && uri.rawFragment == null &&
        (uri.port == -1 || uri.port in 1..65535) && !(uri.host.lowercase() in setOf("localhost", "127.0.0.1", "[::1]") &&
        uri.port == 8554 && uri.path.trim('/') == id)
}

internal class CameraEnrollment(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val permitted: Set<String>, private val locallyAvailable: (String) -> Boolean,
    private val receipt: suspend () -> CameraEnrollmentRequest?,
    private val change: suspend (CameraEnrollmentRequest?, CameraEnrollmentRequest?) -> Unit) {
    suspend fun pending(): CameraEnrollmentRequest? {
        access.confirmAccount()
        return receipt().also { access.check(false); check(it == null || locallyAvailable(it.id)) }
    }

    suspend fun status(id: String, claim: CameraEnrollmentRequest?): CameraEnrollmentStatus {
        require(newCameraId(id) && (claim == null || claim.id == id))
        access.confirmAccount()
        check(locallyAvailable(id) && receipt() == claim)
        val saved = api.getSavedConfiguration(access.profile)
        access.check(false)
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject.getValue("cameras").jsonObject
        access.check(false)
        check(permitted.containsAll(live.keys))
        val streams = Json.parseToJsonElement(api.getConfigurationStreamNames(access.profile)).jsonObject.keys
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(saved)
            val camera = listOf("cameras", id)
            val stream = listOf("go2rtc", "streams", id)
            val hasCamera = raw.node(camera) != null
            val hasStream = raw.node(stream) != null
            val savedOwners = raw.keys(listOf("cameras")).filter { name ->
                val labels = listOf("cameras", name, "live", "streams")
                raw.keys(labels).any { label -> raw.text(labels + label) == id }
            }
            val runningOwners = live.filterValues { definition ->
                val labels = (definition.jsonObject["live"] as? JsonObject)?.get("streams") as? JsonObject
                labels?.values?.any { (it as? JsonPrimitive)?.contentOrNull == id } == true
            }.keys
            val otherLibrary = id in raw.keys(listOf("classification", "custom"))
            val exists = hasCamera || hasStream || otherLibrary || id in live || id in streams || savedOwners.isNotEmpty() || runningOwners.isNotEmpty()
            when {
                claim == null -> if (exists) CameraEnrollmentStatus.OCCUPIED else CameraEnrollmentStatus.AVAILABLE
                !exists -> CameraEnrollmentStatus.UNCONFIRMED
                !hasCamera || !hasStream -> CameraEnrollmentStatus.CHANGED
                else -> {
                    val node = raw.node(stream) as? ScalarNode
                    val sameSource = node?.tag == Tag.STR && node.value.endsWith("#backchannel=0") &&
                        configurationDigest(claim.salt + node.value.removeSuffix("#backchannel=0")) == claim.sourceDigest
                    val inputs = raw.node(camera + listOf("ffmpeg", "inputs")) as? SequenceNode
                    val input = inputs?.value?.singleOrNull() as? org.yaml.snakeyaml.nodes.MappingNode
                    val inputPath = input?.value?.singleOrNull { (it.keyNode as? ScalarNode)?.value == "path" }?.valueNode as? ScalarNode
                    val linked = inputPath?.tag == Tag.STR && configurationDigest(claim.salt + inputPath.value) == claim.sourceDigest &&
                        raw.text(camera + listOf("live","streams","Live")) == id && savedOwners == listOf(id) &&
                        runningOwners.all { it == id }
                    when {
                        !sameSource || !linked -> CameraEnrollmentStatus.CHANGED
                        id in live && id in streams -> CameraEnrollmentStatus.RUNNING
                        else -> CameraEnrollmentStatus.SAVED
                    }
                }
            }
        }
        access.check(false)
        check(locallyAvailable(id))
        return result
    }

    suspend fun add(id: String, source: String): CameraEnrollmentStatus {
        require(cameraSourceAddress(source, id))
        check(status(id,null) == CameraEnrollmentStatus.AVAILABLE)
        val salt = UUID.randomUUID().toString()
        val claim = CameraEnrollmentRequest(id,salt,configurationDigest(salt + source))
        access.check(false)
        change(null,claim)
        access.check(false)
        try { api.setConfigurationFields(access.profile, fields(id,source)) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read both saved sections before the owner can begin another request. */ }
        return status(id,claim)
    }

    suspend fun forget(claim: CameraEnrollmentRequest, reviewed: CameraEnrollmentStatus) {
        check(status(claim.id,claim) == reviewed)
        access.check(false)
        change(claim,null)
    }

    private fun fields(id: String, source: String) = buildJsonObject {
        put("go2rtc",buildJsonObject { put("streams",buildJsonObject { put(id,source + "#backchannel=0") }) })
        val input = buildJsonObject {
            put("path",source)
            put("roles",JsonArray(listOf(JsonPrimitive("detect"),JsonPrimitive("record"))))
        }
        put("cameras",buildJsonObject { put(id,buildJsonObject {
            put("enabled",true)
            put("ffmpeg",buildJsonObject { put("inputs",JsonArray(listOf(input))) })
            put("live",buildJsonObject { put("streams",buildJsonObject { put("Live",id) }) })
        }) })
    }
}
