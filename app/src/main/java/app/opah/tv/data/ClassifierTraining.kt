package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal enum class ClassifierKind(val title: String) { OBJECT("Object examples"), STATE("Camera regions") }

internal data class ClassifierDefinition(val name: String, val kind: ClassifierKind, val objects: List<String>,
    val regions: Map<String, List<Double>>, val fingerprint: String)

internal data class ClassifierExamples(val model: ClassifierDefinition, val candidates: List<String>,
    val classes: Map<String, List<String>>, val trainedAt: String?, val trainedCount: Int) {
    val labeledCount get() = classes.values.sumOf { it.size }
}

internal data class ClassifierPicture(val model: ClassifierDefinition, val category: String?, val file: String)
internal data class ReviewedClassifierPicture(val picture: ClassifierPicture, val pixels: String)

@Serializable
internal data class ClassifierRequest(val id: String, val previousDate: String?, val previousWorker: String?,
    val imageCount: Int, val sawTraining: Boolean = false)

internal data class ClassifierProgress(val examples: ClassifierExamples, val worker: String?, val request: ClassifierRequest?) {
    val training get() = worker == "training"
    val completed get() = request != null && !training && examples.trainedAt != null &&
        examples.trainedAt != request.previousDate && examples.trainedCount == request.imageCount
    val failed get() = request != null && worker == "failed" && (request.sawTraining || request.previousWorker != "failed")
    val canCollect get() = !training && worker != "unavailable" && (request == null || completed || failed)
    val message get() = when {
        training -> "Frigate is training this model"
        completed -> "Frigate saved a trained model using " + examples.trainedCount + " examples"
        failed -> "Frigate reported that training failed"
        request != null -> "Training result unconfirmed • Check progress before starting another run"
        worker == "unavailable" -> "Worker status unavailable"
        worker == "failed" -> "The worker’s last training run failed"
        examples.trainedCount > 0 && examples.trainedAt != null -> "Last trained with " + examples.trainedCount + " examples"
        else -> "No completed training reported"
    }
}

