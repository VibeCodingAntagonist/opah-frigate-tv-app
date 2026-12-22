package app.opah.tv.ui.views

import android.graphics.Bitmap
import app.opah.tv.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeClassifierTraining(
    private val service: ClassifierTraining, private val scope: CoroutineScope, private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val picture: (String, Bitmap, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val enter: (String, String, (String) -> Unit) -> Unit,
    private val drawRegion: (String, ClassifierCrop?, (ClassifierCrop) -> Unit) -> Unit,
    private val follow: (ClassifierProgress, suspend () -> ClassifierProgress) -> Unit,
    private val note: (String) -> Unit,
    private val cameraName: (String) -> String,
) {
    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not confirm this change • Open the model to check Frigate") }
        }
    }

    fun open() = run {
        val models = service.models()
        if (!active()) return@run
        val kinds = models.map { it.kind }.distinct()
        val rows = kinds.map {
            Triple(it.name, it.title, if (it == ClassifierKind.OBJECT) "Label examples of detected objects" else "Label pictures from an area of a camera")
        } + Triple("create", "Create a model", "Choose objects or a camera area to recognize")
        choose("Train a model", "Choose what Frigate should learn to recognize", rows) { key ->
            if (key == "create") { newModel(); return@choose }
            val available = models.filter { it.kind.name == key }
            choose(available.first().kind.title, "Choose a model", available.mapIndexed { i, model ->
                Triple("model$i", model.name, scopeLabel(model))
            }) { model -> menu(available[model.removePrefix("model").toInt()]) }
        }
    }

    private fun newModel() = run {
        val options = service.creation.choices()
        if (!active()) return@run
        val kinds = buildList {
            if (options.labels.isNotEmpty()) add(Triple("object", "Detected objects", "Use pictures of one type of object"))
            if (options.cameras.isNotEmpty()) add(Triple("state", "Camera area", "Recognize changes within a selected area"))
        }
        if (kinds.isEmpty()) { note("No enabled cameras are available for a new model"); return@run }
        choose("Create a model", "What should Frigate recognize?", kinds) { kind ->
            enter("Model name", "Use letters, numbers, hyphens or underscores") { input ->
                val name = input.trim()
                if (!newCameraId(name) || options.occupied.any { it.equals(name, ignoreCase = true) }) {
                    note("Choose an available model name"); return@enter
                }
                if (kind == "object") {
                    choose("Object type", name, options.labels.map { Triple(it, it, "") }) { label ->
                        choose("Use the result as", label, listOf(
                            Triple("sub_label", "Sublabel", "Give the detected object a more specific label"),
                            Triple("attribute", "Attribute", "Add a detail to the detected object"),
                        )) { type -> reviewNew(NewClassifier(name, ClassifierSource.ObjectLabel(label, type == "attribute"))) }
                    }
                } else choose("Choose a camera", name, options.cameras.map { Triple(it, cameraName(it), "") }) { camera ->
                    drawRegion(camera, null) { crop -> reviewNew(NewClassifier(name, ClassifierSource.CameraArea(camera, crop))) }
                }
            }
        }
    }

    private fun reviewNew(draft: NewClassifier) {
        val details = when (val source = draft.source) {
            is ClassifierSource.ObjectLabel -> source.label + " • " + if (source.attribute) "Attribute" else "Sublabel"
            is ClassifierSource.CameraArea -> cameraName(source.camera) + " • Selected area on motion"
        }
        choose("Create this model?", draft.name + "\n" + details,
            listOf(Triple("back", "Go back", ""), Triple("save", "Create model", ""))) {
            if (it == "save") run { val result = service.creation.create(draft); if (active()) note(result) }
        }
    }

    private fun scopeLabel(model: ClassifierDefinition): String = when (model.kind) {
        ClassifierKind.OBJECT -> model.objects.joinToString(", ")
        ClassifierKind.STATE -> model.regions.keys.joinToString(", ", transform = cameraName)
    }

    private fun menu(model: ClassifierDefinition): Unit = run {
        val progress = service.progress(model)
        if (!active()) return@run
        val examples = progress.examples
        val rows = buildList {
            add(Triple("samples", "Review examples", examples.labeledCount.toString() + " labeled • " + examples.candidates.size + " awaiting review"))
            if (progress.canCollect && service.canCollect(model))
                add(Triple("collect", "Collect examples", "Find examples in recorded footage"))
            add(Triple("scope", model.kind.title, scopeLabel(model)))
            if (model.kind == ClassifierKind.STATE && editableRegionCameras(model).isNotEmpty())
                add(Triple("area", "Edit camera area", "Choose what the model sees in a camera picture"))
            add(Triple("status", "Follow training progress", progress.message))
            val available = progress.worker in setOf(null, "complete", "downloaded", "failed")
            if (available && (progress.request == null || progress.completed || progress.failed) &&
                examples.classes.size >= 2 && examples.classes.values.all { it.isNotEmpty() })
                add(Triple("train", "Review training", "Train Frigate using these labeled examples"))
            if (!progress.training && progress.worker != "unavailable" && progress.request != null && !progress.completed && !progress.failed)
                add(Triple("clear", "Review unresolved request", ""))
        }
        choose(model.name, progress.message, rows) {
            when (it) {
                "scope" -> if (model.kind == ClassifierKind.OBJECT) note("Detected objects • " + scopeLabel(model))
                    else note(model.regions.entries.joinToString("\n") { (camera, bounds) ->
                        cameraName(camera) + " • " + bounds.joinToString(", ") { value -> kotlin.math.round(value * 100).toInt().toString() + "%" }
                    })
                "samples" -> groups(examples)
                "collect" -> collect(examples)
                "area" -> chooseRegion(model)
                "status" -> follow(progress) { service.progress(model) }
                "train" -> confirm(progress)
                "clear" -> choose("Clear the TV’s request?", "Frigate may still finish it. Recheck progress before training again",
                    listOf(Triple("back", "Keep request", ""), Triple("clear", "Clear request from TV", ""))) { key ->
                    if (key == "clear") run { service.clear(progress); if (active()) menu(model) }
                }
            }
        }
    }

    private fun editableRegionCameras(model: ClassifierDefinition): List<String> {
        if (!editableConfigCamera(model.name) || model.name.toIntOrNull() != null) return emptyList()
        return model.regions.keys.filter { editableConfigCamera(it) && it.toIntOrNull() == null }.sorted()
    }

    private fun chooseRegion(model: ClassifierDefinition) {
        choose("Edit camera area", model.name, editableRegionCameras(model).map { Triple(it, cameraName(it), "") }) { camera ->
            run {
                val region = service.region(model, camera)
                if (!active()) return@run
                val hint = if (region.pending) "A saved area is waiting for a Frigate restart" else "This area is in use"
                choose(cameraName(camera), hint, listOf(Triple("edit", "Adjust area", ""), Triple("back", "Go back", ""))) {
                    if (it == "edit") drawRegion(camera, region.saved) { crop ->
                        if (active()) choose("Save this camera area?", model.name + " • " + cameraName(camera) +
                            "\nNew examples will use this area after Frigate restarts",
                            listOf(Triple("back", "Go back", ""), Triple("save", "Save area", ""))) { action ->
                            if (action == "save") run {
                                val result = service.saveRegion(region, crop)
                                if (active()) note(result)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun groups(data: ClassifierExamples) {
        val labels = data.classes.keys.toList()
        val rows = buildList {
            if (data.candidates.isNotEmpty()) add(Triple("awaiting", "Awaiting review", data.candidates.size.toString()))
            labels.forEachIndexed { i, name -> add(Triple("class$i", name, data.classes.getValue(name).size.toString())) }
        }
        if (rows.isEmpty()) { note("This model has no examples yet"); return }
        choose(data.model.name, "Choose pictures to review", rows) { key ->
            val label = if (key == "awaiting") null else labels[key.removePrefix("class").toInt()]
            val files = if (label == null) data.candidates else data.classes.getValue(label)
            if (files.isEmpty()) note("This class has no examples yet")
            else choose(label ?: "Awaiting review", "Choose an example",
                files.mapIndexed { i, _ -> Triple("sample$i", "Example " + (i + 1), "") }) {
                inspect(ClassifierPicture(data.model, label, files[it.removePrefix("sample").toInt()]))
            }
        }
    }

    private fun inspect(item: ClassifierPicture) = run {
        val (reviewed, bytes) = service.review(item)
        val bitmap = libraryPreview(bytes)
        if (!active()) return@run
        if (bitmap == null) { note("Could not display this example"); return@run }
        picture(item.category ?: "Awaiting review", bitmap, listOf(Triple("label", "Choose a class", ""), Triple("done", "Done", ""))) {
            if (it == "label") labels(reviewed)
        }
    }

    private fun labels(reviewed: ReviewedClassifierPicture) = run {
        val data = service.examples(reviewed.picture.model)
        if (!active()) return@run
        val names = data.classes.keys.filter { it != reviewed.picture.category && it != "temp" }
        val rows = names.mapIndexed { i, label -> Triple("class$i", label, "") } + Triple("new", "Enter a new class", "")
        fun confirmLabel(label: String) {
            if (!validFaceFolder(label) || label == reviewed.picture.category || label == "temp") { note("Choose a different class name"); return }
            choose("Save this label?", "Frigate will use the picture as an example of " + label,
                listOf(Triple("save", "Save label", ""), Triple("cancel", "Cancel", ""))) {
                if (it == "save") run { val result = service.label(reviewed, label); if (active()) note(result) }
            }
        }
        choose("Choose a class", data.model.name, rows) { key ->
            if (key == "new") enter("New class", "Choose a label for this picture") { confirmLabel(it.trim()) }
            else confirmLabel(names[key.removePrefix("class").toInt()])
        }
    }

    private fun confirm(progress: ClassifierProgress) {
        val data = progress.examples
        val counts = data.classes.entries.joinToString("\n") { (name, samples) -> name + " • " + samples.size }
        choose("Train this model?", data.model.name + "\n" + counts +
            "\nTraining uses the Frigate server and can slow it down while it runs",
            listOf(Triple("back", "Go back", ""), Triple("start", "Start training", ""))) {
            if (it == "start") run {
                val started = service.start(progress)
                if (active()) follow(started) { service.progress(data.model) }
            }
        }
    }

    private fun collect(examples: ClassifierExamples) {
        fun confirm(label: String?) {
            val hint = if (examples.candidates.isEmpty()) "Frigate will look for pictures to review"
                else "Frigate can replace all " + examples.candidates.size + " pictures awaiting review"
            choose("Collect examples?", (label ?: scopeLabel(examples.model)) + "\n" + hint,
                listOf(Triple("back", "Go back", ""), Triple("collect", "Collect examples", ""))) { key ->
                if (key == "collect") run { val result = service.collect(examples, label); if (active()) note(result) }
            }
        }
        val labels = examples.model.objects
        if (examples.model.kind == ClassifierKind.STATE) confirm(null)
        else if (labels.size == 1) confirm(labels.single())
        else choose("Object type", examples.model.name, labels.map { Triple(it, it, "") }, ::confirm)
    }
}
