package app.opah.tv.data

import app.opah.tv.data.model.SearchEvent
import app.opah.tv.data.network.OpahException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

enum class EventProcessingKind(val title: String, val source: String?) {
    TRANSCRIBE("Transcribe speech", null),
    SNAPSHOT("Generate from snapshot", "snapshot"),
    THUMBNAILS("Generate from thumbnails", "thumbnails"),
}

@Serializable
internal data class EventProcessingReceipt(
    val request: String,
    val kind: EventProcessingKind,
    val baseline: String,
    val state: EventRequestState,
)

@Serializable
internal enum class EventRequestState { UNCERTAIN, ACCEPTED, BUSY, REJECTED, SERVER_ERROR }

internal data class EventProcessingReview(
    val event: SearchEvent, val choices: List<EventProcessingKind>, val provider: String?,
    val receipt: EventProcessingReceipt?,
) {
    val descriptionChanged get() = receipt != null && receipt.baseline != descriptionDigest(event.description)
    val status: String? get() = when {
        receipt == null -> null
        descriptionChanged -> "Frigate now shows a different description"
        receipt.state == EventRequestState.ACCEPTED -> "Frigate received the request • The description is still unchanged"
        receipt.state == EventRequestState.BUSY -> "Frigate’s transcription worker is busy"
        receipt.state == EventRequestState.SERVER_ERROR -> "Frigate returned a server error • The description is still unchanged"
        receipt.state == EventRequestState.REJECTED -> "Frigate declined the request"
        else -> "Delivery is uncertain • The description is still unchanged"
    }
}

private fun descriptionDigest(text: String?) = MessageDigest.getInstance("SHA-256")
    .digest(text.orEmpty().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal class EventProcessing(
    private val readEvent: suspend () -> SearchEvent,
    private val configuration: suspend () -> JsonObject,
    private val receipt: suspend () -> EventProcessingReceipt?,
    private val change: suspend (EventProcessingReceipt?, EventProcessingReceipt?) -> Unit,
    private val write: suspend (EventProcessingKind) -> String,
    private val checkAccess: () -> Unit,
) {
    suspend fun review(): EventProcessingReview {
        checkAccess()
        val event = readEvent()
        val config = configuration()
        val camera = (config["cameras"] as? JsonObject)?.get(event.camera) as? JsonObject
        val objects = camera?.get("objects") as? JsonObject
        fun JsonObject?.enabled() = (this?.get("enabled") as? JsonPrimitive)?.booleanOrNull == true
        val provider = configuredProvider(config, "descriptions")
        val finished = event.endTime?.let { it.isFinite() && it >= event.startTime } == true
        val choices = buildList {
            if (!finished || camera == null || (camera["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return@buildList
            if (event.label == "speech" && event.hasClip && (camera["audio_transcription"] as? JsonObject).enabled()) {
                add(EventProcessingKind.TRANSCRIBE)
            }
            val knownObject = event.objectType == "object" || (event.objectType == null &&
                (objects?.get("track") as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == event.label })
            val genai = objects?.get("genai") as? JsonObject
            if (knownObject && genai.enabled() && provider != null) {
                fun filters(name: String) = when (val value = genai?.get(name)) {
                    null -> emptyList()
                    is JsonArray -> value.map { it.jsonPrimitive.content }
                    else -> listOf(value.jsonPrimitive.content)
                }
                val labels = filters("objects")
                val zones = filters("required_zones")
                if ((labels.isEmpty() || event.label in labels) && (zones.isEmpty() || event.zones.any(zones::contains))) {
                    if (event.hasSnapshot) add(EventProcessingKind.SNAPSHOT)
                    add(EventProcessingKind.THUMBNAILS)
                }
            }
        }
        return EventProcessingReview(event, choices, provider, receipt()).also { checkAccess() }
    }

    suspend fun start(reviewed: EventProcessingReview, kind: EventProcessingKind): EventProcessingReview {
        val latest = review()
        if (latest != reviewed || latest.receipt != null || kind !in latest.choices) return latest
        val claim = EventProcessingReceipt(UUID.randomUUID().toString(), kind,
            descriptionDigest(latest.event.description), EventRequestState.UNCERTAIN)
        change(null, claim)
        checkAccess()
        val result = try {
            val response = Json.parseToJsonElement(write(kind)) as? JsonObject
            if ((response?.get("success") as? JsonPrimitive)?.booleanOrNull == true) EventRequestState.ACCEPTED
            else EventRequestState.UNCERTAIN
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            when ((error as? OpahException)?.failure?.httpStatus ?: 0) {
                409 -> if (kind == EventProcessingKind.TRANSCRIBE) EventRequestState.BUSY else EventRequestState.REJECTED
                400, 401, 403, 404, 422 -> EventRequestState.REJECTED
                in 500..599 -> EventRequestState.SERVER_ERROR
                else -> EventRequestState.UNCERTAIN
            }
        }
        if (result != claim.state) change(claim, claim.copy(state = result))
        return review()
    }

    suspend fun clear(reviewed: EventProcessingReview): EventProcessingReview {
        val latest = review()
        if (latest == reviewed && latest.receipt != null) change(latest.receipt, null)
        return review()
    }
}
