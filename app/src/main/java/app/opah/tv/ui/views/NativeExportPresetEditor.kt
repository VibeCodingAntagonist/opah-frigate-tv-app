package app.opah.tv.ui.views

import app.opah.tv.data.ExportCodec
import app.opah.tv.data.NamedExportPreset

internal fun showExportPresetEditor(
    original: NamedExportPreset?,
    choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    enterName: (String, (String) -> Unit) -> Unit,
    apply: (NamedExportPreset?) -> Unit,
) {
    fun edit(draft: NamedExportPreset, message: String = "") {
        val rows = buildList {
            add(Triple("name", "Name", draft.name))
            add(Triple("speed", "Speed", "${draft.speed}×"))
            add(Triple("codec", "Video format", draft.codec.label))
            add(Triple("size", "Picture size", if (draft.halfSize) "Half size" else "Original size"))
            add(Triple("save", "Save preset", "Keep these settings on this TV"))
            if (original != null) add(Triple("remove", "Remove preset", "Keep recordings made with this preset"))
        }
        choose("Export preset", message.ifBlank { "MP4 • Uses the Frigate server's processor" }, rows) { key ->
            when (key) {
                "name" -> enterName(draft.name) { value ->
                    val updated = runCatching { draft.copy(name = value.trim()) }.getOrNull()
                    if (updated != null) edit(updated) else edit(draft, "Enter a name of 1 to 40 characters")
                }
                "speed" -> choose("Playback speed", "Faster exports are silent", NamedExportPreset.SPEEDS.map {
                    Triple(it.toString(), if (it == 1) "Original speed" else "${it}×", "")
                }) { edit(draft.copy(speed = it.toInt())) }
                "codec" -> choose("Video format", "H.264 works on more players", ExportCodec.entries.map {
                    Triple(it.name, it.label, "")
                }) { edit(draft.copy(codec = ExportCodec.valueOf(it))) }
                "size" -> choose("Picture size", "", listOf(
                    Triple("original", "Original size", ""), Triple("half", "Half size", "Half the width and height"),
                )) { edit(draft.copy(halfSize = it == "half")) }
                "save" -> apply(draft)
                "remove" -> choose("Remove this preset?", draft.name, listOf(
                    Triple("keep", "Keep preset", ""), Triple("remove", "Remove preset", "Saved recordings stay in Clips"),
                )) { if (it == "remove") apply(null) else edit(draft) }
            }
        }
    }
    edit(original ?: NamedExportPreset("My export"))
}
