package app.opah.tv.data

import app.opah.tv.data.model.MotionSearchPoint
import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode

internal data class CameraZone(
    val id: String, val name: String?, val enabled: Boolean, val points: List<MotionSearchPoint>,
    val labels: Set<String>, val inertia: Int, val loiteringSeconds: Int, val calibrated: Boolean,
    val references: Set<String>, val savedSignature: String?, val liveSignature: String?, val agrees: Boolean,
) {
    val display get() = name ?: id
}

internal data class ZoneList(
    val account: String, val camera: String, val width: Int, val height: Int, val mode: String?,
    val labels: Set<String>, val cameraIds: Set<String>, val zones: Map<String,CameraZone>,
)

internal sealed interface ZoneEdit {
    data class Add(val name: String, val points: List<MotionSearchPoint>) : ZoneEdit
    data class Rename(val name: String) : ZoneEdit
    data class Enabled(val enabled: Boolean) : ZoneEdit
    data class Shape(val points: List<MotionSearchPoint>) : ZoneEdit
    data class Labels(val values: Set<String>) : ZoneEdit
    data class Frames(val value: Int) : ZoneEdit
    data class Dwell(val seconds: Int) : ZoneEdit
    data object Remove : ZoneEdit
}

private fun JsonElement?.zoneStrings(): List<String> = when (this) {
    null, JsonNull -> emptyList()
    is JsonArray -> map { it.jsonPrimitive.content }
    else -> listOf(jsonPrimitive.content)
}

private fun Node?.zoneStrings(): List<String> = when (this) {
    null -> emptyList()
    is ScalarNode -> listOf(value)
    is SequenceNode -> value.map { (it as ScalarNode).value }
    else -> error("Unsupported zone setting")
}

private fun zoneReferences(camera: JsonObject, id: String): Set<String> = buildSet {
    val paths = listOf(
        listOf("review","alerts") to "Alerts", listOf("review","detections") to "Detections",
        listOf("objects","genai") to "Object descriptions", listOf("snapshots") to "Snapshots",
        listOf("mqtt") to "MQTT snapshots", listOf("onvif","autotracking") to "Camera tracking",
    )
    fun required(source: JsonObject, mode: Boolean) {
        for ((path,label) in paths) {
            val group = path.fold<String,JsonObject?>(source) { obj,key -> obj?.get(key) as? JsonObject }
            if (id in group?.get("required_zones").zoneStrings()) add(if (mode) "Mode settings" else label)
        }
    }
    required(camera,false)
    camera["profiles"]?.jsonObject.orEmpty().values.forEach {
        val mode = it.jsonObject
        if (id in mode["zones"]?.jsonObject.orEmpty()) add("Mode settings")
        required(mode,true)
    }
}

internal class CameraZones(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val cameras: Set<String>) {
    suspend fun read(camera: String): ZoneList = readCameraGeometry(api,access,cameras,camera) { raw,config,width,height,mode ->
        val path = listOf("cameras",camera,"zones")
        val live = config.getValue("zones").jsonObject
        val labels = config.getValue("objects").jsonObject.getValue("track").zoneStrings().toSet()
        val rows = (raw.keys(path) + live.keys).associateWith { id ->
            val local = path + id
            val current = (live[id] as? JsonObject).orEmpty()
            val savedShape = raw.node(local+"coordinates").zoneStrings().joinToString(",")
            val liveShape = current["coordinates"].zoneStrings().joinToString(",")
            val savedPoints = cameraPolygonVertices(savedShape,width,height)
            val points = cameraPolygonVertices(liveShape,width,height)
            val name = current["friendly_name"]?.jsonPrimitive?.contentOrNull
            val enabled = current["enabled"]?.jsonPrimitive?.booleanOrNull
            val objects = current["objects"].zoneStrings().toSet()
            val inertia = current["inertia"]?.jsonPrimitive?.intOrNull
            val dwell = current["loitering_time"]?.jsonPrimitive?.intOrNull
            val calibrated = current["distances"].zoneStrings().isNotEmpty() || current["speed_threshold"]?.jsonPrimitive?.doubleOrNull != null
            fun rawValue(field: String) = (raw.node(local+field) as? ScalarNode)?.takeUnless { it.tag == org.yaml.snakeyaml.nodes.Tag.NULL }?.value
            val sameShape = savedShape.isNotBlank() && (savedShape == liveShape ||
                points != null && savedPoints != null && points.size == savedPoints.size &&
                points.zip(savedPoints).all { (a,b) -> kotlin.math.abs(a.x-b.x)<=0.00051 && kotlin.math.abs(a.y-b.y)<=0.00051 })
            val agrees = sameShape &&
                enabled != null && inertia != null && dwell != null &&
                (rawValue("enabled") ?: "true").lowercase().toBooleanStrictOrNull() == enabled &&
                rawValue("friendly_name") == name &&
                (rawValue("inertia") ?: "3").toIntOrNull() == inertia &&
                (rawValue("loitering_time") ?: "0").toIntOrNull() == dwell &&
                raw.node(local+"objects").zoneStrings().toSet() == objects
            CameraZone(id,name,enabled == true,points.orEmpty(),objects,inertia ?: 0,dwell ?: 0,calibrated,
                zoneReferences(config,id),raw.fingerprint(local),live[id]?.toString()?.let(::configurationDigest),agrees)
        }
        ZoneList(access.account,camera,width,height,mode,labels,cameras,rows)
    }

