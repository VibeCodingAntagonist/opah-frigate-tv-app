package app.opah.tv.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.opah.tv.data.model.ConnectionProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.connectionDataStore by preferencesDataStore(name = "connection_profile")

interface ConnectionProfileStore {
    suspend fun load(): ConnectionProfile?
    suspend fun save(profile: ConnectionProfile)
    suspend fun clear()
}

class ProfileRepository internal constructor(private val store: DataStore<Preferences>) : ConnectionProfileStore {
    constructor(context: Context) : this(context.connectionDataStore)

    val automaticLiveRecovery = store.data.map { preferences ->
        val profile = preferences.connectionProfile()
        AutomaticLiveRecoveryPreference(preferences[AUTOMATIC_RECOVERY_BINDING]
            ?.takeIf { it == profile?.let(::automaticLiveRecoveryBinding) })
    }

    suspend fun setAutomaticLiveRecovery(profile: ConnectionProfile, enabled: Boolean) {
        val binding = automaticLiveRecoveryBinding(profile) ?: return
        store.edit { preferences ->
            val saved = preferences.connectionProfile()
            if (saved?.let(::automaticLiveRecoveryBinding) != binding) return@edit
            if (enabled) preferences[AUTOMATIC_RECOVERY_BINDING] = binding
            else preferences.remove(AUTOMATIC_RECOVERY_BINDING)
        }
    }
    internal val hasSavedProfile = store.data.map { it[API_URL] != null && it[USERNAME] != null }
    override suspend fun load(): ConnectionProfile? = store.data.first().connectionProfile()

    override suspend fun save(profile: ConnectionProfile) {
        store.edit { preferences ->
            val old = preferences.connectionProfile()
            if (old?.let(::automaticLiveRecoveryBinding) != automaticLiveRecoveryBinding(profile)) {
                preferences.remove(AUTOMATIC_RECOVERY_BINDING)
            }
            preferences[API_URL] = profile.apiBaseUrl
            preferences[USERNAME] = profile.username
            preferences[WITHOUT_SIGN_IN] = profile.withoutSignIn
            profile.proxyId?.let { preferences[PROXY_ID] = it } ?: preferences.remove(PROXY_ID)
            profile.rtspHostOverride?.let { preferences[RTSP_HOST] = it }
                ?: preferences.remove(RTSP_HOST)
            preferences[RTSP_PORT] = profile.rtspPort
        }
    }

    override suspend fun clear() {
        store.edit { it.clear() }
    }

    internal suspend fun lastMediaJob(account: String): String? =
        store.data.first()[stringPreferencesKey("media_job_$account")]

    private fun Preferences.readExportPresets(account: String): List<NamedExportPreset> =
        this[stringPreferencesKey("export_presets_$account")]?.let { Json.decodeFromString<List<NamedExportPreset>>(it) }.orEmpty()

    internal suspend fun exportPresets(profile: ConnectionProfile, account: String): List<NamedExportPreset> {
        val preferences = store.data.first()
        check(preferences.connectionProfile() == profile)
        return preferences.readExportPresets(account)
    }

    internal suspend fun editExportPreset(profile: ConnectionProfile, account: String, original: NamedExportPreset?, next: NamedExportPreset?, allowed: () -> Boolean) {
        require(original != null || next != null)
        store.edit { preferences ->
            check(preferences.connectionProfile() == profile)
            check(allowed())
            val current = preferences.readExportPresets(account).toMutableList()
            if (original != null) check(current.remove(original)) { "This preset changed • Reopen it to edit" }
            if (next != null) {
                require(current.none { it.name.equals(next.name, ignoreCase = true) }) { "Choose a different preset name" }
                current.add(next)
            }
            preferences[stringPreferencesKey("export_presets_$account")] = Json.encodeToString(current.sortedBy { it.name.lowercase() })
        }
    }

    internal suspend fun chatConsent(profile: ConnectionProfile, account: String): String? {
        val preferences = store.data.first()
        check(preferences.connectionProfile() == profile)
        return preferences[stringPreferencesKey("chat_consent_$account")]
    }

    internal suspend fun setChatConsent(profile: ConnectionProfile, account: String, value: String?, checkAccess: () -> Unit) {
        store.edit { preferences ->
            check(preferences.connectionProfile() == profile)
            checkAccess()
            val key = stringPreferencesKey("chat_consent_$account")
            if (value == null) preferences.remove(key) else preferences[key] = value
        }
    }

