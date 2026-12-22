package app.opah.tv.data.network

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.model.EventSearchQuery
import app.opah.tv.data.model.FrigateUserProfile
import app.opah.tv.data.model.ReviewItem
import app.opah.tv.data.model.ReviewSearchQuery
import app.opah.tv.data.model.RecordingExport
import app.opah.tv.data.model.BatchExportRequest
import app.opah.tv.data.model.IncidentDraft
import app.opah.tv.data.model.MotionSearchRequest
import kotlinx.serialization.json.JsonObject

interface FrigateGateway {
    suspend fun createClassifier(profile: ConnectionProfile, name: String, definition: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun collectClassifierExamples(profile: ConnectionProfile, kind: String, fields: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun getClassifierDataset(profile: ConnectionProfile, model: String, candidates: Boolean): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun getClassifierPicture(profile: ConnectionProfile, model: String, category: String?, file: String): ByteArray =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun labelClassifierPicture(profile: ConnectionProfile, model: String, category: String?, file: String, label: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun startClassifierTraining(profile: ConnectionProfile, model: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun getClassifierWorkerState(profile: ConnectionProfile, model: String): String? =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CLASSIFIER_TRAINING)
    suspend fun getFaces(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.FACE_LIBRARY)
    suspend fun getFaceImage(profile: ConnectionProfile, folder: String, file: String): ByteArray =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.FACE_LIBRARY)
    suspend fun updateFaceSample(profile: ConnectionProfile, folder: String, file: String, destination: String?): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.FACE_LIBRARY)
    suspend fun reprocessFaceSample(profile: ConnectionProfile, file: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.FACE_LIBRARY)
    suspend fun getConfigurationStreamNames(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun getSavedConfiguration(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun setConfigurationFields(profile: ConnectionProfile, data: kotlinx.serialization.json.JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun setCameraRole(profile: ConnectionProfile, name: String, cameras: Set<String>?): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun writeModeDefinition(profile: ConnectionProfile, fields: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun writeCameraMotionMask(profile: ConnectionProfile, camera: String, id: String, mask: kotlinx.serialization.json.JsonElement): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun writeCameraObjectMask(profile: ConnectionProfile, camera: String, label: String?, id: String, mask: kotlinx.serialization.json.JsonElement): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun writeCameraZone(profile: ConnectionProfile, camera: String, id: String, fields: kotlinx.serialization.json.JsonElement): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun createLocalAccount(profile: ConnectionProfile, username: String, password: String, role: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.LOCAL_ACCOUNTS)
    suspend fun setLocalPassword(profile: ConnectionProfile, username: String, password: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.LOCAL_ACCOUNTS)
    suspend fun deleteLocalAccount(profile: ConnectionProfile, username: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.LOCAL_ACCOUNTS)
    suspend fun getChatTools(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CHAT)
    fun chatLines(profile: ConnectionProfile, payload: String): kotlinx.coroutines.flow.Flow<String> =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.CHAT)
    suspend fun getVisualWatch(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.VISUAL_WATCH)
    suspend fun startVisualWatch(profile: ConnectionProfile, draft: app.opah.tv.data.CameraWatchDraft): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.VISUAL_WATCH)
    suspend fun stopVisualWatch(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.VISUAL_WATCH)
    suspend fun startPresetExport(profile: ConnectionProfile, camera: String, start: Double, end: Double, name: String,
        preset: app.opah.tv.data.NamedExportPreset): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.TIME_LAPSE_EXPORT)
    suspend fun submitHistoryFrame(profile: ConnectionProfile, camera: String, epochMillis: Long): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.PLUS_FRAME_SUBMISSION)
    suspend fun getHistoryTracking(profile: ConnectionProfile, camera: String, from: Double, until: Double): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.HISTORY_TRACKING)
    suspend fun getReplayStatus(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.DEBUG_REPLAY)
    suspend fun startRecordingReplay(profile: ConnectionProfile, camera: String, start: Long, end: Long): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.DEBUG_REPLAY)
    suspend fun startClipReplay(profile: ConnectionProfile, clipId: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.DEBUG_REPLAY)
    suspend fun stopReplay(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.DEBUG_REPLAY)
    suspend fun getReplayFrame(profile: ConnectionProfile, camera: String, overlays: Set<app.opah.tv.data.ReplayOverlay>): ByteArray =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.DEBUG_REPLAY)
    suspend fun getAccountConfiguration(profile: ConnectionProfile): String = getConfig(profile)

    suspend fun removeCameraKeepingExports(profile: ConnectionProfile, camera: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SERVER_CONFIGURATION)
    suspend fun getSemanticTriggerNames(profile: ConnectionProfile, camera: String): Set<String> =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun createSemanticReference(profile: ConnectionProfile, camera: String, id: String, seed: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun updateSemanticReference(profile: ConnectionProfile, camera: String, id: String, seed: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun removeSemanticReference(profile: ConnectionProfile, camera: String, id: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun removeSemanticRule(profile: ConnectionProfile, camera: String, id: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun setSemanticTriggerFields(profile: ConnectionProfile, camera: String, name: String, fields: JsonObject): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.SEMANTIC_TRIGGERS)
    suspend fun getLocalAccounts(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.LOCAL_ACCOUNTS)
    suspend fun setLocalAccountRole(profile: ConnectionProfile, name: String, role: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.LOCAL_ACCOUNTS)
    suspend fun getCurrentMediaScan(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MEDIA_MAINTENANCE)
    suspend fun getMediaScan(profile: ConnectionProfile, id: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MEDIA_MAINTENANCE)
    suspend fun startMediaScan(profile: ConnectionProfile, categories: Set<app.opah.tv.data.MediaCategory>, dry: Boolean): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MEDIA_MAINTENANCE)
    suspend fun login(profile: ConnectionProfile, password: String): FrigateUserProfile
    suspend fun refreshSession(profile: ConnectionProfile): FrigateUserProfile
    suspend fun logout(profile: ConnectionProfile)
    suspend fun getVersion(profile: ConnectionProfile): String
    suspend fun getConfig(profile: ConnectionProfile): String
    suspend fun getStats(profile: ConnectionProfile): String
    suspend fun getRecordingsStorage(profile: ConnectionProfile): String
    suspend fun getGo2RtcStreams(profile: ConnectionProfile): String
    suspend fun getGo2RtcStream(profile: ConnectionProfile, streamName: String): String
    suspend fun getPtzInfo(profile: ConnectionProfile, camera: String): String
    suspend fun getReview(profile: ConnectionProfile, query: ReviewSearchQuery): String
    suspend fun getReviewSummary(
        profile: ConnectionProfile,
        cameras: Set<String>,
        timezone: String,
    ): String = throw UnsupportedOperationException("Review summaries are not implemented by this gateway")
    suspend fun getReviewMotionActivity(
        profile: ConnectionProfile,
        cameras: Set<String>,
        after: Double,
        before: Double,
    ): String = throw UnsupportedOperationException("Motion activity is not implemented by this gateway")
    suspend fun getEventsByIds(
        profile: ConnectionProfile,
        eventIds: Set<String>,
    ): String = throw UnsupportedOperationException("Linked events are not implemented by this gateway")
    suspend fun searchEvents(profile: ConnectionProfile, query: EventSearchQuery): String
    suspend fun setReviewsViewed(
        profile: ConnectionProfile,
        reviewIds: Set<String>,
        reviewed: Boolean = true,
    )
    suspend fun getRecordings(
        profile: ConnectionProfile,
        camera: String,
        after: Double,
        before: Double,
    ): String
    suspend fun getRecordingSummary(
        profile: ConnectionProfile,
        camera: String,
        timezone: String,
    ): String = throw UnsupportedOperationException("Recording summaries are not implemented by this gateway")
    suspend fun getEventForEdit(profile: ConnectionProfile, id: String): String = getEventsByIds(profile, setOf(id))
    suspend fun requestEventProcessing(profile: ConnectionProfile, id: String, kind: app.opah.tv.data.EventProcessingKind): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.EVENT_METADATA)
    suspend fun setEventMetadata(profile: ConnectionProfile, id: String, field: app.opah.tv.data.model.EventMetadataField, value: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.EVENT_METADATA)
    suspend fun getExports(profile: ConnectionProfile): String =
        throw UnsupportedOperationException("Saved clips are not implemented by this gateway.")
    suspend fun startRecordingExport(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
        name: String,
    ): String = throw UnsupportedOperationException("Saved clips are not implemented by this gateway.")
    suspend fun startTimeLapseExport(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
        name: String,
    ): String = throw UnsupportedFrigateOperationException(FrigateContractOperation.TIME_LAPSE_EXPORT)
    suspend fun deleteExport(profile: ConnectionProfile, exportId: String): Unit =
        throw UnsupportedOperationException("Deleting saved recordings is not implemented by this gateway.")
    suspend fun deleteExports(profile: ConnectionProfile, exportIds: Set<String>): Unit =
        throw UnsupportedOperationException("Deleting saved recordings is not implemented by this gateway.")
    suspend fun getProfiles(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.PROFILE_MODES)
    suspend fun getActiveProfile(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.PROFILE_MODES)
    suspend fun setActiveProfile(profile: ConnectionProfile, profileName: String?): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.PROFILE_MODE_SWITCH)
    suspend fun startMotionSearch(profile: ConnectionProfile, request: MotionSearchRequest): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MOTION_SEARCH)
    suspend fun getMotionSearch(profile: ConnectionProfile, camera: String, jobId: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MOTION_SEARCH)
    suspend fun cancelMotionSearch(profile: ConnectionProfile, camera: String, jobId: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.MOTION_SEARCH)
    suspend fun startOnDemandRecording(
        profile: ConnectionProfile,
        camera: String,
        durationSeconds: Int?,
    ): String = throw UnsupportedFrigateOperationException(FrigateContractOperation.ON_DEMAND_RECORDING)
    suspend fun stopOnDemandRecording(profile: ConnectionProfile, eventId: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.ON_DEMAND_RECORDING)
    suspend fun startBatchExport(profile: ConnectionProfile, request: BatchExportRequest): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.BATCH_EXPORT)
    suspend fun getActiveExportJobs(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.EXPORT_JOBS)
    suspend fun getExportJob(profile: ConnectionProfile, exportId: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.EXPORT_JOBS)
    suspend fun getIncidents(profile: ConnectionProfile): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENTS)
    suspend fun createIncident(profile: ConnectionProfile, draft: IncidentDraft): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENT_MUTATION)
    suspend fun updateIncident(profile: ConnectionProfile, incidentId: String, draft: IncidentDraft): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENT_MUTATION)
    suspend fun deleteIncident(profile: ConnectionProfile, incidentId: String, deleteClips: Boolean): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENT_MUTATION)
    suspend fun reassignExports(
        profile: ConnectionProfile,
        exportIds: Set<String>,
        incidentId: String?,
    ): String = throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENT_MUTATION)
    suspend fun renameExport(profile: ConnectionProfile, exportId: String, name: String): String =
        throw UnsupportedFrigateOperationException(FrigateContractOperation.INCIDENT_MUTATION)
    fun reviewPlaybackUrl(profile: ConnectionProfile, item: ReviewItem): String
    fun recordingPlaybackUrl(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
    ): String
    fun exportPlaybackUrl(profile: ConnectionProfile, export: RecordingExport): String? = null
}
