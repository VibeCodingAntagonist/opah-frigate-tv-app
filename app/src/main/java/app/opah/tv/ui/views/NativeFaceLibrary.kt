package app.opah.tv.ui.views

import android.graphics.Bitmap
import app.opah.tv.data.libraryPreview
import app.opah.tv.data.FaceLibrary
import app.opah.tv.data.FaceSample
import app.opah.tv.data.ReviewedFace
import app.opah.tv.data.validFaceFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeFaceLibrary(
    private val library: FaceLibrary,
    private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val picture: (String, String, Bitmap, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val enter: ((String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    private val protect: (ReviewedFace) -> Unit,
) {
    private fun runAction(block: suspend () -> Unit) {
        scope.launch {
            if (!active()) return@launch
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not confirm the result • Reopen the library to check Frigate") }
        }
    }

    fun open() = runAction {
        val groups = library.load().filterValues { it.isNotEmpty() }
        if (!active()) return@runAction
        if (groups.isEmpty()) {
            note("The face library has no examples yet")
            return@runAction
        }
        val names = groups.keys.sortedWith(compareBy({ it != "train" }, { it }))
        choose("Face library", "Choose examples to review", names.mapIndexed { index, name ->
            val count = groups.getValue(name).size
            Triple("folder$index", folderLabel(name), if (count == 1) "1 example" else "$count examples")
        }) { key ->
            val name = names[key.removePrefix("folder").toInt()]
            val files = groups.getValue(name)
            choose(folderLabel(name), "Choose an example to see its picture", files.mapIndexed { i, file ->
                Triple("sample$i", "Example " + (i + 1), sampleDate(file))
            }) { id -> inspect(FaceSample(name, files[id.removePrefix("sample").toInt()])) }
        }
    }

    private fun inspect(sample: FaceSample) = runAction {
        val (reviewed, bytes) = library.review(sample)
        val bitmap = libraryPreview(bytes)
        if (!active()) return@runAction
        if (bitmap == null) {
            note("Could not display this example")
            return@runAction
        }
        val rows = buildList {
            add(Triple("name", if (sample.folder == "train") "Give this example a name" else "Change the name", ""))
            if (sample.folder == "train") add(Triple("process", "Check Frigate’s prediction", "Run recognition again on this example"))
            add(Triple("remove", "Remove this example", ""))
        }
        picture(folderLabel(sample.folder), sampleDate(sample.file), bitmap, rows) { key ->
            when (key) {
                "name" -> destinations(reviewed)
                "remove" -> protect(reviewed)
                "process" -> runAction { val result = library.reprocess(reviewed); if (active()) note(result) }
            }
        }
    }

    private fun destinations(reviewed: ReviewedFace) = runAction {
        val names = library.load().keys.filter { it != "train" && it != reviewed.sample.folder }
        if (!active()) return@runAction
        val rows = listOf(Triple("new", "Enter a name", "")) + names.mapIndexed { i, name -> Triple("person$i", name, "") }
        choose("Name this example", "Choose the person shown in the picture", rows) { key ->
            if (key == "new") enter { input ->
                val name = input.trim()
                if (validFaceFolder(name) && name != "train" && name != reviewed.sample.folder) confirmName(reviewed, name)
                else note("Choose a different name using letters, spaces or numbers")
            } else confirmName(reviewed, names[key.removePrefix("person").toInt()])
        }
    }

    private fun confirmName(reviewed: ReviewedFace, name: String) {
        choose("Save this example?", "Frigate will use it as an example of " + name,
            listOf(Triple("save", "Save example", ""), Triple("cancel", "Cancel", ""))) {
            if (it == "save") runAction { val result = library.change(reviewed, name); if (active()) note(result) }
        }
    }

    fun confirmRemoval(reviewed: ReviewedFace) {
        choose("Remove this example?", "Frigate will remove the selected picture from " + folderLabel(reviewed.sample.folder),
            listOf(Triple("cancel", "Keep example", ""), Triple("remove", "Remove example", ""))) {
            if (it == "remove") runAction { val result = library.change(reviewed, null); if (active()) note(result) }
        }
    }

    private fun folderLabel(name: String) = if (name == "train") "Awaiting review" else name

    private fun sampleDate(file: String): String {
        val seconds = file.substringBefore('-').toDoubleOrNull()
            ?: file.substringBeforeLast('.').substringAfterLast('-').toDoubleOrNull()
        if (seconds == null || seconds !in 946684800.0..7258118400.0) return ""
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date((seconds * 1000).toLong()))
    }

}
