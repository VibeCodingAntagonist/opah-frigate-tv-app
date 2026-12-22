package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import app.opah.tv.data.network.OpahException
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class MatchEdit(val id: String, val name: String, val type: String, val oldSeed: String,
    val seed: String, val time: Double?, val threshold: String, val original: String, val expected: String,
    val acknowledged: Boolean = false, val restoring: Boolean = false, val priorSeeds: Set<String> = emptySet()) {
    val possibleSeeds get() = priorSeeds + oldSeed + seed
}

internal enum class MatchState(val message: String) {
    READY("Frigate will reset the last match • The trigger will stay off"),
    UNCONFIRMED("Frigate lists this reference but cannot show its saved matching values • Reapply to confirm"),
    RULE_NEEDED("Frigate confirmed the reference • Its camera settings still need to be saved"),
    COMPLETE("Frigate confirmed the reference and matching camera settings"),
    UNCHANGED("Frigate already has these matching settings"),
    DECLINED("Frigate declined this reference • The trigger is still off"),
    SHARED("Changing this image would remove a preview used by another trigger"),
    UNKNOWN("Another trigger has incomplete settings • Its reference image cannot be checked"),
    CHANGED("The trigger changed in Frigate • Review it before continuing"),
    SERVER_ON("This trigger is on in Frigate • Turn it off there before changing the reference"),
    REMOVED("Frigate no longer lists this trigger"),
}

internal data class MatchReview(val edit: MatchEdit, val state: MatchState, val pending: Boolean)

