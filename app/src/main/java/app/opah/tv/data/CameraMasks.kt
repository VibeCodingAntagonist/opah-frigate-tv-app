package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode

internal data class CameraMask(
    val id: String, val name: String?, val enabled: Boolean?, val polygons: List<String>,
    val savedSignature: String?, val liveSignature: String?, val inherited: Boolean,
    val agrees: Boolean, val savedName: String?, val savedEnabled: Boolean?, val savedPolygons: List<String>,
) {
    val display get() = name ?: id
}

internal sealed interface CameraMaskTarget {
    data object Motion : CameraMaskTarget
    data class Objects(val label: String? = null) : CameraMaskTarget {
        init { require(label == null || validMaskLabel(label)) }
    }
    val path: List<String> get() = when (this) {
        Motion -> listOf("motion", "mask")
        is Objects -> if (label == null) listOf("objects", "mask") else listOf("objects", "filters", label, "mask")
    }
    val noun get() = if (this == Motion) "motion mask" else "object mask"
    val title get() = if (this == Motion) "Motion masks" else "Object masks"
    val objectScope get() = (this as? Objects)?.let { it.label ?: "All tracked objects" }
}

private fun validMaskLabel(label: String) = label.length in 1..128 && label == label.trim() &&
    label.none { it.isISOControl() || it in "./\\[]" }

internal data class CameraMaskList(val account: String, val camera: String, val width: Int, val height: Int, val activeMode: String?,
    val entries: Map<String, CameraMask>, val target: CameraMaskTarget, val objectLabels: Set<String>, val otherMaskIds: Set<String>)

internal sealed interface MaskChange {
    data class Add(val label: String, val coordinates: String) : MaskChange
    data class Rename(val label: String) : MaskChange
    data class Enable(val value: Boolean) : MaskChange
    data class Draw(val polygon: Int, val coordinates: String) : MaskChange
    data object Remove : MaskChange
}

internal class CameraMasks(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val cameras: Set<String>) {
    suspend fun read(camera: String, target: CameraMaskTarget = CameraMaskTarget.Motion): CameraMaskList =
        readCameraGeometry(api,access,cameras,camera) { raw,config,width,height,active ->
            val global = target.path
            val local = listOf("cameras",camera) + global
            val objects = if (target is CameraMaskTarget.Objects) config.getValue("objects").jsonObject else null
            val filters = objects?.get("filters")?.jsonObject.orEmpty()
            val labels = objects?.get("track")?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
                .filter(::validMaskLabel).toSet()
            if (target is CameraMaskTarget.Objects && target.label != null) require(target.label in labels)
            val masks = global.drop(1).fold(config.getValue(global.first()).jsonObject) { node, key -> node[key]?.jsonObject ?: JsonObject(emptyMap()) }
            val otherMaskIds = buildSet {
                if (target is CameraMaskTarget.Objects) {
                    if (target.label != null) addAll(objects?.get("mask")?.jsonObject.orEmpty().keys)
                    filters.filterKeys { it != target.label }.values.forEach { filter ->
                        addAll(filter.jsonObject["mask"]?.jsonObject.orEmpty().keys)
                    }
                }
            }
            val entries = (raw.keys(local) + masks.keys).associateWith { id ->
                val path = local + id
                val parent = raw.node(global+id) != null || (target is CameraMaskTarget.Objects && target.label != null &&
                    (raw.node(listOf("cameras",camera,"objects","mask",id)) != null || raw.node(listOf("objects","mask",id)) != null))
                val row = masks[id] as? JsonObject
                val label = (row?.get("friendly_name") as? JsonPrimitive)?.contentOrNull
                val enabled = (row?.get("enabled") as? JsonPrimitive)?.booleanOrNull
                val polygons = when (val coords = row?.get("coordinates")) {
                    is JsonArray -> coords.map { it.jsonPrimitive.content }
                    is JsonPrimitive -> listOfNotNull(coords.contentOrNull)
                    else -> emptyList()
                }
                val coordinateNode = raw.node(path+"coordinates")
                val savedPolygons = when (coordinateNode) {
                    is ScalarNode -> listOf(coordinateNode.value)
                    is SequenceNode -> coordinateNode.value.mapNotNull { (it as? ScalarNode)?.value }
                    else -> emptyList()
                }
                val savedEnabled = (raw.node(path+"enabled") as? ScalarNode)?.value?.lowercase()
                val savedLabel = raw.text(path+"friendly_name")
                val agrees = row != null && enabled != null && polygons.isNotEmpty() &&
                    (savedPolygons.isEmpty() || savedPolygons == polygons) &&
                    (savedEnabled == null || savedEnabled.toBooleanStrictOrNull() == enabled) &&
                    (savedLabel == null || savedLabel == label)
                CameraMask(id,label,enabled,polygons,raw.fingerprint(path),row?.let { configurationDigest(it.toString()) },parent,agrees,
                    savedLabel,savedEnabled?.toBooleanStrictOrNull(),savedPolygons)
            }
            CameraMaskList(access.account,camera,width,height,
                active,entries,target,labels,otherMaskIds)
        }

