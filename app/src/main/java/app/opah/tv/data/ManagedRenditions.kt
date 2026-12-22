package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class TvRenditionClaim(
    val width: Int, val height: Int, val hadLive: Boolean, val hadStreams: Boolean,
    val fallback: Map<String, String>, val wantsRemoval: Boolean = false,
)

internal enum class TvRenditionStatus(val message: String) {
    NEW("Ready to create a TV stream"),
    UNAVAILABLE("This camera needs its own configured source and a free TV stream name"),
    SAVED("Saved • Restart Frigate to make this stream available"),
    READY("Frigate lists this camera’s TV stream"),
    CHANGED("The stream configuration changed • Review it in Frigate"),
    UNCONFIRMED("The requested stream is absent • Check the saved configuration before starting again"),
    REMOVING("Removal saved • Restart Frigate to stop the running stream"),
    REMOVED("Frigate no longer lists this stream"),
}

internal data class TvRenditionReview(val camera: String, val status: TvRenditionStatus, val claim: TvRenditionClaim?,
    val hadLive: Boolean, val hadStreams: Boolean, val fallback: Map<String,String>, val savedLabels: Map<String,String>,
    val liveKeys: Set<String>) {
    val canRemove get() = status in setOf(TvRenditionStatus.SAVED, TvRenditionStatus.READY)
}

