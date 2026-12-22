package app.opah.tv.data

import app.opah.tv.data.model.CameraTrackingConfig
import app.opah.tv.data.model.RecordingSegment
import kotlinx.serialization.json.*

internal data class TrackingBox(val x: Float, val y: Float, val width: Float, val height: Float)

internal fun CameraTrackingConfig.matchesPicture(width: Int, height: Int, pixelRatio: Float): Boolean {
    val detectWidth = this.width ?: return false
    val detectHeight = this.height ?: return false
    if (minOf(width, height, detectWidth, detectHeight) <= 0 || !pixelRatio.isFinite() || pixelRatio <= 0f) return false
    val recordedAspect = width * pixelRatio / height
    val detectAspect = detectWidth.toFloat() / detectHeight
    return kotlin.math.abs(recordedAspect / detectAspect - 1f) <= .04f
}

internal data class TrackingMoment(
    val timestamp: Double,
    val sourceId: String,
    val kind: String,
    val label: String,
    val box: TrackingBox?,
    val attribute: String?,
    val attributeBox: TrackingBox?,
)

internal data class HistoryTracking(
    val camera: String,
    val config: CameraTrackingConfig?,
    val moments: List<TrackingMoment>,
    val limited: Boolean,
) {
    fun momentsInRange(start: Double, end: Double, offsetMillis: Int): List<TrackingMoment> =
        moments.filter { moment ->
            val time = moment.timestamp + offsetMillis / 1000.0
            time >= start && time < end
        }

    fun visible(recordTime: Double, offsetMillis: Int, segment: RecordingSegment): List<TrackingMoment> {
        val detectTime = recordTime - offsetMillis / 1000.0
        val frameSeconds = 1.0 / (config?.fps ?: return emptyList()).coerceIn(1, 120)
        val latest = linkedMapOf<String, TrackingMoment>()
        for (moment in moments) {
            if (moment.timestamp > detectTime + 0.0005) break
            val mappedTime = moment.timestamp + offsetMillis / 1000.0
            if (detectTime - moment.timestamp >= frameSeconds || mappedTime < segment.startTime || mappedTime >= segment.endTime) continue
            if (moment.kind == "gone") latest.remove(moment.sourceId)
            else if (moment.box != null) latest[moment.sourceId] = moment
        }
        return latest.values.toList()
    }
}

internal const val MAX_TRACKING_MOMENTS = 200

internal fun readHistoryTracking(
    raw: String, camera: String, from: Double, until: Double, config: CameraTrackingConfig?, showRecognition: Boolean,
): HistoryTracking {
    val root = Json.parseToJsonElement(raw).jsonObject
    val hours = root.getValue("hours").jsonObject
    val count = root.getValue("count").jsonPrimitive.int
    val moments = buildList {
        for (hour in hours.values) for (element in hour.jsonArray) {
            val row = element as? JsonObject ?: continue
            val time = row["timestamp"]?.jsonPrimitive?.doubleOrNull ?: continue
            if (row["camera"]?.jsonPrimitive?.content != camera || !time.isFinite() || time !in from..until) continue
            val source = row["source"]?.jsonPrimitive?.content
            val id = row["source_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
            val kind = row["class_type"]?.jsonPrimitive?.contentOrNull ?: continue
            val data = row["data"] as? JsonObject ?: continue
            fun text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull?.trim()?.take(70)?.takeIf(String::isNotEmpty)
            val tracked = source == "tracked_object"
            add(TrackingMoment(time, id, kind, if (showRecognition) text("label") ?: "Activity" else "Activity",
                if (tracked) trackingBox(data["box"]) else null,
                if (tracked && showRecognition) text("attribute") else null,
                if (tracked && showRecognition) trackingBox(data["attribute_box"]) else null))
        }
    }.sortedWith(compareBy<TrackingMoment> { it.timestamp }.thenBy { it.kind == "gone" }).takeLast(MAX_TRACKING_MOMENTS)
    return HistoryTracking(camera, config, moments, count > MAX_TRACKING_MOMENTS)
}

private fun trackingBox(raw: JsonElement?): TrackingBox? {
    val values = (raw as? JsonArray)?.map { (it as? JsonPrimitive)?.floatOrNull ?: return null } ?: return null
    if (values.size != 4 || values.any { !it.isFinite() }) return null
    val (x, y, w, h) = values
    if (x < 0f || x >= 1f || y < 0f || y >= 1f || w <= 0 || h <= 0 || x + w > 1.001f || y + h > 1.001f) return null
    return TrackingBox(x, y, minOf(w, 1f - x), minOf(h, 1f - y))
}
