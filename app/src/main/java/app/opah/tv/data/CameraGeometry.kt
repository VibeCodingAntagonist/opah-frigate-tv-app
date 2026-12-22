package app.opah.tv.data

import app.opah.tv.data.model.MotionSearchPoint
import app.opah.tv.ui.validMotionPolygon
import java.math.BigDecimal
import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Obtain matching saved and effective camera settings within the current administrator's local access. */
internal suspend fun <T> readCameraGeometry(
    api: FrigateGateway,
    access: ServerAdminAccess,
    cameras: Set<String>,
    camera: String,
    parse: (saved: SavedFrigateConfig, running: JsonObject, width: Int, height: Int, activeMode: String?) -> T,
): T {
    require(camera in cameras && editableConfigCamera(camera))
    access.confirmAccount()
    val mode = Frigate018JsonParsers().parseActiveMode(api.getActiveProfile(access.profile))
    access.check(false)
    val running = api.getAccountConfiguration(access.profile)
    access.check(false)
    val saved = api.getSavedConfiguration(access.profile)
    val result = withContext(Dispatchers.Default) {
        val raw = SavedFrigateConfig.parse(saved)
        val views = Json.parseToJsonElement(running).jsonObject.getValue("cameras").jsonObject
        val savedCameras = raw.keys(listOf("cameras"))
        check(cameras.containsAll(views.keys) && cameras.containsAll(savedCameras) && camera in savedCameras)
        val config = views.getValue(camera).jsonObject
        val detect = config.getValue("detect").jsonObject
        parse(raw,config,detect.getValue("width").jsonPrimitive.int,detect.getValue("height").jsonPrimitive.int,mode)
    }
    access.check(false)
    return result
}

internal fun cameraPolygonVertices(raw: String, width: Int, height: Int): List<MotionSearchPoint>? {
    val numbers = raw.split(',').map { it.trim().toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null }
    if (numbers.size !in 6..64 || numbers.size % 2 != 0 || width <= 0 || height <= 0) return null
    val absolute = numbers.any { it > 1 }
    val points = numbers.chunked(2).map { (x,y) ->
        val nx = if (absolute) x / width else x
        val ny = if (absolute) y / height else y
        if (nx !in 0.0..1.0 || ny !in 0.0..1.0) return null
        MotionSearchPoint(nx,ny)
    }
    return points.takeIf(::validMotionPolygon)
}

internal fun cameraPolygonCoordinates(points: List<MotionSearchPoint>): String {
    require(validMotionPolygon(points))
    return points.flatMap { listOf(it.x,it.y) }.joinToString(",") { BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() }
}
