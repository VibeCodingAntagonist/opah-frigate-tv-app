package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

internal fun validFaceFolder(value: String): Boolean =
    value.isNotBlank() && value == value.trim() && value != "." && value != ".." &&
        value.toByteArray().size <= 255 && value.none {
            it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() || it in "/\\%<>:\"|?*"
        }

internal fun validFaceFile(value: String): Boolean = validFaceFolder(value) &&
    value.substringAfterLast('.', "").lowercase() in setOf("webp", "jpg", "jpeg", "png")

internal data class FaceSample(val folder: String, val file: String)
internal data class ReviewedFace(val sample: FaceSample, val digest: ByteArray)

internal class FaceLibrary(private val api: FrigateGateway, private val access: ServerAdminAccess) {
    suspend fun confirmPreviewAccess() = access.confirmAccount()

    suspend fun load(): Map<String, List<String>> {
        access.confirmAccount()
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        check((config["face_recognition"] as? JsonObject)?.get("enabled")?.jsonPrimitive?.booleanOrNull == true)
        access.check(false)
        val rows = Json.parseToJsonElement(api.getFaces(access.profile)).jsonObject
        access.check(false)
        return rows.filterKeys(::validFaceFolder).mapValues { (_, values) ->
            values.jsonArray.mapNotNull { (it as? JsonPrimitive)?.takeIf { v -> v.isString }?.content }
                .filter(::validFaceFile).distinct().sortedDescending()
        }.toSortedMap()
    }

    private suspend fun bytes(sample: FaceSample): ByteArray {
        access.check(false)
        return api.getFaceImage(access.profile, sample.folder, sample.file).also { access.check(false) }
    }

    suspend fun review(sample: FaceSample): Pair<ReviewedFace, ByteArray> {
        check(sample.file in load()[sample.folder].orEmpty())
        val bytes = bytes(sample)
        return ReviewedFace(sample, sha256(bytes)) to bytes
    }

    private suspend fun sameImage(sample: FaceSample, reviewed: ReviewedFace): Boolean =
        MessageDigest.isEqual(sha256(bytes(sample)), reviewed.digest)

    suspend fun change(reviewed: ReviewedFace, destination: String?): String {
        val source = reviewed.sample
        require(destination == null || validFaceFolder(destination) && destination !in setOf("train", source.folder))
        val before = load()
        if (source.file !in before[source.folder].orEmpty() || !sameImage(source, reviewed)) {
            return "This example changed • Open the library to review it again"
        }
        access.check(destination == null)
        try {
            api.updateFaceSample(access.profile, source.folder, source.file, destination)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Read back the inventory even when the reply was lost. */ }
        var after = load()
        if (destination == null) {
            // Frigate's worker removes individual files after the HTTP acknowledgement.
            for (delayMillis in listOf(200L, 500L, 1000L)) {
                if (source.file !in after[source.folder].orEmpty()) break
                kotlinx.coroutines.delay(delayMillis)
                after = load()
            }
        }
        if (source.file in after[source.folder].orEmpty()) return "Frigate still lists this example • Review it again before another change"
        if (destination == null) return "Frigate confirmed the example was removed"
        val added = after[destination].orEmpty() - before[destination].orEmpty().toSet()
        if (added.size in 1..12 && added.count { sameImage(FaceSample(destination, it), reviewed) } == 1) {
            return "Frigate confirmed the example under " + destination.replace('_', ' ')
        }
        return "Frigate no longer lists the original • Check the destination in the library"
    }

    suspend fun reprocess(reviewed: ReviewedFace): String {
        val sample = reviewed.sample
        require(sample.folder == "train")
        val before = load()["train"].orEmpty()
        if (sample.file !in before || !sameImage(sample, reviewed)) return "This example changed • Review it again"
        access.check(false)
        val reply = try {
            Json.parseToJsonElement(api.reprocessFaceSample(access.profile, sample.file)).jsonObject
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        val after = load()["train"].orEmpty()
        val success = reply?.get("success")?.jsonPrimitive?.booleanOrNull
        if (success == false) {
            val reason = reply["message"]?.jsonPrimitive?.content.orEmpty()
            return if ("still training" in reason.lowercase()) "Frigate is still training • Check again later"
            else "Frigate could not reprocess this example"
        }
        if (success == true) {
            val name = reply["face_name"]?.jsonPrimitive?.contentOrNull?.takeIf(::validFaceFolder)
            val score = reply["score"]?.jsonPrimitive?.doubleOrNull?.takeIf { it in 0.0..1.0 }
            if (name != null && score != null) {
                val percent = kotlin.math.round(score * 100).toInt()
                return "Frigate’s prediction • " + name.replace('_', ' ') + " • " + percent + "%"
            }
        }
        val added = after - before.toSet()
        return if (sample.file !in after && added.size in 1..12 && added.count { sameImage(FaceSample("train", it), reviewed) } == 1)
            "Frigate updated this example • Open it to review the result"
        else "Reprocessing is unconfirmed • Review the library before trying again"
    }

    private fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
}