internal class TriggerMatching(private val api: FrigateGateway, private val access: ServerAdminAccess, val camera: String,
    private val writes: Mutex, private val load: suspend () -> MatchEdit?, private val save: suspend (MatchEdit?, MatchEdit?) -> Unit) {
    private val triggers = SemanticTriggers(api, access, camera)

    suspend fun choices(type: String): List<SemanticTriggerEntry> = triggers.entries().filter {
        it.verified && editableTriggerId(it.id) && it.active?.enabled == false && it.active.type == type
    }

    private suspend fun inspect(edit: MatchEdit, pending: Boolean): MatchReview {
        val entries = triggers.entries()
        val row = entries.singleOrNull { it.id == edit.id }
        val actual = row?.active?.fingerprint()
        val others = entries.filter { it.id != edit.id }
        val previewsAtRisk = if (edit.type == "thumbnail") edit.possibleSeeds - edit.seed else emptySet()
        val state = when {
            row == null -> MatchState.REMOVED
            pending && row.verified && row.active?.enabled == true -> MatchState.SERVER_ON
            !row.verified || row.active?.enabled != false || actual !in setOf(edit.original,edit.expected) -> MatchState.CHANGED
            edit.original == edit.expected && !edit.restoring -> MatchState.UNCHANGED
            edit.acknowledged && actual == edit.expected -> MatchState.COMPLETE
            edit.acknowledged -> MatchState.RULE_NEEDED
            others.any { r -> listOfNotNull(r.saved,r.active).any { it.type == "thumbnail" && it.data in previewsAtRisk } } -> MatchState.SHARED
            previewsAtRisk.isNotEmpty() && others.any { it.hasEmbedding && !it.verified } -> MatchState.UNKNOWN
            pending -> MatchState.UNCONFIRMED
            actual != edit.original -> MatchState.CHANGED
            else -> MatchState.READY
        }
        return MatchReview(edit,state,pending)
    }

    suspend fun pending(): MatchReview? = writes.withLock {
        access.confirmAccount()
        load()?.let { settle(inspect(it,true)) }
    }

    suspend fun prepare(item: SemanticTriggerEntry, seed: String, imageTime: Double?, threshold: BigDecimal): MatchReview = writes.withLock {
        access.confirmAccount()
        load()?.let { return@withLock settle(inspect(it,true)) }
        val baseline = checkNotNull(item.active)
        require(item.verified && !baseline.enabled && editableTriggerId(item.id))
        require(seed.isNotBlank() && seed.length <= 1000 && seed.none(Char::isISOControl))
        require(threshold > BigDecimal.ZERO && threshold <= BigDecimal.ONE)
        require(baseline.type in setOf("thumbnail","description"))
        require(imageTime == null || baseline.type == "thumbnail" && imageTime.isFinite() && imageTime >= 0)
        require(baseline.type != "thumbnail" || seed == baseline.data || imageTime != null)
        val desired = baseline.copy(data=seed, threshold=threshold.stripTrailingZeros())
        val edit = MatchEdit(item.id,item.name,baseline.type,baseline.data,seed,imageTime,desired.threshold.toPlainString(),
            baseline.fingerprint(),desired.fingerprint())
        inspect(edit,false)
    }

    private suspend fun settle(result: MatchReview): MatchReview {
        if (result.pending && result.state in setOf(MatchState.COMPLETE,MatchState.REMOVED)) {
            save(result.edit,null)
            return result.copy(pending=false)
        }
        return result
    }

    suspend fun reviewSavedValues(reviewed: MatchReview): MatchReview = writes.withLock {
        access.confirmAccount()
        val prior = reviewed.edit
        check(reviewed.pending && load() == prior)
        val current = inspect(prior,true)
        if (current != reviewed) return@withLock settle(current)
        val row = triggers.entries().singleOrNull { it.id == prior.id } ?: return@withLock settle(inspect(prior,true))
        val rule = row.saved
        if (!row.verified || rule == null || rule.enabled || rule.type != prior.type) return@withLock current
        // Change only the local recovery plan. The remote will review the current camera values before resubmitting.
        val restore = MatchEdit(prior.id,row.name,rule.type,prior.seed,rule.data,null,rule.threshold.toPlainString(),
            rule.fingerprint(),rule.fingerprint(),restoring=true,priorSeeds=prior.possibleSeeds)
        save(prior,restore)
        inspect(restore,true)
    }

    suspend fun apply(reviewed: MatchReview): MatchReview = writes.withLock {
        access.confirmAccount()
        val saved = load()
        val edit = reviewed.edit
        check(if (reviewed.pending) saved == edit else saved == null)
        var current = inspect(edit, saved != null)
        if (current != reviewed) return@withLock settle(current)
        if (current.state == MatchState.READY || current.state == MatchState.UNCONFIRMED) {
            if (edit.time != null) check(availableTriggerImage(api,access,camera,edit.seed,edit.time))
            // The status API exposes only the reference key. Preserve uncertainty across restarts.
            if (saved == null) save(null,edit)
            access.check(false)
            val payload = buildJsonObject {
                put("type",edit.type)
                put("data",edit.seed)
                put("threshold",JsonPrimitive(edit.threshold.toBigDecimal()))
            }
            var rejected = false
            val acknowledged = try {
                val body = Json.parseToJsonElement(api.updateSemanticReference(access.profile,camera,edit.id,payload)).jsonObject
                body["success"]?.jsonPrimitive?.booleanOrNull == true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                rejected = (error as? OpahException)?.failure?.httpStatus in setOf(400,403,404,422)
                false
            }
            if (!acknowledged) {
                val result = inspect(edit,true)
                if (saved == null && rejected && result.state == MatchState.UNCONFIRMED) {
                    save(edit,null)
                    return@withLock result.copy(state=MatchState.DECLINED,pending=false)
                }
                return@withLock settle(result)
            }
            val verified = edit.copy(acknowledged=true)
            save(edit,verified)
            current = inspect(verified,true)
        }
        if (current.state == MatchState.RULE_NEEDED) {
            val verified = current.edit
            access.check(false)
            val fields = buildJsonObject {
                put("data",verified.seed)
                put("threshold",JsonPrimitive(verified.threshold.toBigDecimal()))
            }
            try { api.setSemanticTriggerFields(access.profile,camera,verified.id,fields) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Reread the saved and running rule without resending the reference. */ }
            current = inspect(verified,true)
        }
        settle(current)
    }
}

internal suspend fun availableTriggerImage(api: FrigateGateway, access: ServerAdminAccess, camera: String,
    eventId: String, startTime: Double): Boolean {
    access.check(false)
    val rows = FrigateJsonParsers().parseSearchEvents(api.getEventForEdit(access.profile,eventId))
    access.check(false)
    return rows.singleOrNull { it.id == eventId && it.camera == camera && it.startTime == startTime }?.objectType == "object"
}
