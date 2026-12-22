package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag

internal sealed interface ClassifierSource {
    data class ObjectLabel(val label: String, val attribute: Boolean) : ClassifierSource
    data class CameraArea(val camera: String, val crop: ClassifierCrop) : ClassifierSource
}

internal data class NewClassifier(val name: String, val source: ClassifierSource) {
    init { require(newCameraId(name)) } // Cameras and classification models share the clips directory.

    val fields get() = buildJsonObject {
        put("name", name)
        put("enabled", true)
        when (source) {
            is ClassifierSource.ObjectLabel -> put("object_config", buildJsonObject {
                put("objects", buildJsonArray { add(source.label) })
                put("classification_type", if (source.attribute) "attribute" else "sub_label")
            })
            is ClassifierSource.CameraArea -> put("state_config", buildJsonObject {
                put("motion", true)
                val camera = buildJsonObject { put("crop", JsonArray(source.crop.coordinates.map(::JsonPrimitive))) }
                put("cameras", buildJsonObject { put(source.camera, camera) })
            })
        }
    }
}

internal data class ClassifierChoices(val occupied: Set<String>, val cameras: List<String>, val labels: List<String>)

internal class ClassifierCreation(private val api: FrigateGateway, private val access: ServerAdminAccess,
    private val permitted: Set<String>) {
    private val modelPath = listOf("classification", "custom")

    private suspend fun configuration(): Pair<SavedFrigateConfig, JsonObject> {
        access.confirmAccount()
        val raw = api.getSavedConfiguration(access.profile)
        access.check(false)
        val effective = api.getAccountConfiguration(access.profile)
        return withContext(Dispatchers.Default) {
            val live = Json.parseToJsonElement(effective).jsonObject
            check(permitted.containsAll(live.getValue("cameras").jsonObject.keys))
            SavedFrigateConfig.parse(raw) to live
        }.also { access.check(false) }
    }

    suspend fun choices(): ClassifierChoices {
        val (saved, live) = configuration()
        val cameras = live.getValue("cameras").jsonObject
        val models = live.getValue("classification").jsonObject.getValue("custom").jsonObject
        val occupied = cameras.keys + saved.keys(listOf("cameras")) + saved.keys(modelPath) + models.keys
        val enabled = cameras.filterValues {
            val config = it.jsonObject
            config["enabled"]?.jsonPrimitive?.booleanOrNull != false && config["enabled_in_config"]?.jsonPrimitive?.booleanOrNull != false
        }
        val attributes = (live["model"] as? JsonObject)?.get("all_attributes") as? JsonArray
        val labels = enabled.values.flatMap {
            ((it.jsonObject["objects"] as? JsonObject)?.get("track") as? JsonArray).orEmpty()
        }.filterNot { it in attributes.orEmpty() }.map { it.jsonPrimitive.content }.distinct().sorted()
        return ClassifierChoices(occupied, enabled.keys.filter { editableConfigCamera(it) && it.toIntOrNull() == null }.sorted(), labels)
    }

    suspend fun create(draft: NewClassifier): String {
        val choices = choices()
        if (choices.occupied.any { it.equals(draft.name, ignoreCase = true) })
            return "This name is already in use • Choose a different name"
        val selected = when (val source = draft.source) {
            is ClassifierSource.ObjectLabel -> source.label in choices.labels
            is ClassifierSource.CameraArea -> source.camera in choices.cameras
        }
        if (!selected) return "The camera setup changed • Choose the examples again"
        // A previously removed definition may still have training media under this name.
        val dataset = Json.parseToJsonElement(api.getClassifierDataset(access.profile, draft.name, false)).jsonObject
        access.check(false)
        val waiting = Json.parseToJsonElement(api.getClassifierDataset(access.profile, draft.name, true)).jsonArray
        if (waiting.isNotEmpty() || dataset.getValue("categories").jsonObject.isNotEmpty() ||
            (dataset["training_metadata"] as? JsonObject)?.get("has_trained")?.jsonPrimitive?.booleanOrNull == true)
            return "Frigate already has training data under this name • Choose a different name"
        val fresh = choices()
        if (fresh.occupied.any { it.equals(draft.name, ignoreCase = true) } || choices.cameras != fresh.cameras || choices.labels != fresh.labels)
            return "The camera setup changed • Review the model again"
        access.check(false)
        try { api.createClassifier(access.profile, draft.name, draft.fields) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Check both the configuration file and the running model before reporting. */ }
        val (saved, live) = configuration()
        val running = live.getValue("classification").jsonObject.getValue("custom").jsonObject[draft.name]
        val path = modelPath + draft.name
        return when {
            !matchesClassifierFields(saved.node(path), draft.fields) ->
                "Could not confirm the saved model • Check Frigate before trying again"
            running == null || !matchesRunningClassifier(running, draft.fields) ->
                "Model saved • Frigate has not applied it yet"
            else -> "Frigate saved the model and is using its settings"
        }
    }
}

private fun matchesRunningClassifier(actual: JsonElement, expected: JsonElement): Boolean = when (expected) {
    is JsonObject -> actual is JsonObject && expected.all { (key, field) ->
        actual[key]?.let { matchesRunningClassifier(it, field) && (key != "cameras" || it.jsonObject.keys == field.jsonObject.keys) } == true
    }
    is JsonArray -> actual is JsonArray && actual.size == expected.size &&
        expected.indices.all { matchesRunningClassifier(actual[it], expected[it]) }
    is JsonPrimitive -> if (!expected.isString && expected.doubleOrNull != null)
        actual is JsonPrimitive && !actual.isString && actual.doubleOrNull == expected.doubleOrNull else actual == expected
}

internal fun matchesClassifierFields(actual: Node?, expected: JsonElement): Boolean {
    if (actual == null || actual.anchor != null) return false
    return when (expected) {
        is JsonObject -> {
            if (actual !is MappingNode || actual.isMerged || actual.tag != Tag.MAP) return false
            val fields = actual.value.associate { (it.keyNode as? ScalarNode)?.value to it.valueNode }
            fields.size == actual.value.size && expected.all { (key, field) ->
                val child = fields[key]
                matchesClassifierFields(child, field) && (key != "cameras" || (child as MappingNode).value.size == field.jsonObject.size)
            }
        }
        is JsonArray -> actual is SequenceNode && actual.value.size == expected.size &&
            expected.indices.all { matchesClassifierFields(actual.value[it], expected[it]) }
        is JsonPrimitive -> actual is ScalarNode && when {
            expected.isString -> actual.tag == Tag.STR && actual.value == expected.content
            expected.booleanOrNull != null -> actual.tag == Tag.BOOL && actual.value.equals(expected.content, true)
            else -> actual.tag in setOf(Tag.INT, Tag.FLOAT) && actual.value.toDoubleOrNull() == expected.doubleOrNull
        }
    }
}
