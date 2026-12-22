package app.opah.tv.ui.views

import app.opah.tv.data.CameraInputReading
import app.opah.tv.data.CameraInputRole
import app.opah.tv.data.CameraInputs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraInputs(
    private val service: CameraInputs,
    private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val name: (String) -> String,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
) {
    fun open(camera: String) = scope.launch {
        if (!active()) return@launch
        try {
            val reviewed = service.read(camera)
            if (active()) {
                edit(reviewed, reviewed.assigned)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { if (active()) note("Could not read these camera inputs • Review their setup in Frigate") }
    }

    private fun source(roles: List<Set<CameraInputRole>>, role: CameraInputRole): String {
        val index = roles.indexOfFirst { role in it }
        return if (index >= 0) "Input " + (index + 1) else "Unassigned"
    }

    private fun edit(reviewed: CameraInputReading, draft: List<Set<CameraInputRole>>) {
        val keeping = reviewed.saved.size == 1
        val rows = CameraInputRole.entries.map { role ->
            Triple(role.key, role.label, source(draft, role) + " • In use " + source(reviewed.running, role))
        } + listOf(Triple("review", "Review changes", ""), Triple("cancel", "Discard and close", ""))
        choose(name(reviewed.camera), if (keeping) "Frigate uses the single input for detection and recording"
            else "Choose which input Frigate uses for each job", rows) { key ->
            val role = CameraInputRole.entries.find { it.key == key }
            when {
                role != null -> assign(reviewed, draft, role)
                key == "review" -> confirm(reviewed, draft)
            }
        }
    }

    private fun assign(reviewed: CameraInputReading, draft: List<Set<CameraInputRole>>, role: CameraInputRole) {
        val optional = when (role) {
            CameraInputRole.DETECT -> false
            CameraInputRole.RECORD -> !reviewed.recording && draft.size > 1
            CameraInputRole.AUDIO -> !reviewed.audio
        }
        val rows = draft.mapIndexed { index, roles ->
            Triple(index.toString(), "Input " + (index + 1), roles.joinToString(" • ") { it.label }.ifEmpty { "Unused" })
        } + if (optional) listOf(Triple("none", "Unassigned", "")) else emptyList()
        choose(role.label, "Choose the source for " + name(reviewed.camera), rows) { key ->
            val index = key.toIntOrNull()
            val next = draft.mapIndexed { i, roles -> if (i == index) roles + role else roles - role }
            edit(reviewed, next)
        }
    }

    private fun confirm(reviewed: CameraInputReading, draft: List<Set<CameraInputRole>>) {
        if (!reviewed.allows(draft)) { note("Choose an input for each enabled job"); return }
        val changes = CameraInputRole.entries.filter { source(reviewed.assigned, it) != source(draft, it) }
        if (changes.isEmpty()) { note("No input roles have changed"); return }
        val detail = listOf(name(reviewed.camera)) + changes.map { role ->
            role.label + " • " + source(reviewed.assigned, role) + " → " + source(draft, role)
        } + "Restart Frigate to switch sources"
        choose("Save input roles?", detail.joinToString("\n"),
            listOf(Triple("back", "Go back", ""), Triple("save", "Save input roles", ""))) {
            if (it == "back") edit(reviewed, draft)
            else scope.launch {
                try {
                    if (!active()) return@launch
                    val result = service.save(reviewed, draft)
                    if (active()) note(result)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { if (active()) note("Could not confirm the change • Reopen the camera to review its inputs") }
            }
        }
    }
}
