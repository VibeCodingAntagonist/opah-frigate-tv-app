package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.*

internal enum class CameraInputRole(val key: String, val label: String) {
    DETECT("detect", "Detection"), RECORD("record", "Recording"), AUDIO("audio", "Audio detection")
}

internal data class CameraInputReading(
    val camera: String,
    val saved: List<Set<CameraInputRole>>,
    val running: List<Set<CameraInputRole>>,
    val recording: Boolean,
    val audio: Boolean,
    val fingerprint: String,
) {
    val assigned: List<Set<CameraInputRole>> get() = if (saved.size == 1)
        listOf(saved.single() + CameraInputRole.DETECT + CameraInputRole.RECORD) else saved

    fun allows(roles: List<Set<CameraInputRole>>): Boolean {
        if (roles.size != saved.size || roles.isEmpty()) return false
        val flat = roles.flatten()
        if (flat.distinct().size != flat.size || CameraInputRole.DETECT !in flat) return false
        if (CameraInputRole.RECORD !in flat && (recording || roles.size == 1)) return false
        return !audio || CameraInputRole.AUDIO in flat
    }
}

// The config endpoint updates a whole input list. Keep original source strings and argument lists
// inside the operation, and give the presentation layer only role names and a conflict fingerprint.
private class InputConfiguration(val reading: CameraInputReading, val inputs: List<JsonObject>)

internal class CameraInputs(private val api: FrigateGateway, private val access: ServerAdminAccess, private val allowed: Set<String>) {
    suspend fun read(camera: String): CameraInputReading = configuration(camera).reading

    private suspend fun configuration(camera: String): InputConfiguration {
        require(camera in allowed && editableConfigCamera(camera) && camera.toIntOrNull() == null)
        access.confirmAccount()
        val live = api.getAccountConfiguration(access.profile)
        access.check(false)
        val saved = api.getSavedConfiguration(access.profile)
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(saved)
            val cameras = Json.parseToJsonElement(live).jsonObject.getValue("cameras").jsonObject
            check(allowed.containsAll(cameras.keys) && allowed.containsAll(raw.keys(listOf("cameras"))))
            val config = cameras.getValue(camera).jsonObject
            val path = listOf("cameras", camera, "ffmpeg", "inputs")
            val rawInputs = raw.node(path) as? SequenceNode ?: error("No configured inputs")
            val originals = rawInputs.value.map { parseInput(it) }
            check(originals.isNotEmpty())
            val running = config.getValue("ffmpeg").jsonObject.getValue("inputs").jsonArray.map { roles(it.jsonObject) }
            val savedRoles = originals.map(::roles)
            val reading = CameraInputReading(camera, savedRoles, running,
                config.getValue("record").jsonObject.getValue("enabled").jsonPrimitive.boolean,
                config.getValue("audio").jsonObject.getValue("enabled").jsonPrimitive.boolean,
                requireNotNull(raw.fingerprint(path)))
            InputConfiguration(reading, originals)
        }
        access.check(false)
        return result
    }

    suspend fun save(reviewed: CameraInputReading, draft: List<Set<CameraInputRole>>): String {
        require(reviewed.allows(draft))
        val fresh = configuration(reviewed.camera)
        if (fresh.reading != reviewed) return "The inputs changed • Review the current settings"
        if (draft == reviewed.assigned) return "Frigate already has these roles"
        val submitted = if (draft.size == 1) {
            val original = reviewed.saved.single()
            listOf(if (CameraInputRole.AUDIO in draft.single()) original + CameraInputRole.AUDIO else original - CameraInputRole.AUDIO)
        } else draft
        val inputs = fresh.inputs.mapIndexed { index, original ->
            if (submitted[index] == reviewed.saved[index]) original else JsonObject(original + ("roles" to
                JsonArray(CameraInputRole.entries.filter { it in submitted[index] }.map { JsonPrimitive(it.key) })))
        }
        val fields = buildJsonObject { put("cameras", buildJsonObject { put(reviewed.camera, buildJsonObject {
            put("ffmpeg", buildJsonObject { put("inputs", JsonArray(inputs)) })
        }) }) }
        access.check(false)
        try { api.setConfigurationFields(access.profile, fields) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Check the saved inputs before another write. */ }
        val after = configuration(reviewed.camera)
        if (after.reading.saved != submitted || after.inputs.map { it - "roles" } != fresh.inputs.map { it - "roles" }) {
            return "Could not confirm the input settings • Review the camera before trying again"
        }
        return if (after.reading.running == draft) "Saved • Frigate reports these input roles in use"
        else "Saved • Restart Frigate to use the new input roles"
    }

    private fun roles(input: JsonObject): Set<CameraInputRole> {
        val values = (input["roles"] as? JsonArray).orEmpty().map { value ->
            CameraInputRole.entries.single { it.key == value.jsonPrimitive.content }
        }
        require(values.size == values.distinct().size)
        return values.toSet()
    }

    private fun parseInput(node: Node): JsonObject {
        check(node is MappingNode && node.anchor == null && !node.isMerged && node.tag == Tag.MAP)
        val values = linkedMapOf<String, JsonElement>()
        fun string(value: Node): String {
            check(value is ScalarNode && value.tag == Tag.STR && value.anchor == null)
            return value.value
        }
        for (entry in node.value) {
            val key = string(entry.keyNode)
            check(key !in values)
            val value = entry.valueNode
            values[key] = if (value is SequenceNode && value.tag == Tag.SEQ && value.anchor == null)
                JsonArray(value.value.map { JsonPrimitive(string(it)) }) else JsonPrimitive(string(value))
        }
        check(values["path"] is JsonPrimitive && values.getValue("path").jsonPrimitive.content.isNotBlank())
        return JsonObject(values)
    }
}
