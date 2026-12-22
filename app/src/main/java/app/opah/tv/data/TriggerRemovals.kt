package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class PendingTriggerRemoval(val id: String, val name: String, val seed: String, val original: String)

internal fun SemanticTriggerSettings.fingerprint(): String {
    val details = buildJsonArray {
        add(enabled)
        add(type)
        add(data)
        add(threshold.stripTrailingZeros().toPlainString())
        add(JsonPrimitive(displayName))
        add(buildJsonArray { actions.sorted().forEach { add(it) } })
    }
    return MessageDigest.getInstance("SHA-256").digest(details.toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

internal enum class RemovalState(val message: String) {
    READY("Frigate will stop matching future activity and remove this trigger’s reference"),
    REFERENCE_ONLY("The camera rule is gone • The saved reference still needs to be removed"),
    REMOVED("Frigate removed the camera rule and its reference"),
    SHARED("Another trigger uses this image • Removing it would also remove the other trigger’s preview"),
    UNKNOWN_REFERENCE("A second trigger has incomplete settings • Frigate cannot identify its reference image"),
    CHANGED("This trigger changed • Review the saved and running settings"),
}

internal data class TriggerRemovalReview(val request: PendingTriggerRemoval, val state: RemovalState, val pending: Boolean)

internal class TriggerRemovals(
    private val api: FrigateGateway, private val access: ServerAdminAccess, val camera: String,
    private val writes: Mutex, private val load: suspend () -> PendingTriggerRemoval?,
    private val save: suspend (PendingTriggerRemoval?, PendingTriggerRemoval?) -> Unit,
    private val matching: suspend () -> MatchEdit? = { null },
) {
    private val triggers = SemanticTriggers(api, access, camera)

    private suspend fun inspect(request: PendingTriggerRemoval, pending: Boolean): TriggerRemovalReview {
        val entries = triggers.entries()
        val item = entries.singleOrNull { it.id == request.id }
        val others = entries.filter { it.id != request.id }
        val edit = matching()
        val state = when {
            item == null -> RemovalState.REMOVED
            edit?.id == request.id -> RemovalState.CHANGED
            edit?.type == "thumbnail" && request.seed in edit.possibleSeeds -> RemovalState.UNKNOWN_REFERENCE
            others.any { row -> listOfNotNull(row.saved, row.active).any { it.type == "thumbnail" && it.data == request.seed } } -> RemovalState.SHARED
            others.any { it.hasEmbedding && !it.verified } -> RemovalState.UNKNOWN_REFERENCE
            item.verified && item.saved?.fingerprint() == request.original -> RemovalState.READY
            pending && item.hasEmbedding && item.active == null && item.saved == null -> RemovalState.REFERENCE_ONLY
            else -> RemovalState.CHANGED
        }
        return TriggerRemovalReview(request, state, pending)
    }

    suspend fun review(item: SemanticTriggerEntry?): TriggerRemovalReview? = writes.withLock {
        access.confirmAccount()
        val pending = load()
        if (pending != null) return@withLock settle(inspect(pending, true))
        if (item == null || !item.verified || !editableTriggerId(item.id)) return@withLock null
        val old = checkNotNull(item.saved)
        inspect(PendingTriggerRemoval(item.id, item.name, old.data, old.fingerprint()), false)
    }

    private suspend fun settle(result: TriggerRemovalReview): TriggerRemovalReview {
        if (result.state == RemovalState.REMOVED && result.pending) {
            save(result.request, null)
            return result.copy(pending = false)
        }
        return result
    }

    suspend fun remove(reviewed: TriggerRemovalReview): TriggerRemovalReview = writes.withLock {
        access.confirmAccount()
        val request = reviewed.request
        val claim = load()
        check(claim == null && !reviewed.pending || claim == request && reviewed.pending)
        var current = inspect(request, claim != null)
        if (current != reviewed || current.state !in setOf(RemovalState.READY,RemovalState.REFERENCE_ONLY)) return@withLock settle(current)
        access.check(true)
        if (claim == null) save(null, request)
        if (current.state == RemovalState.READY) {
            access.check(true)
            try { api.removeSemanticRule(access.profile, camera, request.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Only the readback can advance the removal to its reference. */ }
            current = inspect(request, true)
        }
        if (current.state == RemovalState.REFERENCE_ONLY) {
            access.check(true)
            try { api.removeSemanticReference(access.profile, camera, request.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Preserve the claim until the server shows both parts gone. */ }
            current = inspect(request, true)
        }
        settle(current)
    }

    suspend fun dismiss(reviewed: TriggerRemovalReview) = writes.withLock {
        access.confirmAccount()
        check(reviewed.pending && load() == reviewed.request && inspect(reviewed.request, true) == reviewed)
        save(reviewed.request, null)
    }
}
