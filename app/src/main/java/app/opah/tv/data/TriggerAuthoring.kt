package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import app.opah.tv.data.network.OpahException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class TriggerDraft(
    val name: String, val seed: String, val imageTime: Double? = null, val percent: Int = 80,
    val action: String? = null, val enabled: Boolean = false, val attributeKey: String? = null,
) {
    fun validate() {
        require(name == name.trim() && name.isNotBlank() && name.length <= 80 && name.none(Char::isISOControl))
        require(seed.isNotBlank() && seed.length <= 1000 && seed.none(Char::isISOControl))
        require(imageTime == null || imageTime.isFinite() && imageTime >= 0)
        require(percent in 1..100 && (action == null || action in semanticTriggerActions))
        require(attributeKey == null || editableTriggerId(attributeKey))
    }

    val settings get() = SemanticTriggerSettings(enabled, if (imageTime == null) "description" else "thumbnail",
        seed, percent.toBigDecimal().movePointLeft(2).stripTrailingZeros(), setOfNotNull(action), name)
    fun reviewed(): TriggerDraft {
        if (action != "attribute" || attributeKey != null) return this
        val label = name.lowercase().replace(Regex("[^a-z0-9]+"),"_").trim('_').take(48).ifEmpty { "activity" }
        return copy(attributeKey = label + "_" + UUID.randomUUID().toString().take(8))
    }
    fun reference() = buildJsonObject {
        put("type", settings.type)
        put("data", seed)
        put("threshold", JsonPrimitive(settings.threshold))
    }
    fun rule() = JsonObject(reference() + buildJsonObject {
        put("enabled", enabled)
        put("friendly_name", name)
        put("actions", buildJsonArray { action?.let { add(it) } })
    })
}

@Serializable
internal data class PendingTrigger(val id: String, val draft: TriggerDraft)

internal enum class TriggerSaveState { MISSING, REFERENCE_ONLY, COMPLETE, CONFLICT, DECLINED, NAME_IN_USE }

internal data class TriggerProgress(val pending: PendingTrigger, val state: TriggerSaveState) {
    val message get() = when (state) {
        TriggerSaveState.COMPLETE -> "Frigate saved the reference and camera rule"
        TriggerSaveState.REFERENCE_ONLY -> "Frigate has the reference image or text • The camera rule is missing"
        TriggerSaveState.MISSING -> "Frigate has not confirmed either part"
        TriggerSaveState.CONFLICT -> "The camera settings changed • Check the trigger in Frigate"
        TriggerSaveState.DECLINED -> "Frigate declined the reference and saved neither part"
        TriggerSaveState.NAME_IN_USE -> "A trigger already uses this name • Choose another name"
    }
}

internal class TriggerAuthoring(
    private val api: FrigateGateway, private val access: ServerAdminAccess, val camera: String,
    private val writes: Mutex, private val load: suspend () -> PendingTrigger?,
    private val save: suspend (PendingTrigger?, PendingTrigger?) -> Unit,
) {
    private val triggers = SemanticTriggers(api, access, camera)

    private suspend fun inspect(request: PendingTrigger): TriggerProgress {
        val entries = triggers.entries()
        val entry = entries.singleOrNull { it.id == request.id }
        val state = when {
            entries.any { it.id != request.id && it.name.equals(request.draft.name, ignoreCase = true) } -> TriggerSaveState.CONFLICT
            entry == null -> TriggerSaveState.MISSING
            entry.verified && entry.saved == request.draft.settings -> TriggerSaveState.COMPLETE
            entry.saved == null && entry.active == null && entry.hasEmbedding -> TriggerSaveState.REFERENCE_ONLY
            else -> TriggerSaveState.CONFLICT
        }
        return TriggerProgress(request, state)
    }

    suspend fun hasReferenceSource(draft: TriggerDraft): Boolean {
        access.check(false)
        if (draft.imageTime == null) return true
        return availableTriggerImage(api,access,camera,draft.seed,draft.imageTime)
    }

    suspend fun pending(): TriggerProgress? = writes.withLock {
        access.confirmAccount()
        load()?.let { settle(inspect(it)) }
    }

    suspend fun create(draft: TriggerDraft): TriggerProgress = writes.withLock {
        draft.validate()
        access.confirmAccount()
        load()?.let { return@withLock settle(inspect(it)) }
        val id = if (draft.action == "attribute") requireNotNull(draft.attributeKey) else "opah_" + UUID.randomUUID().toString().replace("-", "")
        val request = PendingTrigger(id, draft)
        val before = inspect(request)
        if (before.state != TriggerSaveState.MISSING) return@withLock before.copy(state = TriggerSaveState.NAME_IN_USE)
        check(hasReferenceSource(draft))
        save(null, request)
        send(before)
    }

    suspend fun resume(reviewed: TriggerProgress): TriggerProgress = writes.withLock {
        access.confirmAccount()
        check(load() == reviewed.pending)
        val now = inspect(reviewed.pending)
        if (now != reviewed) return@withLock settle(now)
        send(now)
    }

    suspend fun dismiss(reviewed: TriggerProgress) = writes.withLock {
        access.confirmAccount()
        check(load() == reviewed.pending && inspect(reviewed.pending) == reviewed)
        save(reviewed.pending, null)
    }

    private suspend fun settle(result: TriggerProgress): TriggerProgress {
        if (result.state == TriggerSaveState.COMPLETE) save(result.pending, null)
        return result
    }

    private suspend fun send(reviewed: TriggerProgress): TriggerProgress {
        val request = reviewed.pending
        var result = reviewed
        if (result.state == TriggerSaveState.MISSING) {
            check(hasReferenceSource(request.draft))
            access.check(false)
            var declined = false
            try { api.createSemanticReference(access.profile, camera, request.id, request.draft.reference()) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { declined = (failure as? OpahException)?.failure?.httpStatus in setOf(400, 403, 404, 422) }
            result = inspect(request)
            if (declined && result.state == TriggerSaveState.MISSING) {
                save(request, null)
                return result.copy(state = TriggerSaveState.DECLINED)
            }
        }
        if (result.state == TriggerSaveState.REFERENCE_ONLY) {
            // A unique reference can survive a lost reply. Recheck the camera before adding its rule.
            check(hasReferenceSource(request.draft))
            val current = inspect(request)
            if (current != result) return settle(current)
            access.check(false)
            try { api.setSemanticTriggerFields(access.profile, camera, request.id, request.draft.rule()) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Reconcile both components before offering another write. */ }
            result = inspect(request)
        }
        return settle(result)
    }
}