    internal val frameSubmissionLock = kotlinx.coroutines.sync.Mutex()
    internal val renditionLock = kotlinx.coroutines.sync.Mutex()
    internal val triggerLock = kotlinx.coroutines.sync.Mutex()

    internal suspend fun pendingTrigger(profile: ConnectionProfile, cameraKey: String): PendingTrigger? {
        return cameraRecord(profile, "trigger_request_$cameraKey")
    }

    internal suspend fun changePendingTrigger(profile: ConnectionProfile, cameraKey: String, old: PendingTrigger?,
        next: PendingTrigger?, checkAccess: () -> Unit) {
        changeCameraRecord(profile, "trigger_request_$cameraKey", old, next, checkAccess)
    }

    internal suspend fun cameraRemovalRequest(profile: ConnectionProfile, account: String): CameraRemovalRequest? =
        cameraRecord(profile, "camera_removal_" + configurationDigest(account))

    internal suspend fun changeCameraRemovalRequest(profile: ConnectionProfile, account: String, old: CameraRemovalRequest?,
        next: CameraRemovalRequest?, checkAccess: () -> Unit) =
        changeCameraRecord(profile, "camera_removal_" + configurationDigest(account), old, next, checkAccess)

    internal suspend fun enrollmentRequest(profile: ConnectionProfile, account: String): CameraEnrollmentRequest? =
        cameraRecord(profile, "camera_enrollment_" + configurationDigest(account))

    internal suspend fun changeEnrollmentRequest(profile: ConnectionProfile, account: String, old: CameraEnrollmentRequest?,
        next: CameraEnrollmentRequest?, checkAccess: () -> Unit) =
        changeCameraRecord(profile, "camera_enrollment_" + configurationDigest(account), old, next, checkAccess)

    internal suspend fun classifierRequest(profile: ConnectionProfile, key: String): ClassifierRequest? =
        cameraRecord(profile, "classifier_request_$key")

    internal suspend fun changeClassifierRequest(profile: ConnectionProfile, key: String, old: ClassifierRequest?,
        next: ClassifierRequest?, checkAccess: () -> Unit) =
        changeCameraRecord(profile, "classifier_request_$key", old, next, checkAccess)

    internal suspend fun pendingTriggerRemoval(profile: ConnectionProfile, key: String): PendingTriggerRemoval? =
        cameraRecord(profile, "trigger_removal_$key")

    internal suspend fun pendingTriggerMatch(profile: ConnectionProfile, key: String): MatchEdit? =
        cameraRecord(profile, "trigger_match_$key")

    internal suspend fun changeTriggerMatch(profile: ConnectionProfile, key: String, old: MatchEdit?,
        next: MatchEdit?, checkAccess: () -> Unit) =
        changeCameraRecord(profile, "trigger_match_$key", old, next, checkAccess)

    internal suspend fun changeTriggerRemoval(profile: ConnectionProfile, key: String, old: PendingTriggerRemoval?,
        next: PendingTriggerRemoval?, checkAccess: () -> Unit) =
        changeCameraRecord(profile, "trigger_removal_$key", old, next, checkAccess)

    private suspend inline fun <reified T> cameraRecord(profile: ConnectionProfile, name: String): T? {
        val saved = store.data.first()
        check(saved.connectionProfile() == profile)
        return saved[stringPreferencesKey(name)]?.let { Json.decodeFromString<T>(it) }
    }

    private suspend inline fun <reified T> changeCameraRecord(profile: ConnectionProfile, name: String, old: T?,
        next: T?, crossinline checkAccess: () -> Unit) {
        store.edit { saved ->
            checkAccess()
            check(saved.connectionProfile() == profile)
            val key = stringPreferencesKey(name)
            check(saved[key]?.let { Json.decodeFromString<T>(it) } == old)
            if (next == null) saved.remove(key) else saved[key] = Json.encodeToString(next)
        }
    }

    internal suspend fun renditionClaim(profile: ConnectionProfile, key: String): TvRenditionClaim? {
        val saved = store.data.first()
        check(saved.connectionProfile() == profile)
        return saved[stringPreferencesKey("managed_rendition_$key")]?.let { Json.decodeFromString<TvRenditionClaim>(it) }
    }

