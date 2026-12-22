package app.opah.tv.data

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.network.FrigateGateway
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal fun plusFrameEnabled(config: JsonObject?): Boolean {
    val plus = config?.get("plus") as? JsonObject
    return (plus?.get("enabled") as? JsonPrimitive)?.booleanOrNull == true
}

internal class FrameReviewUnavailable(message: String) : IllegalStateException(message)

internal class PlusFrame(
    private val api: FrigateGateway,
    private val receipts: ProfileRepository,
    private val profile: ConnectionProfile,
    account: String,
    val camera: String,
    val epochMillis: Long,
    private val checkLocal: () -> Unit,
    private val confirmAccount: suspend () -> Unit,
) {
    private val key = "${account}_${camera.length}_${camera}_$epochMillis"

    init {
        require(!profile.withoutSignIn && camera.isNotBlank() && !camera.startsWith(REPLAY_CAMERA_PREFIX) && epochMillis >= 0)
    }

    suspend fun confirmAccess() {
        checkLocal()
        confirmAccount()
        checkLocal()
        if (!plusFrameEnabled(Json.parseToJsonElement(api.getAccountConfiguration(profile)) as? JsonObject)) {
            throw FrameReviewUnavailable("Frigate+ is unavailable on this server")
        }
        checkLocal()
    }

    suspend fun receipt(): String? {
        checkLocal()
        return receipts.frameReceipt(profile, key).also { checkLocal() }
    }

    /** The upstream route has no submission lookup. An interrupted write remains claimed. */
    suspend fun submit(): String = receipts.frameSubmissionLock.withLock {
        confirmAccess()
        receipt()?.let { return@withLock it }
        val claim = UUID.randomUUID().toString()
        check(receipts.changeFrameReceipt(profile, key, expected = null, next = claim))
        try {
            checkLocal()
        } catch (revoked: Exception) {
            receipts.changeFrameReceipt(profile, key, claim, null)
            throw revoked
        }
        val response = try {
            Json.parseToJsonElement(api.submitHistoryFrame(profile, camera, epochMillis)) as? JsonObject
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if ((response?.get("success") as? JsonPrimitive)?.booleanOrNull == true) {
            check(receipts.changeFrameReceipt(profile, key, claim, ACCEPTED))
        }
        requireNotNull(receipt())
    }

    suspend fun checkedMissing(reviewed: String) = receipts.frameSubmissionLock.withLock {
        require(reviewed != ACCEPTED)
        confirmAccess()
        check(receipts.changeFrameReceipt(profile, key, expected = reviewed, next = null))
    }

    companion object { const val ACCEPTED = "accepted" }
}
