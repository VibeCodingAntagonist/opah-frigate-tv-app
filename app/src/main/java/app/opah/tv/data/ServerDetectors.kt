package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.Tag

internal enum class DetectorSetting(val key: String, val title: String) {
    THREADS("num_threads", "CPU threads"),
    DEVICE("device", "Hardware device");

    fun parse(value: String): JsonPrimitive = when (this) {
        THREADS -> JsonPrimitive(requireNotNull(value.toIntOrNull()?.takeIf { it > 0 }))
        DEVICE -> JsonPrimitive(value.also { require(it.matches(Regex("[A-Za-z0-9_.:, -]{1,64}")) && it.isNotBlank()) })
    }
}

internal data class ServerDetector(
    val name: String,
    val type: String,
    val setting: DetectorSetting?,
    val saved: String?,
    val effective: String?,
    val implicit: Boolean,
    val fingerprint: String?,
    val cameras: List<String>,
)

internal class ServerDetectors(private val api: FrigateGateway, private val access: ServerAdminAccess, private val allowed: Set<String>) {
    suspend fun read(): List<ServerDetector> {
        access.confirmAccount()
        val config = api.getAccountConfiguration(access.profile)
        access.check(false)
        val saved = api.getSavedConfiguration(access.profile)
        val result = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(saved)
            val live = Json.parseToJsonElement(config).jsonObject
            val cameras = live.getValue("cameras").jsonObject.keys.sorted()
            check(allowed.containsAll(cameras) && allowed.containsAll(raw.keys(listOf("cameras"))))
            val section = listOf("detectors")
            val ids = raw.keys(section)
            val effective = live.getValue("detectors").jsonObject
            effective.keys.sorted().filter { editableConfigCamera(it) && it.toIntOrNull() == null }.map { name ->
                val values = effective.getValue(name).jsonObject
                val type = values.getValue("type").jsonPrimitive.content
                val path = section + name
                val implicit = raw.node(section) == null && name == "cpu" && type == "cpu" && effective.size == 1
                val field = when (type) {
                    "cpu" -> DetectorSetting.THREADS
                    "edgetpu", "openvino" -> DetectorSetting.DEVICE
                    else -> null
                }?.takeIf { implicit || name in ids && raw.text(path + "type") == type }
                val node = field?.let { raw.node(path + it.key) }
                val scalar = node as? ScalarNode
                val supported = field?.takeIf { node == null || scalar != null && scalar.tag in setOf(Tag.STR, Tag.INT) &&
                    runCatching { it.parse(scalar.value) }.isSuccess }
                ServerDetector(name, type, supported, scalar?.value?.takeIf { supported != null },
                    supported?.let { (values[it.key] as? JsonPrimitive)?.contentOrNull }, implicit,
                    raw.fingerprint(path), cameras)
            }
        }
        access.check(false)
        return result
    }

    suspend fun save(reviewed: ServerDetector, input: String?): String {
        val field = requireNotNull(reviewed.setting)
        val next = input?.let(field::parse)
        val current = read().singleOrNull { it.name == reviewed.name }
        if (current != reviewed) return "The detector changed • Review it again"
        if (next?.content == current.saved) return "Frigate already has this setting"
        val data = buildJsonObject {
            put("detectors", buildJsonObject {
                put(current.name, buildJsonObject {
                    if (current.implicit) put("type", "cpu")
                    put(field.key, next ?: JsonNull)
                })
            })
        }
        access.check(false)
        try { api.setConfigurationFields(access.profile, data) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Frigate may have saved the change before disconnecting. */ }
        val after = read().singleOrNull { it.name == current.name }
        if (after == null || after.setting != field || after.saved != next?.content) {
            return "Could not confirm the saved setting • Review the detector before trying again"
        }
        val target = next?.content ?: if (field == DetectorSetting.THREADS) "3" else null
        return if (after.effective == target) "Saved • Frigate reports this setting in use"
        else "Saved • Restart Frigate to apply the change"
    }
}