internal class ClassifierTraining(
    private val api: FrigateGateway,
    private val access: ServerAdminAccess,
    private val cameras: Set<String>,
    private val receipt: suspend (String) -> ClassifierRequest?,
    private val changeReceipt: suspend (String, ClassifierRequest?, ClassifierRequest?) -> Unit,
    private val pixelDigest: suspend (ByteArray) -> String,
) {
    val creation = ClassifierCreation(api, access, cameras)

    suspend fun models(): List<ClassifierDefinition> {
        access.confirmAccount()
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        access.check(false)
        val configured = config.getValue("classification").jsonObject.getValue("custom").jsonObject
        return configured.mapNotNull { (name, entry) ->
            if (!validFaceFolder(name)) return@mapNotNull null
            val def = entry.jsonObject
            val state = def["state_config"] as? JsonObject
            val objects = def["object_config"] as? JsonObject
            if ((state == null) == (objects == null)) return@mapNotNull null
            val regions = state?.get("cameras")?.jsonObject.orEmpty().mapValues { (_, row) ->
                row.jsonObject.getValue("crop").jsonArray.map { it.jsonPrimitive.double }
            }
            if (!cameras.containsAll(regions.keys) || regions.values.any { it.size != 4 || it.any { coordinate -> coordinate !in 0.0..1.0 } }) return@mapNotNull null
            ClassifierDefinition(name, if (state != null) ClassifierKind.STATE else ClassifierKind.OBJECT,
                (objects?.get("objects") as? JsonArray).orEmpty().map { it.jsonPrimitive.content }, regions, configurationDigest(def.toString()))
        }.sortedBy { it.name }
    }

    suspend fun confirmAccess() = access.confirmAccount()

    suspend fun region(model: ClassifierDefinition, camera: String): ClassifierRegion {
        check(camera in cameras && model in models())
        val raw = api.getSavedConfiguration(access.profile)
        val reading = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { classifierRegion(raw, model, camera) }
        access.check(false)
        return reading
    }

    suspend fun saveRegion(reviewed: ClassifierRegion, crop: ClassifierCrop): String {
        val current = region(reviewed.model, reviewed.camera)
        if (current != reviewed) return "This model changed • Review the camera area again"
        if (crop == current.saved) return "Frigate already has this area"
        access.check(false)
        try { api.setConfigurationFields(access.profile, classifierRegionUpdate(reviewed, crop)) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read back the selected area after an interrupted save. */ }
        val model = models().singleOrNull { it.name == reviewed.model.name && it.kind == ClassifierKind.STATE }
            ?: return "The model changed • Check the camera area in Frigate"
        val after = region(model, reviewed.camera)
        return when {
            after.saved != crop -> "Could not confirm the saved area • Review the camera before trying again"
            after.pending -> "Area saved • Restart Frigate to use it for new examples"
            else -> "Frigate is using the new camera area"
        }
    }


    suspend fun examples(model: ClassifierDefinition): ClassifierExamples {
        check(model in models())
        val dataset = Json.parseToJsonElement(api.getClassifierDataset(access.profile, model.name, false)).jsonObject
        access.check(false)
        val candidates = Json.parseToJsonElement(api.getClassifierDataset(access.profile, model.name, true)).jsonArray
        access.check(false)
        fun files(array: JsonArray) = array.map { it.jsonPrimitive.content }.filter(::validFaceFile).distinct().sortedDescending()
        val classes = dataset.getValue("categories").jsonObject.filterKeys(::validFaceFolder).mapValues { files(it.value.jsonArray) }
            .filterNot { (label, images) -> label == "temp" && images.isEmpty() }.toSortedMap()
        val metadata = dataset["training_metadata"] as? JsonObject
        return ClassifierExamples(model, files(candidates), classes,
            metadata?.get("last_training_date")?.jsonPrimitive?.contentOrNull,
            metadata?.get("last_training_image_count")?.jsonPrimitive?.intOrNull ?: 0)
    }

    private fun ClassifierExamples.files(category: String?) = if (category == null) candidates else classes[category].orEmpty()

    fun canCollect(model: ClassifierDefinition) = newCameraId(model.name) && cameras.none { it.equals(model.name, ignoreCase = true) } &&
        (model.objects.isNotEmpty() || model.regions.isNotEmpty())

    suspend fun collect(reviewed: ClassifierExamples, objectLabel: String?): String {
        val model = reviewed.model
        // Generation replaces the server's unlabelled collection. Confirm the same examples are still being reviewed.
        val progress = progress(model)
        if (!progress.canCollect)
            return "Check training progress before collecting examples"
        val fresh = progress.examples
        if (fresh != reviewed) return "The examples changed • Review the collection again"
        require(canCollect(model))
        if ("temp" in fresh.classes) return "Move the examples labeled temp to another class before collecting pictures"
        val fields = buildJsonObject {
            put("model_name", model.name)
            when (model.kind) {
                ClassifierKind.OBJECT -> {
                    require(objectLabel != null && objectLabel in model.objects)
                    put("label", objectLabel)
                }
                ClassifierKind.STATE -> {
                    require(model.regions.isNotEmpty() && cameras.containsAll(model.regions.keys))
                    put("cameras", buildJsonObject {
                        model.regions.forEach { (camera, bounds) ->
                            put(camera, JsonArray(ClassifierCrop.from(bounds).coordinates.map(::JsonPrimitive)))
                        }
                    })
                }
            }
        }
        access.check(reviewed.candidates.isNotEmpty())
        var acknowledged = false
        try {
            api.collectClassifierExamples(access.profile, model.kind.name.lowercase(), fields)
            acknowledged = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Inspect the current collection without sending a second generation request. */ }
        val after = examples(model)
        val count = after.candidates.size
        return when {
            after.classes != reviewed.classes -> "Labeled examples changed • Review the model in Frigate"
            !acknowledged && after.candidates == reviewed.candidates -> "Collection unconfirmed • Review the current examples before trying again"
            !acknowledged -> "Response interrupted • " + count + " awaiting review"
            count == 0 -> "Frigate has no examples awaiting review"
            count == 1 -> "Frigate has one example awaiting review"
            else -> "Frigate has " + count + " examples awaiting review"
        }
    }

    private suspend fun bytes(item: ClassifierPicture): ByteArray {
        access.check(false)
        return api.getClassifierPicture(access.profile, item.model.name, item.category, item.file).also { access.check(false) }
    }

    suspend fun review(item: ClassifierPicture): Pair<ReviewedClassifierPicture, ByteArray> {
        check(item.file in examples(item.model).files(item.category))
        val data = bytes(item)
        return ReviewedClassifierPicture(item, pixelDigest(data)) to data
    }

    suspend fun label(reviewed: ReviewedClassifierPicture, name: String): String {
        val item = reviewed.picture
        require(validFaceFolder(name) && name != item.category && name != "temp")
        val before = examples(item.model)
        if (item.file !in before.files(item.category) || pixelDigest(bytes(item)) != reviewed.pixels)
            return "This example changed • Review it again"
        access.check(false)
        try { api.labelClassifierPicture(access.profile, item.model.name, item.category, item.file, name) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read the actual image after Frigate has converted it to PNG. */ }
        val after = examples(item.model)
        if (item.file in after.files(item.category)) return "Frigate still lists the original • Review it again"
        val added = after.files(name) - before.files(name).toSet()
        val matches = added.size in 1..12 && added.count {
            pixelDigest(bytes(ClassifierPicture(item.model, name, it))) == reviewed.pixels
        } == 1
        return if (matches) "Frigate saved the example under " + name else "Could not confirm the new label • Check the examples in Frigate"
    }

    suspend fun progress(model: ClassifierDefinition): ClassifierProgress {
        val data = examples(model)
        val worker = try { api.getClassifierWorkerState(access.profile, model.name) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { "unavailable" }
        access.check(false)
        val old = receipt(model.name)
        val current = if (worker == "training" && old?.sawTraining == false) {
            old.copy(sawTraining = true).also { changeReceipt(model.name, old, it) }
        } else old
        access.check(false)
        return ClassifierProgress(data, worker, current)
    }

    suspend fun start(reviewed: ClassifierProgress): ClassifierProgress {
        val current = progress(reviewed.examples.model)
        check(current.examples == reviewed.examples && current.request == reviewed.request)
        check(current.worker in setOf(null, "complete", "downloaded", "failed") && !current.training)
        check(current.request == null || current.completed || current.failed)
        check(current.examples.classes.size >= 2 && current.examples.classes.values.all { it.isNotEmpty() })
        val model = current.examples.model
        val next = ClassifierRequest(UUID.randomUUID().toString(), current.examples.trainedAt, current.worker, current.examples.labeledCount)
        access.check(false)
        changeReceipt(model.name, current.request, next)
        access.check(false)
        try { api.startClassifierTraining(access.profile, model.name) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* An interrupted response still belongs to this persisted request. */ }
        return progress(model)
    }

    suspend fun clear(reviewed: ClassifierProgress) {
        val fresh = progress(reviewed.examples.model)
        check(fresh.worker != "unavailable" && !fresh.training && fresh.request != null && fresh.request == reviewed.request)
        access.check(false)
        changeReceipt(fresh.examples.model.name, fresh.request, null)
    }
}
