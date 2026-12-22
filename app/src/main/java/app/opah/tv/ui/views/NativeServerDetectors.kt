package app.opah.tv.ui.views

import app.opah.tv.data.DetectorSetting
import app.opah.tv.data.ServerDetector
import app.opah.tv.data.ServerDetectors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeServerDetectors(
    private val service: ServerDetectors,
    private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val enter: (String, String, String, (String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    private val name: (String) -> String,
) {
    fun open(message: String = "") {
        scope.launch {
            try {
                if (!active()) return@launch
                val rows = service.read()
                if (!active()) return@launch
                if (rows.isEmpty()) { note("Frigate has no detectors to review"); return@launch }
                choose("Object detectors", listOf(message, "These detectors share work from all cameras").filter(String::isNotBlank).joinToString("\n"),
                    rows.mapIndexed { index, row -> Triple("detector$index", row.name, row.type) }) {
                    details(rows[it.removePrefix("detector").toInt()])
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not read the detectors • Check your access in Frigate") }
        }
    }

    private fun details(row: ServerDetector) {
        val field = row.setting
        val hint = if (field == null) "Review this detector’s hardware settings in Frigate"
        else field.title + " • Saved " + (row.saved ?: "Frigate default") + " • In use " + (row.effective ?: "Frigate default")
        val options = buildList {
            add(Triple("cameras", "Cameras using these detectors", row.cameras.size.toString()))
            if (field != null) add(Triple("edit", if (field == DetectorSetting.THREADS) "Change CPU threads" else "Change hardware device", "Applies after Frigate restarts"))
            if (field != null && row.saved != null) add(Triple("reset", "Use Frigate default", field.title))
        }
        choose(row.name, hint, options) { selected ->
            when (selected) {
                "cameras" -> if (row.cameras.isEmpty()) note("No cameras are configured") else
                    choose("Cameras using these detectors", "Frigate assigns detection work across the available detectors",
                        row.cameras.mapIndexed { i, id -> Triple("camera$i", name(id), "") }) { details(row) }
                "reset" -> confirm(row, null)
                "edit" -> if (field != null) {
                    val help = when {
                        field == DetectorSetting.THREADS -> "Number of threads on the Frigate server"
                        row.type == "edgetpu" -> "Enter your Coral device, such as usb or pci:0"
                        else -> "Enter an available OpenVINO device, such as CPU or GPU"
                    }
                    enter(field.title, help, row.saved ?: row.effective.orEmpty()) { input ->
                        val value = input.trim()
                        if (runCatching { field.parse(value) }.isFailure) note("Enter a valid " +
                            if (field == DetectorSetting.THREADS) "positive number of threads" else "device name")
                        else confirm(row, value)
                    }
                }
            }
        }
    }

    private fun confirm(row: ServerDetector, value: String?) {
        val field = requireNotNull(row.setting)
        val detail = listOf(
            row.name + " • " + field.title + " • " + (row.saved ?: "Frigate default") + " → " + (value ?: "Frigate default"),
            "All " + row.cameras.size + " configured cameras share the detector pool",
            if (row.implicit) "This saves an explicit CPU detector in Frigate" else "",
            if (field == DetectorSetting.DEVICE) "Choosing unavailable hardware can stop detection after restart" else "",
            "Restart Frigate to apply a changed setting",
        ).filter(String::isNotBlank).joinToString("\n")
        choose("Save detector setting?", detail, listOf(Triple("cancel", "Go back", ""), Triple("apply", "Save setting", ""))) {
            if (it == "cancel") details(row)
            else scope.launch {
                try {
                    if (!active()) return@launch
                    val result = service.save(row, value)
                    if (active()) open(result)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (active()) note("The change is unconfirmed • Reopen the detector to check it") }
            }
        }
    }
}