    suspend fun save(reviewed: CameraMaskList, id: String, change: MaskChange): Pair<CameraMaskList,String> {
        require(editableConfigCamera(id))
        val fresh = read(reviewed.camera, reviewed.target)
        val old = fresh.entries[id]
        if (fresh.account != reviewed.account || fresh.activeMode != null || fresh.activeMode != reviewed.activeMode ||
            fresh.width != reviewed.width || fresh.height != reviewed.height || old != reviewed.entries[id])
            return fresh to "The camera settings changed • Check the mask again"
        if (change is MaskChange.Add) require(old == null && id !in fresh.otherMaskIds)
        else require(old != null && old.agrees && old.savedSignature != null)
        fun label(s: String): String = s.also { require(it.isNotBlank() && it == it.trim() && it.length <= 100 && it.none(Char::isISOControl)) }
        fun drawn(s: String): String = s.also { require(cameraPolygonVertices(it,fresh.width,fresh.height) != null) }
        val updated = if (change is MaskChange.Draw) {
            require(change.polygon in old!!.polygons.indices)
            old.polygons.toMutableList().also { it[change.polygon] = drawn(change.coordinates) }
        } else emptyList()
        val patch = when (change) {
            is MaskChange.Add -> buildJsonObject { put("friendly_name",label(change.label)); put("coordinates",drawn(change.coordinates)); put("enabled",true) }
            is MaskChange.Rename -> buildJsonObject { put("friendly_name",label(change.label)) }
            is MaskChange.Enable -> buildJsonObject { put("enabled",change.value) }
            is MaskChange.Draw -> buildJsonObject { put("coordinates",if (updated.size == 1) JsonPrimitive(updated.single()) else JsonArray(updated.map(::JsonPrimitive))) }
            MaskChange.Remove -> JsonNull
        }
        access.check(change == MaskChange.Remove)
        try {
            when (val target = reviewed.target) {
                CameraMaskTarget.Motion -> api.writeCameraMotionMask(access.profile,fresh.camera,id,patch)
                is CameraMaskTarget.Objects -> api.writeCameraObjectMask(access.profile,fresh.camera,target.label,id,patch)
            }
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Check the saved and active mask after a lost response. */ }
        val after = read(reviewed.camera, reviewed.target)
        val result = after.entries[id]
        val matches = when (change) {
            is MaskChange.Add -> result?.agrees == true && result.savedSignature != null && result.name == change.label &&
                result.enabled == true && result.savedEnabled == true && result.savedName == change.label &&
                result.polygons == listOf(change.coordinates) && result.savedPolygons == result.polygons
            is MaskChange.Rename -> result?.agrees == true && result.name == change.label && result.savedName == change.label
            is MaskChange.Enable -> result?.agrees == true && result.enabled == change.value && result.savedEnabled == change.value
            is MaskChange.Draw -> result?.agrees == true && result.polygons == updated && result.savedPolygons == updated
            MaskChange.Remove -> result == null || (result.savedSignature == null && result.inherited && result.agrees)
        }
        return after to when {
            !matches || after.activeMode != null -> "Frigate has not confirmed the change • Check again before editing"
            change == MaskChange.Remove && result != null -> "Camera override removed • Frigate is using the inherited mask"
            change == MaskChange.Remove -> "Frigate removed the " + reviewed.target.noun
            else -> "Frigate is using the saved " + reviewed.target.noun
        }
    }
}
