package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode

internal fun configurationDigest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

internal fun editableModeId(id: String) = id.length in 1..100 && !id.equals("none",true) &&
    id.all { it == '-' || it == '_' || it.isLetterOrDigit() } && id.any(Char::isLetterOrDigit)

internal enum class ModeCameraField(val label: String, val path: List<String>) {
    SNAPSHOTS("Save snapshots",listOf("snapshots","enabled")),
    REVIEW_ALERTS("Include alerts in Review",listOf("review","alerts","enabled")),
    REVIEW_DETECTIONS("Include detections in Review",listOf("review","detections","enabled")),
}

internal data class ModeFieldValue(val saved: Boolean?, val running: Boolean?, val removalPath: List<String>)
internal data class ModeCameraSettings(val savedSignature: String?, val runningSignature: String?,
    val sections: Set<String>, val fields: Map<ModeCameraField,ModeFieldValue>) {
    val consistent get() = (savedSignature == null) == (runningSignature == null) && fields.values.all { it.saved == it.running }
}

internal data class ModeReading(val account: String, val id: String, val savedName: String?, val runningName: String?,
    val listedName: String?, val active: String?, val availableCameras: Set<String>, val overrides: Map<String,ModeCameraSettings>) {
    val exists get() = savedName != null || runningName != null || listedName != null || overrides.isNotEmpty()
    val consistent get() = savedName == runningName && runningName == listedName && overrides.values.all { it.consistent } &&
        (savedName != null || overrides.isEmpty())
    val display get() = listedName ?: runningName ?: savedName ?: id
}

internal data class ModeDirectory(val active: String?, val names: Map<String,String>, val selected: ModeReading?)
internal data class ModeEditResult(val reading: ModeReading, val message: String)