    suspend fun save(reviewed: ZoneList, id: String, change: ZoneEdit): Pair<ZoneList,String> {
        require(editableConfigCamera(id))
        val fresh = read(reviewed.camera)
        val old = fresh.zones[id]
        if (fresh.account != reviewed.account || fresh.mode != null || fresh.mode != reviewed.mode ||
            fresh.width != reviewed.width || fresh.height != reviewed.height || fresh.labels != reviewed.labels || old != reviewed.zones[id])
            return fresh to "The camera settings changed • Review the zone again"
        if (change is ZoneEdit.Add) require(old == null && id !in fresh.cameraIds)
        else require(old != null && old.agrees && old.savedSignature != null)
        fun checkedName(name: String) = name.also { require(it.isNotBlank() && it == it.trim() && it.length <= 100 && it.none(Char::isISOControl)) }
        val patch: JsonElement = when (change) {
            is ZoneEdit.Add -> buildJsonObject {
                put("friendly_name",checkedName(change.name)); put("enabled",true); put("coordinates",cameraPolygonCoordinates(change.points))
            }
            is ZoneEdit.Shape -> buildJsonObject {
                require(old?.calibrated != true || change.points.size == 4)
                put("coordinates",cameraPolygonCoordinates(change.points))
            }
            is ZoneEdit.Rename -> buildJsonObject { put("friendly_name",checkedName(change.name)) }
            is ZoneEdit.Enabled -> buildJsonObject { put("enabled",change.enabled) }
            is ZoneEdit.Labels -> buildJsonObject {
                require(fresh.labels.containsAll(change.values))
                put("objects",buildJsonArray { change.values.sorted().forEach { add(it) } })
            }
            is ZoneEdit.Frames -> buildJsonObject { require(change.value>0); put("inertia",change.value) }
            is ZoneEdit.Dwell -> buildJsonObject { require(change.seconds>=0 && (change.seconds==0 || old?.calibrated!=true)); put("loitering_time",change.seconds) }
            ZoneEdit.Remove -> { require(old!!.references.isEmpty()); JsonNull }
        }
        access.check(change == ZoneEdit.Remove)
        try { api.writeCameraZone(access.profile,reviewed.camera,id,patch) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read the saved and running zone before considering another write. */ }
        val after = read(reviewed.camera)
        val row = after.zones[id]
        val matched = after.mode == null && when (change) {
            ZoneEdit.Remove -> row == null
            else -> row != null && row.agrees && when (change) {
                is ZoneEdit.Add -> row.enabled && row.name == change.name && row.points.isNotEmpty() && cameraPolygonCoordinates(row.points)==cameraPolygonCoordinates(change.points)
                is ZoneEdit.Shape -> row.points.isNotEmpty() && cameraPolygonCoordinates(row.points)==cameraPolygonCoordinates(change.points)
                is ZoneEdit.Rename -> row.name == change.name
                is ZoneEdit.Enabled -> row.enabled == change.enabled
                is ZoneEdit.Labels -> row.labels == change.values
                is ZoneEdit.Frames -> row.inertia == change.value
                is ZoneEdit.Dwell -> row.loiteringSeconds == change.seconds
                ZoneEdit.Remove -> false
            }
        }
        return after to when {
            !matched -> "Frigate has not confirmed the change • Check again before editing"
            change == ZoneEdit.Remove -> "Frigate removed the zone"
            else -> "Frigate is using the saved zone"
        }
    }
}
