package app.opah.tv.data

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.network.FrigateGateway
import app.opah.tv.data.network.OpahErrorCode
import app.opah.tv.data.network.OpahException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

enum class MediaCategory(val key: String, val label: String) {
    EVENT_SNAPSHOTS("event_snapshots", "Activity snapshots"),
    EVENT_THUMBNAILS("event_thumbnails", "Activity thumbnails"),
    REVIEW_THUMBNAILS("review_thumbnails", "Review thumbnails"),
    PREVIEWS("previews", "Recording previews"),
    EXPORTS("exports", "Saved clips"),
    RECORDINGS("recordings", "Camera recordings"),
}

internal data class MediaCounts(val checked: Long, val found: Long, val removed: Long, val stopped: Boolean)

internal data class MediaScan(
    val id: String,
    val status: String,
    val dry: Boolean,
    val categories: Set<MediaCategory>,
    val completedAt: Double?,
    val results: Map<MediaCategory, MediaCounts>,
) {
    val running get() = status == "queued" || status == "running"
    val canClean get() = dry && status == "success" && completedAt != null && results.keys == categories &&
        results.values.none { it.stopped || it.removed != 0L } && results.values.any { it.found > 0 }
}

private fun mediaJobId(raw: String): String = raw.also {
    require(it.isNotBlank() && it.length <= 128 && it.all { c -> c.isLetterOrDigit() || c in "-_" })
}

internal fun parseMediaScan(raw: String): MediaScan? {
    val envelope = Json.parseToJsonElement(raw).jsonObject
    val item = envelope.getValue("job").takeUnless { it == JsonNull }?.jsonObject ?: return null
    require(item["job_type"]?.jsonPrimitive?.content == "media_sync")
    val id = mediaJobId(item.getValue("id").jsonPrimitive.content)
    val status = item.getValue("status").jsonPrimitive.content
    require(status in setOf("queued", "running", "success", "failed", "cancelled"))
    val keys = item.getValue("media_types").jsonArray.map { it.jsonPrimitive.content }
    val types = if (keys == listOf("all")) MediaCategory.entries.toSet() else keys.mapTo(linkedSetOf()) { key ->
        MediaCategory.entries.single { it.key == key }
    }
    require(types.isNotEmpty())
    val results = item["results"] as? JsonObject
    val counts = types.mapNotNull { type ->
        val row = results?.get(type.key) as? JsonObject ?: return@mapNotNull null
        fun count(key: String) = row.getValue(key).jsonPrimitive.long.also { require(it >= 0) }
        type to MediaCounts(count("files_checked"), count("orphans_found"), count("orphans_deleted"),
            row["aborted"]?.jsonPrimitive?.booleanOrNull != false || row["error"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true)
    }.toMap()
    return MediaScan(id, status, item.getValue("dry_run").jsonPrimitive.boolean, types,
        item["end_time"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }, counts)
}

internal class MediaMaintenance(
    private val api: FrigateGateway,
    private val profile: ConnectionProfile,
    private val receipts: ProfileRepository,
    private val account: String,
    private val checkAccess: (cleanup: Boolean) -> Unit,
    private val confirmAccount: suspend () -> Unit,
) {
    suspend fun current(): MediaScan? {
        val current = serverCurrent()
        if (current != null) return current
        val previous = receipts.lastMediaJob(account) ?: return null
        return try { status(previous) }
        catch (error: OpahException) { if (error.failure.code == OpahErrorCode.NOT_FOUND) null else throw error }
    }

    private suspend fun serverCurrent(): MediaScan? {
        checkAccess(false)
        return parseMediaScan(api.getCurrentMediaScan(profile)).also {
            checkAccess(false)
            if (it != null) receipts.rememberMediaJob(profile, account, it.id)
        }
    }

    suspend fun status(id: String): MediaScan {
        checkAccess(false)
        return requireNotNull(parseMediaScan(api.getMediaScan(profile, id))).also {
            check(it.id == id)
            checkAccess(false)
        }
    }

    suspend fun start(categories: Set<MediaCategory>, reviewed: MediaScan? = null): MediaScan {
        require(categories.isNotEmpty())
        val cleanup = reviewed != null
        checkAccess(cleanup)
        val active = serverCurrent()
        if (active?.running == true) return active
        if (reviewed != null) {
            val latest = status(reviewed.id)
            if (latest != reviewed || !latest.canClean || latest.categories != categories ||
                (active != null && active.id != latest.id)) throw MediaCheckRequired()
        }
        confirmAccount()
        checkAccess(cleanup)
        if (reviewed != null && !receipts.claimMediaCleanup(profile, account, reviewed.id)) throw MediaCheckRequired()
        checkAccess(cleanup)
        val id = try {
            val reply = api.startMediaScan(profile, categories, dry = !cleanup)
            mediaJobId(Json.parseToJsonElement(reply).jsonObject.getValue("job").jsonObject.getValue("id").jsonPrimitive.content)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A conflicting or interrupted submission may already be running. Never repeat the POST.
            val observed = serverCurrent()
            if (observed != null && observed.id != active?.id) return observed
            throw error
        }
        checkAccess(false)
        receipts.rememberMediaJob(profile, account, id)
        return status(id)
    }
}

internal class MediaCheckRequired : IllegalStateException()