internal class ManagedRenditions(
    private val api: FrigateGateway, private val access: ServerAdminAccess, private val allowed: Set<String>,
    private val loadClaim: suspend (String) -> TvRenditionClaim?,
    private val saveClaim: suspend (String, TvRenditionClaim?, TvRenditionClaim?) -> Unit,
    private val writes: Mutex,
) {
    suspend fun cameras(): List<String> {
        access.confirmAccount()
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        return config.getValue("cameras").jsonObject.filter { (id, definition) ->
            check(id in allowed)
            editableConfigCamera(id) && (definition.jsonObject["enabled"] as? JsonPrimitive)?.booleanOrNull != false
        }.keys.sorted().also { access.check(false) }
    }

    suspend fun review(camera: String): TvRenditionReview {
        check(camera in allowed && editableConfigCamera(camera))
        access.confirmAccount()
        val claim = loadClaim(camera)
        val raw = api.getSavedConfiguration(access.profile)
        val effective = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        val running = Json.parseToJsonElement(api.getConfigurationStreamNames(access.profile)).jsonObject.keys
        val review = withContext(Dispatchers.Default) {
            val saved = SavedFrigateConfig.parse(raw)
            val alias = alias(camera)
            val effectiveCams = effective.getValue("cameras").jsonObject
            val savedCams = saved.keys(listOf("cameras"))
            check(allowed.containsAll(savedCams) && allowed.containsAll(effectiveCams.keys) && camera in savedCams)
            val livePath = listOf("cameras",camera,"live")
            val streamsPath = livePath + "streams"
            val labels = saved.keys(streamsPath).associateWith { checkNotNull(saved.text(streamsPath + it)) }
            val currentCamera = effectiveCams.getValue(camera).jsonObject
            fun effectiveLabels(definition: JsonElement): Map<String,String> {
                val live = definition.jsonObject["live"] as? JsonObject
                return (live?.get("streams") as? JsonObject).orEmpty().mapValues { it.value.jsonPrimitive.content }
            }
            fun owns(id: String, target: String): Boolean {
                val path = listOf("cameras",id,"live","streams")
                return id == target || saved.keys(path).any { saved.text(path + it) == target }
            }
            val aliasOwners = savedCams.filter { owns(it, alias) }.toSet()
            val runningOwners = effectiveCams.filter { (id, definition) -> id == alias || alias in effectiveLabels(definition).values }.keys
            val existing = saved.keys(listOf("go2rtc","streams"))
            val rawAlias = listOf("go2rtc","streams",alias)
            val aliasesExist = alias in existing || aliasOwners.isNotEmpty()
            val runtimePresent = alias in running || runningOwners.isNotEmpty()
            val claimed = claim != null && saved.text(rawAlias) == template(camera, claim) &&
                labels[LABEL] == alias && aliasOwners == setOf(camera)
            val runtimeMatches = runningOwners == setOf(camera) && alias in running
            val hadLive = saved.node(livePath) != null
            val hadStreams = saved.node(streamsPath) != null
            // Frigate supplies a default mapping when no explicit streams have been saved.
            val fallback = if (hadStreams) emptyMap() else effectiveLabels(currentCamera).ifEmpty { mapOf(camera to camera) }
            val status = when {
                claim == null -> {
                    val usable = (currentCamera["enabled"] as? JsonPrimitive)?.booleanOrNull != false &&
                        camera in existing && camera in running && savedCams.filter { owns(it,camera) } == listOf(camera) &&
                        effectiveCams.filter { (id, value) -> id == camera || camera in effectiveLabels(value).values }.keys == setOf(camera) &&
                        !aliasesExist && !runtimePresent && LABEL !in labels && LABEL !in fallback &&
                        fallback.keys.all(::editableLabel)
                    if (usable) TvRenditionStatus.NEW else TvRenditionStatus.UNAVAILABLE
                }
                claimed && (runningOwners - camera).isNotEmpty() -> TvRenditionStatus.CHANGED
                claimed && runtimeMatches -> TvRenditionStatus.READY
                claimed -> TvRenditionStatus.SAVED
                aliasesExist -> TvRenditionStatus.CHANGED
                claim.wantsRemoval && runtimePresent -> TvRenditionStatus.REMOVING
                claim.wantsRemoval -> TvRenditionStatus.REMOVED
                runtimePresent -> TvRenditionStatus.CHANGED
                else -> TvRenditionStatus.UNCONFIRMED
            }
            TvRenditionReview(camera,status,claim,hadLive,hadStreams,fallback,labels,saved.keys(livePath))
        }
        access.check(false)
        return review
    }

    suspend fun create(reviewed: TvRenditionReview, width: Int, height: Int): TvRenditionReview = writes.withLock {
        require((width to height) in sizes)
        check(reviewed.status == TvRenditionStatus.NEW && review(reviewed.camera) == reviewed)
        val camera = reviewed.camera
        val claim = TvRenditionClaim(width,height,reviewed.hadLive,reviewed.hadStreams,reviewed.fallback)
        access.check(false)
        saveClaim(camera,null,claim)
        val streams = buildJsonObject {
            claim.fallback.forEach { (label, id) -> put(label,id) }
            put(LABEL,alias(camera))
        }
        write(camera,claim,buildJsonObject { put("streams",streams) })
        review(camera)
    }

    suspend fun remove(reviewed: TvRenditionReview): TvRenditionReview = writes.withLock {
        check(reviewed.canRemove && review(reviewed.camera) == reviewed)
        access.check(true)
        val claim = requireNotNull(reviewed.claim)
        val removing = claim.copy(wantsRemoval = true)
        saveClaim(reviewed.camera,claim,removing)
        val onlyOriginalFallback = !claim.hadStreams && (reviewed.savedLabels - LABEL) == claim.fallback
        val live = when {
            onlyOriginalFallback && !claim.hadLive && reviewed.liveKeys == setOf("streams") -> JsonNull
            onlyOriginalFallback -> buildJsonObject { put("streams",JsonNull) }
            else -> buildJsonObject { put("streams", buildJsonObject { put(LABEL,JsonNull) }) }
        }
        write(reviewed.camera,removing,live)
        review(reviewed.camera)
    }

    suspend fun clear(reviewed: TvRenditionReview) = writes.withLock {
        check(reviewed.status in setOf(TvRenditionStatus.REMOVED,TvRenditionStatus.UNCONFIRMED))
        check(review(reviewed.camera) == reviewed)
        saveClaim(reviewed.camera,reviewed.claim,null)
    }

    private suspend fun write(camera: String, receipt: TvRenditionClaim, live: JsonElement) {
        val changes = buildJsonObject {
            put("go2rtc",buildJsonObject { put("streams",buildJsonObject {
                put(alias(camera),if (receipt.wantsRemoval) JsonNull else JsonPrimitive(template(camera,receipt)))
            }) })
            put("cameras",buildJsonObject { put(camera,buildJsonObject { put("live",live) }) })
        }
        access.check(receipt.wantsRemoval)
        try { api.setConfigurationFields(access.profile,changes) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* The caller rereads both saved and running configuration. */ }
    }

    companion object {
        const val LABEL = "TV compatible"
        val sizes = listOf(640 to 360, 320 to 180, 160 to 90)
        fun alias(camera: String) = "opah_tv_" + camera
        private fun template(camera: String, claim: TvRenditionClaim) =
            "ffmpeg:" + camera + "#video=h264#width=" + claim.width + "#height=" + claim.height + "#audio=aac"
        private fun editableLabel(label: String) = label.isNotBlank() && label.length <= 120 &&
            label.none { it.isISOControl() || it in ".[]" }
    }
}