internal class ModeDefinitions(private val api: FrigateGateway, private val access: ServerAdminAccess, private val allowed: Set<String>) {
    suspend fun list(id: String? = null): ModeDirectory {
        access.confirmAccount()
        val listed = Json.parseToJsonElement(api.getProfiles(access.profile)).jsonObject
        val modes = listed.getValue("profiles").jsonArray.associate {
            val item = it.jsonObject
            item.getValue("name").jsonPrimitive.content to item.getValue("friendly_name").jsonPrimitive.content
        }
        val active = listed.getValue("active_profile").jsonPrimitive.contentOrNull
        access.check(false)
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        val definitions = (live["profiles"] as? JsonObject).orEmpty()
        val liveCameras = live.getValue("cameras").jsonObject
        check(allowed.containsAll(liveCameras.keys))
        access.check(false)
        val yaml = api.getSavedConfiguration(access.profile)
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(yaml)
            val savedCams = raw.keys(listOf("cameras"))
            check(allowed.containsAll(savedCams))
            val selectable = (liveCameras.keys intersect savedCams).filterTo(sortedSetOf(),::editableConfigCamera)
            val root = listOf("profiles")
            val names = (modes.keys + definitions.keys + raw.keys(root)).sorted().associateWith { key ->
                modes[key] ?: raw.text(root+key+"friendly_name") ?: key
            }
            val selected = id?.let { key ->
                val overrides = (liveCameras.keys + savedCams).mapNotNull { camera ->
                    val path = listOf("cameras",camera,"profiles",key)
                    val savedSig = raw.fingerprint(path)
                    val liveRow = ((liveCameras[camera] as? JsonObject)?.get("profiles") as? JsonObject)?.get(key) as? JsonObject
                    if (savedSig == null && liveRow == null) return@mapNotNull null
                    val fields = ModeCameraField.entries.associateWith { field ->
                        val leaf = raw.node(path+field.path)
                        val savedValue = if (leaf == null) null else {
                            check(leaf is ScalarNode)
                            when (leaf.value.lowercase()) {
                                "true","yes","on","1" -> true
                                "false","no","off","0" -> false
                                else -> error("Unsupported Mode setting")
                            }
                        }
                        val liveValue = field.path.fold(liveRow as JsonElement?) { node, part -> (node as? JsonObject)?.get(part) }
                        var removal = field.path
                        while (removal.isNotEmpty() && raw.keys(path+removal.dropLast(1)) == setOf(removal.last())) {
                            removal = removal.dropLast(1)
                        }
                        ModeFieldValue(savedValue,(liveValue as? JsonPrimitive)?.booleanOrNull,removal)
                    }
                    camera to ModeCameraSettings(savedSig,liveRow?.let { configurationDigest(it.toString()) },
                        raw.keys(path)+liveRow.orEmpty().keys,fields)
                }.toMap()
                ModeReading(access.account,key,raw.text(root+key+"friendly_name"),
                    (definitions[key] as? JsonObject)?.get("friendly_name")?.jsonPrimitive?.contentOrNull,
                    modes[key],active, selectable,overrides)
            }
            ModeDirectory(active,names,selected)
        }
        access.check(false)
        return result
    }

    suspend fun read(id: String) = checkNotNull(list(id).selected)

    suspend fun name(reviewed: ModeReading, label: String): ModeEditResult {
        require(label == label.trim() && label.isNotBlank() && label.length <= 100 && label.none(Char::isISOControl))
        val patch = buildJsonObject { put("profiles",buildJsonObject { put(reviewed.id,buildJsonObject { put("friendly_name",label) }) }) }
        return change(reviewed,patch,allowActive = true) { it.consistent && it.listedName == label }
    }

    suspend fun setCameraField(reviewed: ModeReading, camera: String, field: ModeCameraField, value: Boolean?): ModeEditResult {
        require(camera in reviewed.availableCameras && reviewed.savedName != null)
        val current = reviewed.overrides[camera]?.fields?.get(field)
        val path = if (value == null) current?.removalPath ?: field.path else field.path
        var node: JsonElement = JsonPrimitive(value)
        for (part in path.asReversed()) node = JsonObject(mapOf(part to node))
        val data = buildJsonObject { put("cameras",buildJsonObject { put(camera,buildJsonObject {
            put("profiles",buildJsonObject { put(reviewed.id,node) })
        }) }) }
        return change(reviewed,data,allowActive = false) { row ->
            val result = row.overrides[camera]?.fields?.get(field)
            row.consistent && row.listedName == reviewed.listedName && result?.saved == value && result?.running == value
        }
    }

    suspend fun remove(reviewed: ModeReading): ModeEditResult {
        require(reviewed.savedName != null && reviewed.availableCameras.containsAll(reviewed.overrides.keys))
        val deleted = JsonObject(mapOf(reviewed.id to JsonNull))
        val fields = buildJsonObject {
            put("profiles",deleted)
            if (reviewed.overrides.isNotEmpty()) put("cameras",buildJsonObject {
                reviewed.overrides.keys.forEach { camera -> put(camera,buildJsonObject { put("profiles",deleted) }) }
            })
        }
        return change(reviewed,fields,allowActive = false,removing = true) { !it.exists }
    }

    private suspend fun change(reviewed: ModeReading, patch: JsonObject, allowActive: Boolean, removing: Boolean = false,
        matches: (ModeReading) -> Boolean): ModeEditResult {
        require(editableModeId(reviewed.id))
        val current = read(reviewed.id)
        if (!current.consistent || current != reviewed) return ModeEditResult(current,"This Mode changed • Review its current settings")
        if (!allowActive && current.active == current.id) return ModeEditResult(current,"Choose another Mode before changing these camera settings")
        if (matches(current)) return ModeEditResult(current,"Frigate already has these settings")
        access.check(removing)
        try { api.writeModeDefinition(access.profile,patch) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Reread the definition, affected cameras and active Mode before another write. */ }
        val after = read(reviewed.id)
        val message = when {
            !matches(after) -> "Frigate has not confirmed this change • Check again before editing"
            after.active != current.active -> "Saved • The active Mode also changed on the server"
            removing -> "Frigate removed the Mode and its camera settings"
            else -> "Mode settings saved in Frigate"
        }
        return ModeEditResult(after,message)
    }
}
