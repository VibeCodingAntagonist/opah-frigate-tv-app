package app.opah.tv.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag
import kotlin.math.round

internal data class ClassifierCrop(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val coordinates get() = listOf(left, top, right, bottom)

    init {
        require(coordinates.all { it in 0.0..1.0 } && right > left && bottom > top)
    }

    fun move(dx: Double, dy: Double): ClassifierCrop {
        val x = dx.coerceIn(-left, 1.0 - right)
        val y = dy.coerceIn(-top, 1.0 - bottom)
        return ClassifierCrop(grid(left + x), grid(top + y), grid(right + x), grid(bottom + y))
    }

    fun resize(step: Double, pictureWidth: Int, pictureHeight: Int): ClassifierCrop {
        require(pictureWidth > 0 && pictureHeight > 0)
        val limit = minOf(pictureWidth, pictureHeight).toDouble()
        val previous = minOf((right - left) * pictureWidth, (bottom - top) * pictureHeight)
        val pixels = (previous + step * limit).coerceIn(minOf(12.0, limit), limit)
        val width = pixels / pictureWidth
        val height = pixels / pictureHeight
        val x = ((left + right - width) / 2).coerceIn(0.0, 1.0 - width)
        val y = ((top + bottom - height) / 2).coerceIn(0.0, 1.0 - height)
        return ClassifierCrop(grid(x), grid(y), grid(x + width), grid(y + height))
    }

    companion object {
        fun from(values: List<Double>): ClassifierCrop {
            require(values.size == 4)
            return ClassifierCrop(values[0], values[1], values[2], values[3])
        }
        private fun grid(value: Double) = round(value.coerceIn(0.0, 1.0) * 1_000_000) / 1_000_000
    }
}

internal data class ClassifierRegion(val model: ClassifierDefinition, val camera: String, val saved: ClassifierCrop,
    val running: ClassifierCrop, val fingerprint: String) {
    val pending get() = saved != running
}

internal fun classifierRegion(raw: String, model: ClassifierDefinition, camera: String): ClassifierRegion {
    require(model.kind == ClassifierKind.STATE && editableConfigCamera(model.name) && model.name.toIntOrNull() == null)
    require(camera in model.regions && editableConfigCamera(camera) && camera.toIntOrNull() == null)
    val config = SavedFrigateConfig.parse(raw)
    val parent = listOf("classification", "custom", model.name)
    val path = parent + listOf("state_config", "cameras", camera, "crop")
    val seq = config.node(path) as? SequenceNode ?: error("No saved region")
    val values = seq.value.map {
        check(it is ScalarNode && it.anchor == null && it.tag in setOf(Tag.INT, Tag.FLOAT))
        it.value.toDouble()
    }
    return ClassifierRegion(model, camera, ClassifierCrop.from(values), ClassifierCrop.from(model.regions.getValue(camera)),
        requireNotNull(config.fingerprint(parent)))
}

internal fun classifierRegionUpdate(region: ClassifierRegion, crop: ClassifierCrop) = buildJsonObject {
    put("classification", buildJsonObject { put("custom", buildJsonObject { put(region.model.name, buildJsonObject {
        put("state_config", buildJsonObject { put("cameras", buildJsonObject { put(region.camera, buildJsonObject {
            put("crop", JsonArray(crop.coordinates.map(::JsonPrimitive)))
        }) }) })
    }) }) })
}
