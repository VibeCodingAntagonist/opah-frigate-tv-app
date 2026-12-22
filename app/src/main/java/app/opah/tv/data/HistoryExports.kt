package app.opah.tv.data

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.network.AuthenticationExpiredException
import app.opah.tv.data.network.FrigateContractOperation
import app.opah.tv.data.network.FrigateGateway
import app.opah.tv.data.network.OpahErrorCode
import app.opah.tv.data.network.OpahException
import app.opah.tv.data.network.frigateApiContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

internal data class HistoryExport(
    val camera: String,
    val start: Long,
    val end: Long,
    val timeLapse: Boolean = false,
    val preset: NamedExportPreset? = null,
) {
    init {
        require(camera.isNotBlank() && start >= 0 && end > start)
        require(!timeLapse || preset == null)
    }

    fun binding(profile: ConnectionProfile, username: String): String {
        val parts = listOf(profile.apiBaseUrl, profile.username, profile.proxyId.orEmpty(),
            profile.withoutSignIn.toString(), username, camera, start.toString(), end.toString()) +
            when {
                timeLapse -> listOf("time-lapse")
                preset != null -> listOf("custom-preset", preset.receiptBinding)
                else -> emptyList()
            }
        val bytes = parts.joinToString("") { "${it.length}:$it" }.toByteArray()
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

internal enum class HistoryExportStatus { SAVED, PROCESSING, FAILED, UNCERTAIN, NO_MATCH }

internal class HistoryExports(
    private val api: FrigateGateway,
    private val parsers: FrigateJsonParsers,
    private val versionPolicy: FrigateVersionPolicy,
) {
    suspend fun save(
        profile: ConnectionProfile,
        username: String,
        version: String,
        range: HistoryExport,
        receipts: ProfileRepository,
        authorized: () -> Boolean,
    ): HistoryExportStatus {
        val contract = frigateApiContract(versionPolicy.evaluate(version))
        contract.require(FrigateContractOperation.SINGLE_EXPORT)
        if (range.timeLapse || range.preset != null) contract.require(FrigateContractOperation.TIME_LAPSE_EXPORT)
        val jobs = contract.supports(FrigateContractOperation.EXPORT_JOBS)
        val key = range.binding(profile, username)
        val candidate = UUID.randomUUID().toString().take(8)
        fun checkAccess() {
            if (!authorized()) throw CancellationException("History access changed")
        }
        checkAccess()
        val receipt = receipts.reserveExport(profile, key, candidate)
        val token = receipt.substringBefore('|')
        var id = receipt.substringAfter('|', "").ifBlank { null }
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val start = format.format(Date(range.start * 1000))
        val speed = when {
            range.timeLapse -> " time-lapse"
            range.preset != null -> " " + range.preset.name
            else -> ""
        }
        val name = "${range.camera.take(120).replace('_', ' ')} $start UTC (${range.end - range.start}s$speed) $token"
        if (candidate == token) {
            if (!authorized()) {
                receipts.updateExportReceipt(key, token, null)
                throw CancellationException("History access changed")
            }
            try {
                val response = when {
                    range.preset != null -> api.startPresetExport(profile, range.camera, range.start.toDouble(), range.end.toDouble(), name, range.preset)
                    range.timeLapse -> api.startTimeLapseExport(profile, range.camera, range.start.toDouble(), range.end.toDouble(), name)
                    else -> api.startRecordingExport(profile, range.camera, range.start.toDouble(), range.end.toDouble(), name)
                }
                id = parsers.parseRecordingExportStart(response).exportId
                receipts.updateExportReceipt(key, token, id)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (error is OpahException && (error is AuthenticationExpiredException ||
                        error.failure.httpStatus in setOf(400, 403, 404, 409, 422, 429))) {
                    receipts.updateExportReceipt(key, token, null)
                    throw error
                }
                // The server may have accepted the write. Keep the receipt and use reads only.
            }
        }

        var status = HistoryExportStatus.UNCERTAIN
        // Only an independent, user-initiated check may retire an unacknowledged request.
        // Never retry in the call that checked it, even if every server list is empty.
        var absent = candidate != token && id == null
        repeat(6) { attempt ->
            if (attempt > 0) delay(1500)
            checkAccess()
            try {
                if (jobs && id == null) {
                    val active = Json.parseToJsonElement(api.getActiveExportJobs(profile)).jsonArray.map { it.jsonObject }
                    if (absent && active.any { !it.rulesOut(name) }) absent = false
                    val jobsByName = active.filter {
                        it["name"]?.jsonPrimitive?.contentOrNull == name
                    }
                    val match = jobsByName.singleOrNull()?.takeIf { it.matches(range, name) }
                    if (jobsByName.isNotEmpty() && match == null) return HistoryExportStatus.UNCERTAIN
                    id = match?.get("id")?.jsonPrimitive?.contentOrNull
                    if (id != null) receipts.updateExportReceipt(key, token, id)
                }
                checkAccess()
                val knownId = id
                if (jobs && knownId != null) {
                    val job = try {
                        Json.parseToJsonElement(api.getExportJob(profile, knownId)).jsonObject
                    } catch (error: OpahException) {
                        if (error.failure.code != OpahErrorCode.NOT_FOUND) throw error
                        null // Finished jobs can expire while their saved recordings remain.
                    }
                    if (job != null) {
                        if (!job.matches(range, name) || job["id"]?.jsonPrimitive?.content != knownId) {
                            return HistoryExportStatus.UNCERTAIN
                        }
                        when (job["status"]?.jsonPrimitive?.content) {
                            "failed", "cancelled" -> {
                                receipts.updateExportReceipt(key, token, null)
                                return HistoryExportStatus.FAILED
                            }
                            "queued", "running" -> {
                                status = HistoryExportStatus.PROCESSING
                                return@repeat
                            }
                            "success" -> Unit
                            else -> return HistoryExportStatus.UNCERTAIN
                        }
                    }
                }
                checkAccess()
                val raw = api.getExports(profile)
                if (absent) {
                    val rows = Json.parseToJsonElement(raw).jsonArray
                    absent = rows.all { it.jsonObject.rulesOut(name) }
                }
                val saved = parsers.parseRecordingExports(raw, setOf(range.camera), requireProgressFlag = true)
                    .singleOrNull { it.name == name && it.createdAt == range.start.toDouble() &&
                        (knownId == null || it.id == knownId) }
                if (saved != null) {
                    if (saved.inProgress) {
                        status = HistoryExportStatus.PROCESSING
                    } else if (api.exportPlaybackUrl(profile, saved) != null) {
                        receipts.updateExportReceipt(key, token, null)
                        return HistoryExportStatus.SAVED
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException || error is AuthenticationExpiredException ||
                    error is OpahException && error.failure.code == OpahErrorCode.PERMISSION_DENIED) throw error
                return HistoryExportStatus.UNCERTAIN
            }
        }
        if (absent && id == null) {
            checkAccess()
            receipts.updateExportReceipt(key, token, null)
            return HistoryExportStatus.NO_MATCH
        }
        return status
    }

    private fun JsonObject.rulesOut(name: String): Boolean {
        val rowName = get("name")?.jsonPrimitive?.contentOrNull
        return !rowName.isNullOrBlank() && rowName != name &&
            !get("id")?.jsonPrimitive?.contentOrNull.isNullOrBlank()
    }

    private fun JsonObject.matches(range: HistoryExport, name: String): Boolean =
        get("camera")?.jsonPrimitive?.contentOrNull == range.camera &&
            get("name")?.jsonPrimitive?.contentOrNull == name &&
            get("request_start_time")?.jsonPrimitive?.doubleOrNull == range.start.toDouble() &&
            get("request_end_time")?.jsonPrimitive?.doubleOrNull == range.end.toDouble()
}
