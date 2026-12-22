package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun chatProvider(config: JsonObject?): String? = configuredProvider(config, "chat")

internal fun configuredProvider(config: JsonObject?, role: String): String? {
    val providers = config?.get("genai") as? JsonObject ?: return null
    val selected = providers.values.filterIsInstance<JsonObject>().filter { provider ->
        val roles = provider["roles"]
        roles == null || (roles as? JsonArray)?.any { (it as? JsonPrimitive)?.contentOrNull == role } == true
    }.singleOrNull() ?: return null
    val service = when ((selected["provider"] as? JsonPrimitive)?.contentOrNull) {
        "openai" -> "OpenAI-compatible"
        "azure_openai", "azure-openai" -> "Azure OpenAI"
        "ollama" -> "Ollama"
        "gemini" -> "Gemini"
        "llama_cpp" -> "llama.cpp"
        else -> return null
    }
    val url = (selected["base_url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    if (url.isEmpty()) return service
    val host = url.toHttpUrlOrNull()?.host ?: return null
    return "$service at $host"
}

internal data class WatchCamera(val id: String, val labels: List<String>, val zones: List<String>)
internal data class WatchOptions(val provider: String, val cameras: List<WatchCamera>)

data class CameraWatchDraft(val camera: String, val condition: String, val minutes: Int,
    val labels: List<String> = emptyList(), val zones: List<String> = emptyList())

internal data class CameraWatchJob(val id: String, val camera: String, val condition: String, val owner: String,
    val minutes: Int, val status: String, val labels: List<String>, val zones: List<String>, val message: String) {
    val running get() = status == "running" || status == "queued" || status == "pending"
}
internal data class WatchResult(val job: CameraWatchJob?, val note: String)

internal class VisualWatch(
    private val api: FrigateGateway,
    private val access: ServerAdminAccess,
    private val allowedCameras: Set<String>,
) {
    suspend fun options(): WatchOptions {
        access.check(false)
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        access.check(false)
        val provider = checkNotNull(chatProvider(config))
        val cameras = config.getValue("cameras").jsonObject.mapNotNull { (id, value) ->
            if (id !in allowedCameras || id.startsWith(REPLAY_CAMERA_PREFIX)) return@mapNotNull null
            val camera = value.jsonObject
            if ((camera["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return@mapNotNull null
            val objects = camera["objects"] as? JsonObject
            val zones = (camera["zones"] as? JsonObject)?.keys.orEmpty()
            WatchCamera(id, strings(objects?.get("track")), zones.sorted())
        }
        return WatchOptions(provider, cameras)
    }

    suspend fun current(): CameraWatchJob? {
        access.check(false)
        val body = Json.parseToJsonElement(api.getVisualWatch(access.profile)).jsonObject
        access.check(false)
        if (!body.getValue("active").jsonPrimitive.boolean) return null
        val camera = body.getValue("camera").jsonPrimitive.content
        check(camera in allowedCameras)
        fun text(key: String) = (body[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val status = text("status")
        check(status in setOf("pending", "queued", "running", "success", "failed", "cancelled", "canceled"))
        val message = when (status) {
            "success" -> text("notification_message")
            "failed" -> text("error_message")
            else -> ""
        }
        return CameraWatchJob(text("id").also { check(it.isNotBlank()) }, camera, text("condition").take(500),
            text("username"), body.getValue("max_duration_minutes").jsonPrimitive.int, status,
            strings(body["labels"]), strings(body["zones"]), message.take(500))
    }

    suspend fun start(draft: CameraWatchDraft, reviewedProvider: String): WatchResult {
        require(draft.condition.isNotBlank() && draft.condition.length <= 240 && draft.condition.none(Char::isISOControl))
        require(draft.minutes in listOf(1, 5, 15, 60))
        access.confirmAccount()
        val choices = options()
        check(choices.provider == reviewedProvider)
        val camera = choices.cameras.single { it.id == draft.camera }
        require(camera.labels.containsAll(draft.labels) && camera.zones.containsAll(draft.zones))
        val old = current()
        if (old?.running == true) return WatchResult(old, "Frigate already has a watch running")
        access.check(false)
        val id = try {
            val response = Json.parseToJsonElement(api.startVisualWatch(access.profile, draft)).jsonObject
            check(response.getValue("success").jsonPrimitive.boolean)
            response.getValue("job_id").jsonPrimitive.content
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        val now = current()
        val matches = now != null && now.id != old?.id && now.camera == draft.camera &&
            now.owner == access.username && now.condition == draft.condition && now.minutes == draft.minutes &&
            now.labels.toSet() == draft.labels.toSet() && now.zones.toSet() == draft.zones.toSet()
        val note = when {
            matches && id == now?.id -> "Frigate confirmed this watch"
            matches && id == null -> "Frigate shows a matching watch"
            now?.running == true -> "A different watch is running"
            else -> "Could not confirm this watch • Check the server status before trying again"
        }
        return WatchResult(now, note)
    }

    suspend fun cancel(reviewed: CameraWatchJob): WatchResult {
        require(reviewed.running)
        access.confirmAccount()
        val latest = current()
        if (latest?.id != reviewed.id || latest.camera != reviewed.camera || !latest.running) {
            return WatchResult(latest, "The watch changed • Review its current status")
        }
        access.check(false)
        try { api.stopVisualWatch(access.profile) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Check the current job after a lost response. */ }
        val now = current()
        val message = when {
            now?.id != reviewed.id -> "The server's current watch changed"
            now.status in setOf("cancelled", "canceled") -> "Frigate cancelled this watch"
            now.running -> "Frigate still reports this watch running"
            else -> "This watch has ended"
        }
        return WatchResult(now, message)
    }

    private fun strings(value: JsonElement?): List<String> =
        (value as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.distinct().sorted()
}
