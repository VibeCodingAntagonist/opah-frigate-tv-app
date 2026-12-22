package app.opah.tv.ui.views

import app.opah.tv.data.ServerConfiguration
import app.opah.tv.data.ServerFieldReading
import app.opah.tv.data.ServerNumberField
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeServerConfiguration(
    private val scope: CoroutineScope,
    private val service: ServerConfiguration,
    private val active: () -> Boolean,
    private val name: (String) -> String,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val number: (String, String, String, (String) -> Unit) -> Unit,
    private val reading: (String, String) -> Unit,
    private val protect: (() -> Unit) -> Unit,
) {
    private fun launch(task: suspend () -> Unit) {
        scope.launch {
            try { if (active()) task() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { if (active()) reading("Server configuration", "Could not verify this setting • Reopen it to read Frigate again") }
        }
    }

    fun open() = launch {
        val ids = service.cameras()
        if (active()) choose("Server configuration", "Review global defaults or one camera", listOf(
            Triple("global", "Global defaults", "Applies to cameras that inherit a setting")
        ) + ids.mapIndexed { i, camera -> Triple(i.toString(), name(camera), "Camera overrides") }) { key ->
            fields(key.toIntOrNull()?.let(ids::get))
        }
    }

    private fun fields(camera: String?) {
        choose(camera?.let(name) ?: "Global defaults", "Choose a setting to review",
            ServerNumberField.entries.map { Triple(it.name, it.title, it.units) }) { key ->
            show(camera, ServerNumberField.valueOf(key))
        }
    }

    private fun show(camera: String?, field: ServerNumberField, note: String = ""): Unit = launch {
        val value = service.read(camera, field)
        if (!active()) return@launch
        val subject = camera?.let(name) ?: "Global default"
        val saved = value.saved?.toPlainString() ?: if (camera == null) "Frigate default" else "Inherited"
        val summary = listOf(note, subject, "Saved • " + saved, "In use • " + value.effective.toPlainString() + " " + field.units)
            .filter(String::isNotBlank).joinToString("\n")
        val rows = buildList {
            add(Triple("back", "Done", ""))
            add(Triple("edit", "Change value", field.units))
            if (value.saved != null) add(Triple("inherit", if (camera == null) "Use Frigate default" else "Use global default", "Remove this override"))
        }
        choose(field.title, summary, rows) { key ->
            when (key) {
                "edit" -> number(field.title, "Enter " + field.units, (value.saved ?: value.effective).toPlainString()) { input ->
                    val next = runCatching { field.number(input.trim()) }.getOrNull()
                    if (next == null) show(camera, field, "Enter a valid number for this setting")
                    else review(value, next)
                }
                "inherit" -> review(value, null)
            }
        }
    }

    private fun review(old: ServerFieldReading, next: BigDecimal?) {
        val scopeName = old.camera?.let(name) ?: "Global default"
        val after = next?.toPlainString() ?: "Default"
        val before = old.saved?.toPlainString() ?: "Default"
        val detail = buildList {
            add(scopeName + " • " + old.field.title)
            add(before + " → " + after + " • " + old.field.units)
            add("Cameras affected • " + old.affected.size)
            add("Restart Frigate after saving")
            if (old.field != ServerNumberField.DETECT_FPS) {
                val target = next ?: old.parent ?: BigDecimal.ZERO
                if (target < old.effective) add("Shorter retention can remove existing recordings")
                if (target > old.effective) add("Recordings may be kept longer and use more storage")
            }
        }.joinToString("\n")
        choose("Apply this change?", detail, listOf(Triple("back", "Keep current setting", ""),
            Triple("scope", "Affected cameras", old.affected.size.toString()), Triple("save", "Save on Frigate", ""))) { key ->
            when (key) {
                "back" -> show(old.camera, old.field)
                "scope" -> {
                    if (old.affected.isEmpty()) reading("Affected cameras", "No cameras currently inherit this setting")
                    else choose("Affected cameras", "Select a camera to return to the change",
                        old.affected.mapIndexed { i, id -> Triple(i.toString(), name(id), "") }) { review(old, next) }
                }
                "save" -> {
                    val save = { launch {
                        val note = service.save(old, next)
                        if (active()) show(old.camera, old.field, note)
                    }; Unit }
                    if (old.field == ServerNumberField.DETECT_FPS) save() else protect(save)
                }
            }
        }
    }
}
