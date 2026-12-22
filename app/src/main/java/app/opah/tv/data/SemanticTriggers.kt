package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

internal fun editableTriggerId(id: String) = id.length in 1..128 &&
    id.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

internal val semanticTriggerActions = mapOf("notification" to "Send a notification",
    "sub_label" to "Set a sublabel", "attribute" to "Add an attribute")

internal fun triggerActionSummary(actions: Set<String>, attribute: String, sublabel: String?) =
    actions.joinToString(" • ") { key -> when (key) {
        "attribute" -> "Add attribute $attribute"
        "sub_label" -> sublabel?.let { "Set a sublabel • $it" } ?: "Set a sublabel"
        else -> semanticTriggerActions[key] ?: "Server action"
    } }.ifEmpty { "Record matches" }

internal data class SemanticTriggerSettings(val enabled: Boolean, val type: String, val data: String,
    val threshold: BigDecimal, val actions: Set<String>, val displayName: String?)

internal data class SemanticTriggerEntry(val id: String, val saved: SemanticTriggerSettings?,
    val active: SemanticTriggerSettings?, val hasEmbedding: Boolean, val pendingMatch: Boolean = false) {
    val name get() = active?.displayName ?: saved?.displayName ?: id
    val verified get() = !pendingMatch && saved != null && saved == active && hasEmbedding
    val status get() = when {
        pendingMatch -> "Matching change needs verification"
        saved == null && active == null -> "Reference exists without a camera rule"
        !hasEmbedding -> "Reference is missing"
        saved != active -> "Saved and running settings differ"
        active?.enabled == true -> "On"
        else -> "Off"
    }
}

internal data class SemanticTriggerChange(val current: SemanticTriggerEntry?, val message: String)

private fun settings(row: JsonObject): SemanticTriggerSettings {
    fun text(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull
    return SemanticTriggerSettings(
        enabled = row["enabled"]?.jsonPrimitive?.boolean ?: true,
        type = text("type") ?: "description", data = checkNotNull(text("data")),
        threshold = (text("threshold") ?: "0.8").toBigDecimal().stripTrailingZeros(),
        actions = (row["actions"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet(),
        displayName = text("friendly_name")?.takeIf(String::isNotBlank),
    )
}

private fun SavedFrigateConfig.trigger(path: List<String>): SemanticTriggerSettings {
    val row = buildJsonObject {
        for (key in keys(path)) {
            val value = node(path + key) ?: continue
            when (key) {
                "actions" -> {
                    check(value is SequenceNode && value.tag == Tag.SEQ)
                    put(key, buildJsonArray {
                        for (entry in value.value) {
                            check(entry is ScalarNode && entry.anchor == null && entry.tag == Tag.STR)
                            add(entry.value)
                        }
                    })
                }
                "enabled" -> {
                    check(value is ScalarNode && value.tag in setOf(Tag.BOOL, Tag.STR))
                    put(key, value.value.lowercase().toBooleanStrict())
                }
                "type", "data", "friendly_name", "threshold" -> {
                    check(value is ScalarNode)
                    check(value.tag == Tag.STR || key == "threshold" && value.tag in setOf(Tag.FLOAT,Tag.INT) ||
                        key == "friendly_name" && value.tag == Tag.NULL)
                    if (value.tag != Tag.NULL) put(key,value.value)
                }
            }
        }
    }
    return settings(row)
}

internal class SemanticTriggers(private val api: FrigateGateway, private val access: ServerAdminAccess, val camera: String,
    private val writes: Mutex = Mutex(), private val pendingMatch: suspend () -> String? = { null }) {
    init { require(editableConfigCamera(camera)) }

    suspend fun entries(): List<SemanticTriggerEntry> {
        access.confirmAccount()
        val live = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        check(live.getValue("semantic_search").jsonObject.getValue("enabled").jsonPrimitive.boolean)
        val definition = live.getValue("cameras").jsonObject.getValue(camera).jsonObject
        check((definition["enabled"] as? JsonPrimitive)?.booleanOrNull != false)
        val active = ((definition["semantic_search"] as? JsonObject)?.get("triggers") as? JsonObject).orEmpty()
            .mapValues { settings(it.value.jsonObject) }
        access.check(false)
        val yaml = api.getSavedConfiguration(access.profile)
        val saved = withContext(Dispatchers.Default) {
            val raw = SavedFrigateConfig.parse(yaml)
            val path = listOf("cameras",camera,"semantic_search","triggers")
            raw.keys(path).associateWith { raw.trigger(path + it) }
        }
        access.check(false)
        val embeddings = api.getSemanticTriggerNames(access.profile,camera)
        access.check(false)
        val pending = pendingMatch()
        access.check(false)
        return (saved.keys + active.keys + embeddings).map { SemanticTriggerEntry(it,saved[it],active[it],it in embeddings,it == pending) }
            .sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
    }

    suspend fun update(reviewed: SemanticTriggerEntry, name: String? = null, enabled: Boolean? = null,
        actions: Set<String>? = null): SemanticTriggerChange = writes.withLock {
        require(listOf(name != null, enabled != null, actions != null).count { it } == 1)
        require(actions == null || semanticTriggerActions.keys.containsAll(actions))
        require(name == null || name.isNotBlank() && name.length <= 80 && name.none(Char::isISOControl))
        val current = entries().singleOrNull { it.id == reviewed.id }
        if (current != reviewed || !reviewed.verified || !editableTriggerId(reviewed.id)) {
            return@withLock SemanticTriggerChange(current,"The trigger changed • Review its saved and running settings")
        }
        val before = checkNotNull(current.active)
        if (actions != null && !semanticTriggerActions.keys.containsAll(before.actions)) {
            return@withLock SemanticTriggerChange(current,"This trigger uses an action the TV cannot edit")
        }
        val after = before.copy(enabled = enabled ?: before.enabled, displayName = name?.trim() ?: before.displayName,
            actions = actions ?: before.actions)
        if (before == after) return@withLock SemanticTriggerChange(current,"Frigate already has these settings")
        val field = buildJsonObject { when {
            actions != null -> put("actions",buildJsonArray { actions.sorted().forEach { add(it) } })
            enabled != null -> put("enabled",enabled)
            else -> put("friendly_name",after.displayName)
        } }
        access.check(false)
        try { api.setSemanticTriggerFields(access.profile,camera,current.id,field) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* The saved rule, active rule and reference are checked below. */ }
        val result = entries().singleOrNull { it.id == reviewed.id }
        SemanticTriggerChange(result,if (result?.verified == true && result.active == after) "Saved in Frigate"
            else "Frigate has not confirmed this change • Check again before editing")
    }
}
