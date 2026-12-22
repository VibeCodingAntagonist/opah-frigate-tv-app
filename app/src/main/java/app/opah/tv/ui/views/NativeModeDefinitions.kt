package app.opah.tv.ui.views

import app.opah.tv.data.ModeCameraField
import app.opah.tv.data.ModeDefinitions
import app.opah.tv.data.ModeEditResult
import app.opah.tv.data.ModeReading
import app.opah.tv.data.editableModeId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeModeDefinitions(
    private val service: ModeDefinitions, private val scope: CoroutineScope, private val active: () -> Boolean,
    private val choose: (String,String,List<Triple<String,String,String>>,(String) -> Unit) -> Unit,
    private val enter: (String,String,String,(String) -> Unit) -> Unit,
    private val protectRemoval: (ModeReading) -> Unit, private val cameraName: (String) -> String,
    private val refreshModes: () -> Unit, private val note: (String) -> Unit,
) {
    private fun work(action: suspend () -> Unit) {
        scope.launch {
            try { if (active()) action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not verify the Mode settings • Check again before editing") }
        }
    }

    fun open(message: String = ""): Unit = work {
        val data = service.list()
        if (!active()) return@work
        val modes = data.names.entries.sortedBy { it.value.lowercase() }
        val summary = message.ifBlank { "Modes save camera settings\nUse Choose a Mode to switch the whole server" }
        choose("Manage Modes",summary,listOf(Triple("done","Done",""),Triple("add","Add Mode",""),Triple("refresh","Check again","")) +
            modes.mapIndexed { i,entry -> Triple(i.toString(),entry.value,if (entry.key == data.active) "Active" else "") }) { key ->
            when (key) {
                "refresh" -> open()
                "add" -> enter("Mode name","Choose the name you want to see on the TV","") { input ->
                    val label = input.trim()
                    if (!validLabel(label)) open("Enter a name of 1 to 100 characters")
                    else {
                        val suggested = label.lowercase().map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").trim('_').take(100)
                        enter("Mode ID","Frigate uses this ID in settings and automations",suggested) { value -> create(value.trim(),label) }
                    }
                }
                else -> key.toIntOrNull()?.let { i -> work { val row = service.read(modes[i].key); if (active()) show(row) } }
            }
        }
    }

    private fun validLabel(value: String) = value.isNotBlank() && value.length <= 100 && value.none(Char::isISOControl)
    private fun create(id: String, label: String) = work {
        if (!editableModeId(id)) { open("Use a Mode ID with letters, numbers, underscores or hyphens"); return@work }
        val row = service.read(id)
        if (!active()) return@work
        if (row.exists) { open("This Mode ID is already used"); return@work }
        choose("Save a new Mode?",label + "\nID • " + id + "\nActivate it later with Choose a Mode",
            listOf(Triple("back","Go back",""),Triple("apply","Save Mode",""))) {
            if (it == "apply") save { service.name(row,label) } else open()
        }
    }

    private fun show(row: ModeReading, message: String = "") {
        if (!active()) return
        val inUse = row.id == row.active
        val detail = listOf(message,"ID • " + row.id,if (inUse) "Active on the server" else "Inactive",
            if (!row.consistent) "Saved and current settings differ" else "",
            if (row.overrides.isEmpty()) "All cameras use their usual settings" else "Cameras with Mode settings • " + row.overrides.size)
            .filter(String::isNotBlank).joinToString("\n")
        choose(row.display,detail,buildList {
            add(Triple("back","Back to Modes",""))
            add(Triple("cameras","Camera settings",""))
            if (row.consistent && editableModeId(row.id)) {
                add(Triple("rename","Rename Mode",""))
                if (!inUse && row.availableCameras.containsAll(row.overrides.keys)) add(Triple("remove","Remove Mode",""))
            }
        }) { key -> when (key) {
            "back" -> open()
            "cameras" -> selectCamera(row)
            "remove" -> protectRemoval(row)
            "rename" -> enter("Mode name","Frigate shows this name in Choose a Mode",row.display) { raw ->
                val name = raw.trim()
                if (!validLabel(name)) show(row,"Enter a name of 1 to 100 characters")
                else choose("Rename Mode?",row.display + " → " + name,
                    listOf(Triple("back","Go back",""),Triple("apply","Save name",""))) {
                    if (it == "apply") save { service.name(row,name) } else show(row)
                }
            }
        } }
    }

    private fun selectCamera(row: ModeReading) {
        val ids = row.availableCameras.sortedBy { cameraName(it).lowercase() }
        choose("Mode camera settings",row.display,listOf(Triple("back","Back","")) + ids.map { id ->
            Triple("camera:"+id,cameraName(id),if (id in row.overrides) "Has Mode settings" else "Uses camera defaults")
        }) { key -> if (key == "back") show(row) else camera(row,key.removePrefix("camera:")) }
    }

    private fun label(value: Boolean?) = when (value) { true -> "On"; false -> "Off"; null -> "Use camera default" }
    private fun camera(row: ModeReading, id: String) {
        if (id !in row.availableCameras || !active()) return
        val settings = row.overrides[id]
        val editable = row.active != row.id && row.consistent && editableModeId(row.id)
        val text = listOf(row.display, if (row.active == row.id) "Choose another Mode before editing camera settings" else "",
            if (!row.consistent) "Saved and current settings differ" else "",
            settings?.sections?.sorted()?.takeIf { it.isNotEmpty() }?.joinToString(", ")?.let { "Configured sections • " + it }.orEmpty())
            .filter(String::isNotBlank).joinToString("\n")
        val controls = ModeCameraField.entries.map { field ->
            Triple(field.name,field.label,label(settings?.fields?.get(field)?.saved))
        }
        val body = if (editable) text else (listOf(text) + controls.map { it.second + " • " + it.third }).joinToString("\n")
        choose(cameraName(id),body,listOf(Triple("back","Back to cameras","")) + if (editable) controls else emptyList()) { key ->
            val field = ModeCameraField.entries.singleOrNull { it.name == key }
            if (field == null) selectCamera(row)
            else choose(field.label,cameraName(id) + " • " + row.display,
                listOf(Triple("default","Use camera default",""),Triple("on","On",""),Triple("off","Off",""))) { selection ->
                val value = when (selection) { "on" -> true; "off" -> false; else -> null }
                val old = row.overrides[id]?.fields?.get(field)?.saved
                choose("Save camera setting?",listOf(row.display,cameraName(id),field.label,
                    label(old) + " → " + label(value),"Applies when this Mode is chosen").joinToString("\n"),
                    listOf(Triple("back","Go back",""),Triple("apply","Save setting",""))) {
                    if (it == "apply") save { service.setCameraField(row,id,field,value) } else camera(row,id)
                }
            }
        }
    }

    fun removal(reviewed: ModeReading) = work {
        val row = service.read(reviewed.id)
        if (!active()) return@work
        if (row != reviewed || !row.consistent || row.active == row.id) { open("The Mode changed • Review it again"); return@work }
        confirmRemoval(row)
    }

    private fun confirmRemoval(row: ModeReading) {
        val cameras = row.overrides.keys.sortedBy { cameraName(it).lowercase() }
        choose("Remove this Mode?",row.display + "\nCamera settings removed with this Mode • " + cameras.size,buildList {
            add(Triple("back","Go back",""))
            if (cameras.isNotEmpty()) add(Triple("changes","View affected cameras",""))
            add(Triple("apply","Remove Mode",""))
        }) { key -> when (key) {
            "back" -> show(row)
            "apply" -> save { service.remove(row) }
            "changes" -> choose("Affected cameras",row.display,listOf(Triple("back","Back","")) +
                cameras.map { Triple(it,cameraName(it),row.overrides.getValue(it).sections.sorted().joinToString(", ")) }) { confirmRemoval(row) }
        } }
    }

    private fun save(change: suspend () -> ModeEditResult) = work {
        val result = change()
        if (!active()) return@work
        refreshModes()
        if (result.reading.exists) show(result.reading,result.message) else open(result.message)
    }
}