    internal suspend fun changeRenditionClaim(profile: ConnectionProfile, key: String, old: TvRenditionClaim?, next: TvRenditionClaim?, checkAccess: () -> Unit) {
        store.edit { saved ->
            check(saved.connectionProfile() == profile)
            checkAccess()
            val preference = stringPreferencesKey("managed_rendition_$key")
            val current = saved[preference]?.let { Json.decodeFromString<TvRenditionClaim>(it) }
            check(current == old)
            if (next == null) saved.remove(preference) else saved[preference] = Json.encodeToString(next)
        }
    }

    internal suspend fun frameReceipt(profile: ConnectionProfile, frame: String): String? {
        val preferences = store.data.first()
        check(preferences.connectionProfile() == profile)
        return preferences[stringPreferencesKey("plus_frame_$frame")]
    }

    internal suspend fun eventReceipt(profile: ConnectionProfile, id: String): EventProcessingReceipt? {
        val saved = store.data.first()
        check(saved.connectionProfile() == profile)
        return saved[stringPreferencesKey("event_request_$id")]?.let { Json.decodeFromString<EventProcessingReceipt>(it) }
    }

    internal suspend fun changeEventReceipt(profile: ConnectionProfile, id: String, old: EventProcessingReceipt?,
        next: EventProcessingReceipt?, checkAccess: () -> Unit) {
        store.edit { saved ->
            checkAccess()
            check(saved.connectionProfile() == profile)
            val key = stringPreferencesKey("event_request_$id")
            check(saved[key]?.let { Json.decodeFromString<EventProcessingReceipt>(it) } == old)
            if (next == null) saved.remove(key) else saved[key] = Json.encodeToString(next)
        }
    }

    internal suspend fun changeFrameReceipt(profile: ConnectionProfile, frame: String, expected: String?, next: String?): Boolean {
        var changed = false
        val key = stringPreferencesKey("plus_frame_$frame")
        store.edit { preferences ->
            check(preferences.connectionProfile() == profile)
            if (preferences[key] == expected) {
                if (next == null) preferences.remove(key) else preferences[key] = next
                changed = true
            }
        }
        return changed
    }

    internal suspend fun rememberMediaJob(profile: ConnectionProfile, account: String, id: String) {
        store.edit { preferences ->
            if (preferences.connectionProfile() == profile) preferences[stringPreferencesKey("media_job_$account")] = id
        }
    }

    internal suspend fun claimMediaCleanup(profile: ConnectionProfile, account: String, reviewedId: String): Boolean {
        var claimed = false
        store.edit { preferences ->
            val key = stringPreferencesKey("media_cleanup_$account")
            if (preferences.connectionProfile() == profile && preferences[key] != reviewedId) {
                preferences[key] = reviewedId
                claimed = true
            }
        }
        return claimed
    }

    /** Atomically claim a range before posting. A resumed attempt only reads its existing receipt. */
    internal suspend fun reserveExport(profile: ConnectionProfile, key: String, token: String): String {
        val receipt = stringPreferencesKey("pending_export_$key")
        return requireNotNull(store.edit { preferences ->
            check(preferences.connectionProfile() == profile)
            if (preferences[receipt] == null) preferences[receipt] = token
        }[receipt])
    }

    internal suspend fun updateExportReceipt(key: String, token: String, id: String?) {
        val receipt = stringPreferencesKey("pending_export_$key")
        store.edit { preferences ->
            if (preferences[receipt]?.substringBefore('|') != token) return@edit
            if (id == null) preferences.remove(receipt) else preferences[receipt] = "$token|$id"
        }
    }

    private fun Preferences.connectionProfile(): ConnectionProfile? {
        val url = this[API_URL] ?: return null
        val username = this[USERNAME] ?: return null
        val profile = ConnectionProfile(url, username, this[RTSP_HOST], this[RTSP_PORT] ?: 8554, proxyId = this[PROXY_ID])
        // Older installs inferred the mode from the configured port.
        return this[WITHOUT_SIGN_IN]?.let { profile.copy(withoutSignIn = it) } ?: profile
    }

    private companion object {
        val API_URL = stringPreferencesKey("api_base_url")
        val USERNAME = stringPreferencesKey("username")
        val WITHOUT_SIGN_IN = booleanPreferencesKey("without_sign_in")
        val PROXY_ID = stringPreferencesKey("proxy_id")
        val RTSP_HOST = stringPreferencesKey("rtsp_host_override")
        val RTSP_PORT = intPreferencesKey("rtsp_port")
        val AUTOMATIC_RECOVERY_BINDING = stringPreferencesKey("automatic_live_recovery_binding")
    }
}
