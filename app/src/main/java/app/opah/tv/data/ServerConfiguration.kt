package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.Tag

internal enum class ServerNumberField(val title: String, val units: String, val path: List<String>) {
    DETECT_FPS("Detection rate", "frames/sec", listOf("detect", "fps")),
    CONTINUOUS_DAYS("Continuous recordings", "days", listOf("record", "continuous", "days")),
    MOTION_DAYS("Motion recordings", "days", listOf("record", "motion", "days"));

    fun number(text: String): BigDecimal {
        val value = text.takeIf { it.length in 1..32 }?.toBigDecimalOrNull() ?: error("Enter a number")
        require(value.scale() in -8..12 && value.precision() <= 20)
        if (this == DETECT_FPS) require(value.intValueExact() > 0)
        else require(value >= BigDecimal.ZERO)
        return value.stripTrailingZeros()
    }
}

internal data class ServerFieldReading(val camera: String?, val field: ServerNumberField, val saved: BigDecimal?,
    val effective: BigDecimal, val parent: BigDecimal?, val affected: List<String>)

internal class SavedFrigateConfig private constructor(private val root: MappingNode) {
    fun node(keys: List<String>): Node? {
        var current: Node = root
        for (key in keys) {
            val parent = current as? MappingNode ?: error("Unsupported configuration structure")
            check(parent.tag == Tag.MAP && parent.anchor == null && !parent.isMerged)
            val matches = parent.value.filter { pair ->
                val name = pair.keyNode as? ScalarNode ?: error("Unsupported configuration key")
                check(name.tag != Tag.MERGE)
                name.value == key
            }
            check(matches.size <= 1)
            current = matches.singleOrNull()?.valueNode ?: return null
        }
        check(current.anchor == null)
        return current
    }

    fun number(keys: List<String>, field: ServerNumberField): BigDecimal? {
        val value = node(keys) ?: return null
        check(value is ScalarNode && value.tag in setOf(Tag.INT, Tag.FLOAT, Tag.STR))
        return field.number(value.value)
    }

    fun keys(path: List<String>): Set<String> {
        val value = node(path) ?: return emptySet()
        check(value is MappingNode && value.tag == Tag.MAP && !value.isMerged)
        val keys = value.value.map { pair ->
            val key = pair.keyNode as? ScalarNode ?: error("Unsupported mapping key")
            check(key.tag != Tag.MERGE)
            key.value
        }
        check(keys.distinct().size == keys.size)
        return keys.toSet()
    }

    fun text(path: List<String>): String? = (node(path) as? ScalarNode)?.takeIf { it.tag == Tag.STR }?.value

    fun fingerprint(path: List<String>): String? = node(path)?.let { entry ->
        val out = java.io.StringWriter()
        Yaml().serialize(entry,out)
        configurationDigest(out.toString())
    }

    companion object {
        fun parse(rawResponse: String): SavedFrigateConfig {
            return try {
                val raw = Json.parseToJsonElement(rawResponse).jsonPrimitive
                require(raw.isString && raw.content.length <= 1_048_576)
                val options = LoaderOptions().apply {
                    codePointLimit = 1_048_576
                    nestingDepthLimit = 60
                    maxAliasesForCollections = 50
                    isAllowDuplicateKeys = false
                }
                SavedFrigateConfig(Yaml(options).compose(raw.content.reader()) as MappingNode)
            } catch (_: Exception) {
                // Parser messages can quote an adjacent credential-bearing line.
                throw IllegalArgumentException("Could not read the saved configuration")
            }
        }
    }
}

internal class ServerConfiguration(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val authorized: Set<String>) {
    suspend fun cameras(): List<String> {
        access.confirmAccount()
        val effective = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        return effective.getValue("cameras").jsonObject.keys.sorted().also {
            check(it.all(authorized::contains))
            access.check(false)
        }.filter(::editableConfigCamera)
    }

    suspend fun read(camera: String?, field: ServerNumberField): ServerFieldReading {
        access.confirmAccount()
        check(camera == null || (camera in authorized && editableConfigCamera(camera)))
        val raw = api.getSavedConfiguration(access.profile)
        val effective = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        val reading = withContext(Dispatchers.Default) {
            val config = SavedFrigateConfig.parse(raw)
            val cameras = effective.getValue("cameras").jsonObject
            check(cameras.keys.all(authorized::contains))
            val scope = camera?.let { listOf("cameras", it) }.orEmpty()
            val source = camera?.let { cameras.getValue(it).jsonObject } ?: effective
            val live = field.path.fold(source as JsonElement) { current, key -> current.jsonObject.getValue(key) }.jsonPrimitive
            val affected = if (camera != null) listOf(camera) else cameras.keys.sorted().filter { id ->
                config.number(listOf("cameras", id) + field.path, field) == null
            }
            ServerFieldReading(camera, field, config.number(scope + field.path, field), field.number(live.content),
                if (camera != null) config.number(field.path, field) else null, affected)
        }
        access.check(false)
        return reading
    }

    suspend fun save(reviewed: ServerFieldReading, proposed: BigDecimal?): String {
        val next = proposed?.let { reviewed.field.number(it.toPlainString()) }
        val fresh = read(reviewed.camera, reviewed.field)
        if (fresh != reviewed) return "The configuration changed • Review the current values"
        if (next == fresh.saved) return "Frigate already has this setting"
        val scope = fresh.camera?.let { listOf("cameras", it) }.orEmpty()
        val keys = scope + fresh.field.path
        val data = keys.asReversed().fold(next?.let { JsonPrimitive(it) } as JsonElement? ?: JsonNull) { value, key ->
            buildJsonObject { put(key, value) }
        }
        access.check(fresh.field != ServerNumberField.DETECT_FPS)
        try { api.setConfigurationFields(access.profile, data.jsonObject) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read the saved field even if the response was interrupted. */ }
        val after = read(fresh.camera, fresh.field)
        if (after.saved != next) return "Could not confirm this setting • Review the saved value before trying again"
        val target = next ?: after.parent ?: if (fresh.field == ServerNumberField.DETECT_FPS) BigDecimal(5) else BigDecimal.ZERO
        return if (after.effective.compareTo(target) == 0) "Saved • Frigate is using this value"
        else "Saved • Restart Frigate to apply this change"
    }
}

internal fun editableConfigCamera(id: String) = !id.startsWith(REPLAY_CAMERA_PREFIX) && id.isNotEmpty() &&
    id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }
