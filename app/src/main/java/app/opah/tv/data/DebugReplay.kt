package app.opah.tv.data

import app.opah.tv.data.model.RecordingExport
import app.opah.tv.data.network.FrigateGateway
import app.opah.tv.data.network.OpahErrorCode
import app.opah.tv.data.network.OpahException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal const val REPLAY_CAMERA_PREFIX = "_replay_"

enum class ReplayOverlay(val parameter: String, val label: String) {
    BOXES("bbox", "Object boxes"), TIME("timestamp", "Timestamp"), ZONES("zones", "Zones"),
    MASKS("mask", "Masks"), MOTION("motion", "Motion"), PATHS("paths", "Paths"), REGIONS("regions", "Regions"),
}

internal sealed interface ReplaySource {
    val camera: String
    data class Recording(override val camera: String, val start: Long, val end: Long) : ReplaySource {
        init { require(start >= 0 && end > start) }
    }
    data class Clip(val item: RecordingExport) : ReplaySource {
        override val camera get() = item.camera
    }
}

internal data class ReplayRange(val camera: String, val start: Double, val end: Double) {
    init {
        require(camera.isNotBlank() && !camera.startsWith(REPLAY_CAMERA_PREFIX))
        require(start.isFinite() && end.isFinite() && start >= 0 && end > start)
    }
    val replayCamera get() = REPLAY_CAMERA_PREFIX + camera
}

internal data class ActiveReplay(val range: ReplayRange, val ready: Boolean)
internal data class ReplayResult(val active: ActiveReplay?, val message: String)

internal class DebugReplay(
    private val api: FrigateGateway,
    private val access: ServerAdminAccess,
    private val maySee: (String) -> Boolean,
) {
    suspend fun current(): ActiveReplay? {
        access.check(false)
        val raw = Json.parseToJsonElement(api.getReplayStatus(access.profile)).jsonObject
        access.check(false)
        if (!raw.getValue("active").jsonPrimitive.boolean) return null
        val range = ReplayRange(raw.getValue("source_camera").jsonPrimitive.content,
            raw.getValue("start_time").jsonPrimitive.double, raw.getValue("end_time").jsonPrimitive.double)
        check(maySee(range.camera) && raw.getValue("replay_camera").jsonPrimitive.content == range.replayCamera)
        return ActiveReplay(range, raw.getValue("live_ready").jsonPrimitive.boolean)
    }

    suspend fun start(source: ReplaySource): ReplayResult {
        access.confirmAccount()
        check(maySee(source.camera) && !source.camera.startsWith(REPLAY_CAMERA_PREFIX))
        current()?.let { return ReplayResult(it, "A replay is already running") }
        if (source is ReplaySource.Clip) {
            val clips = FrigateJsonParsers().parseRecordingExports(api.getExports(access.profile), setOf(source.camera), requireProgressFlag = true)
            check(clips.singleOrNull { it.id == source.item.id } == source.item && !source.item.inProgress)
        }
        access.check(false)
        check(maySee(source.camera))
        val note = try {
            when (source) {
                is ReplaySource.Recording -> api.startRecordingReplay(access.profile, source.camera, source.start, source.end)
                is ReplaySource.Clip -> api.startClipReplay(access.profile, source.item.id)
            }
            "Frigate accepted the replay request"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            when ((e as? OpahException)?.failure?.code) {
                OpahErrorCode.NOT_FOUND -> "Frigate could not find this recording"
                OpahErrorCode.PERMISSION_DENIED -> throw e
                else -> "Check the current replay before trying again"
            }
        }
        return ReplayResult(current(), note)
    }

    suspend fun stop(reviewed: ReplayRange): ReplayResult {
        access.confirmAccount()
        val now = current()
        if (now?.range != reviewed) return ReplayResult(now, "The replay changed • Review the current session")
        access.check(true)
        try {
            api.stopReplay(access.profile)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Reconcile even when the acknowledgement is lost. Stop targets the shared server session.
        }
        val after = current()
        return ReplayResult(after, when {
            after == null -> "The server replay has stopped"
            after.range != reviewed -> "A different replay is now running"
            else -> "The server still shows this replay"
        })
    }

    suspend fun frame(reviewed: ReplayRange, overlays: Set<ReplayOverlay>): ByteArray? {
        val before = current()
        if (before?.range != reviewed || !before.ready) return null
        val bytes = api.getReplayFrame(access.profile, reviewed.replayCamera, overlays)
        val after = current()
        return bytes.takeIf { after?.range == reviewed && after.ready }
    }
}
