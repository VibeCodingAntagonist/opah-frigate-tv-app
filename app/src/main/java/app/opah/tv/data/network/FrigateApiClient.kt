package app.opah.tv.data.network

import app.opah.tv.data.FrigateVersionPolicy
import app.opah.tv.data.REPLAY_CAMERA_PREFIX
import app.opah.tv.data.ReplayOverlay
import app.opah.tv.data.awaitCameraImageBytes
import app.opah.tv.data.model.FrigateApiGeneration
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.model.EventSearchQuery
import app.opah.tv.data.model.FrigateUserProfile
import app.opah.tv.data.model.ReviewItem
import app.opah.tv.data.model.ReviewSearchQuery
import app.opah.tv.data.model.ReviewSeverity
import app.opah.tv.data.model.RecordingExport
import app.opah.tv.data.model.BatchExportRequest
import app.opah.tv.data.model.IncidentDraft
import app.opah.tv.data.model.MotionSearchRequest
import app.opah.tv.data.model.isSafeLiteralLicensePlateFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class FrigateApiClient(
    val httpClient: OkHttpClient,
    private val cookieJar: SessionCookieStore,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val proxyTransport: ((ConnectionProfile) -> Pair<OkHttpClient, SessionCookieStore>)? = null,
) : FrigateGateway {
    private val noSignInClient by lazy { httpClient.newBuilder().cookieJar(CookieJar.NO_COOKIES).build() }

    private fun proxy(profile: ConnectionProfile): Pair<OkHttpClient, SessionCookieStore>? =
        if (profile.proxyId == null) null else proxyTransport?.invoke(profile)
            ?: throw AuthenticationExpiredException("Sign in to the proxy again")

    private fun sessionCookies(profile: ConnectionProfile): SessionCookieStore = proxy(profile)?.second ?: cookieJar

    internal fun hasSession(profile: ConnectionProfile): Boolean = sessionCookies(profile).hasUnexpiredSession()

    override suspend fun login(profile: ConnectionProfile, password: String): FrigateUserProfile {
        sessionCookies(profile).clear()
        if (profile.withoutSignIn) return getProfile(profile)
        require(password.isNotEmpty()) { "Password is required." }
        val payload = buildString {
            append("{\"user\":")
            append(json.encodeToString(profile.username))
            append(",\"password\":")
            append(json.encodeToString(password))
            append('}')
        }
        execute(
            profile,
            Request.Builder()
                .url(apiUrl(profile, "login"))
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build(),
            invalidCredentials = true,
        )
        if (!hasSession(profile)) {
            throw OpahException(
                OpahFailure(
                    OpahErrorCode.INVALID_RESPONSE,
                    "Frigate accepted the login but did not return a usable session cookie.",
                    RecoveryAction.RETRY,
                    retryable = true,
                ),
            )
        }
        return getProfile(profile)
    }

    override suspend fun refreshSession(profile: ConnectionProfile): FrigateUserProfile {
        if (profile.withoutSignIn) return getProfile(profile)
        if (!hasSession(profile)) {
            throw AuthenticationExpiredException("The saved Frigate session has expired. Sign in again.")
        }
        execute(profile, Request.Builder().url(apiUrl(profile, "auth")).get().build())
        return getProfile(profile)
    }

    override suspend fun logout(profile: ConnectionProfile) {
        if (!profile.withoutSignIn) {
            runCatching {
                execute(
                    profile,
                    Request.Builder().url(apiUrl(profile, "logout")).get().build(),
                    acceptedStatusCodes = setOf(303),
                )
            }
        }
        sessionCookies(profile).clear()
    }

    override suspend fun getVersion(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "version")).get().build()).trim()

    override suspend fun getConfig(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "config")).get().build())

    override suspend fun getStats(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "stats")).get().build())

    override suspend fun getRecordingsStorage(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "recordings", "storage")).get().build())

    override suspend fun getGo2RtcStreams(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "go2rtc", "streams")).get().build())

    override suspend fun getConfigurationStreamNames(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "go2rtc", "streams")))

    internal suspend fun getCameraSpeakerCodecs(profile: ConnectionProfile, streamName: String): Set<String> =
        app.opah.tv.playback.cameraSpeakerCodecs(executeText(profile, freshGet(apiUrl(profile, "go2rtc", "streams", streamName))))

    override suspend fun getGo2RtcStream(profile: ConnectionProfile, streamName: String): String =
        executeText(
            profile,
            Request.Builder()
                .url(apiUrl(profile, "go2rtc", "streams", streamName))
                .get()
                .build(),
        )

    override suspend fun getPtzInfo(profile: ConnectionProfile, camera: String): String {
        require(camera.isNotBlank()) { "Camera is required." }
        return executeText(
            profile,
            Request.Builder()
                .url(apiUrl(profile, camera, "ptz", "info"))
                .get()
                .build(),
        )
    }

    override suspend fun getReview(profile: ConnectionProfile, query: ReviewSearchQuery): String {
        require(query.cameras.isNotEmpty()) { "At least one permitted camera is required." }
        require(query.before == null || query.after == null || query.before >= query.after) {
            "Review range end must not precede its start."
        }
        val builder = apiUrl(profile, "review").newBuilder()
            .addQueryParameter("cameras", query.cameras.sorted().joinToString(","))
            .addQueryParameter("limit", query.limit.coerceIn(1, 200).toString())
        val severity = when (query.severity) {
            ReviewSeverity.ALERT -> "alert"
            ReviewSeverity.DETECTION -> "detection"
            ReviewSeverity.SIGNIFICANT_MOTION,
            ReviewSeverity.UNKNOWN,
            null,
            -> null
        }
        severity?.let { builder.addQueryParameter("severity", it) }
        query.label?.takeIf(String::isNotBlank)?.let { builder.addQueryParameter("labels", it) }
        query.zone?.takeIf(String::isNotBlank)?.let { builder.addQueryParameter("zones", it) }
        query.reviewed?.let { builder.addQueryParameter("reviewed", if (it) "1" else "0") }
        query.after?.let { builder.addQueryParameter("after", it.toString()) }
        query.before?.let { builder.addQueryParameter("before", it.toString()) }
        val url = builder.build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getReviewSummary(
        profile: ConnectionProfile,
        cameras: Set<String>,
        timezone: String,
    ): String {
        require(cameras.isNotEmpty()) { "At least one permitted camera is required." }
        val url = apiUrl(profile, "review", "summary").newBuilder()
            .addQueryParameter("cameras", cameras.sorted().joinToString(","))
            .addQueryParameter("timezone", timezone)
            .build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getReviewMotionActivity(
        profile: ConnectionProfile,
        cameras: Set<String>,
        after: Double,
        before: Double,
    ): String {
        require(cameras.isNotEmpty()) { "At least one permitted camera is required." }
        require(before >= after) { "Motion range end must not precede its start." }
        val url = apiUrl(profile, "review", "activity", "motion").newBuilder()
            .addQueryParameter("cameras", cameras.sorted().joinToString(","))
            .addQueryParameter("after", after.toString())
            .addQueryParameter("before", before.toString())
            .addQueryParameter("scale", "30")
            .build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getEventsByIds(
        profile: ConnectionProfile,
        eventIds: Set<String>,
    ): String {
        require(eventIds.isNotEmpty()) { "At least one event is required." }
        require(eventIds.none(String::isBlank)) { "Event IDs cannot be blank." }
        val url = apiUrl(profile, "event_ids").newBuilder()
            .addQueryParameter("ids", eventIds.sorted().joinToString(","))
            .build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getEventForEdit(profile: ConnectionProfile, id: String): String {
        requireIdentifier(id, "Activity item")
        val url = apiUrl(profile, "event_ids").newBuilder().addQueryParameter("ids", id).build()
        return executeText(profile, freshGet(url))
    }

    override suspend fun requestEventProcessing(profile: ConnectionProfile, id: String, kind: app.opah.tv.data.EventProcessingKind): String {
        requireIdentifier(id, "Activity item")
        val (url, payload) = if (kind == app.opah.tv.data.EventProcessingKind.TRANSCRIBE) {
            apiUrl(profile, "audio", "transcribe") to json.encodeToString(mapOf("event_id" to id))
        } else {
            apiUrl(profile, "events", id, "description", "regenerate").newBuilder()
                .addQueryParameter("source", kind.source).build() to "{}"
        }
        return executeText(profile, Request.Builder().url(url).put(oneShotJson(payload)).build())
    }

    // Frigate's HTTP frontend can serve the previous representation even on a no-cache request.
    // A new URL is necessary when a decision depends on the server's current value.
    private fun freshGet(url: HttpUrl): Request = Request.Builder()
        .url(url.newBuilder().addQueryParameter("_", java.util.UUID.randomUUID().toString()).build())
        .header("Cache-Control", "no-cache, no-store")
        .get().build()

    override suspend fun setEventMetadata(profile: ConnectionProfile, id: String, field: app.opah.tv.data.model.EventMetadataField, value: String): String {
        requireIdentifier(id, "Activity item")
        val payload = json.encodeToString(mapOf(field.parameter to value))
        return executeText(profile, Request.Builder().url(apiUrl(profile, "events", id, field.path))
            .post(oneShotJson(payload)).build())
    }

    override suspend fun searchEvents(profile: ConnectionProfile, query: EventSearchQuery): String {
        val text = query.text?.trim().orEmpty()
        val eventId = query.eventId?.trim().orEmpty()
        val recognizedLicensePlate = query.recognizedLicensePlate?.trim().orEmpty()
        require(text.isNotEmpty() || eventId.isNotEmpty()) { "Search text or an activity item is required." }
        require(text.length <= MAX_SEARCH_TEXT_LENGTH) { "Search text is too long." }
        require(query.cameras.isNotEmpty()) { "At least one permitted camera is required." }
        require(query.before == null || query.after == null || query.before >= query.after) {
            "Search range end must not precede its start."
        }
        require(
            recognizedLicensePlate.isEmpty() || isSafeLiteralLicensePlateFilter(recognizedLicensePlate),
        ) { "License plate filters may contain only letters, numbers, spaces, hyphens, or underscores." }
        val builder = apiUrl(profile, "events", "search").newBuilder()
            .addQueryParameter("search_type", if (eventId.isNotEmpty()) "similarity" else query.scope.apiValue)
            .addQueryParameter("include_thumbnails", "0")
            .addQueryParameter("cameras", query.cameras.sorted().joinToString(","))
            .addQueryParameter("limit", query.limit.coerceIn(1, 100).toString())
        text.takeIf(String::isNotEmpty)?.let { builder.addQueryParameter("query", it) }
        eventId.takeIf(String::isNotEmpty)?.let { builder.addQueryParameter("event_id", it) }
        query.label?.takeIf(String::isNotBlank)?.let { builder.addQueryParameter("labels", it) }
        query.subLabel?.takeIf(String::isNotBlank)?.let { builder.addQueryParameter("sub_labels", it) }
        query.zone?.takeIf(String::isNotBlank)?.let { builder.addQueryParameter("zones", it) }
        recognizedLicensePlate.takeIf(String::isNotEmpty)?.let {
            builder.addQueryParameter("recognized_license_plate", it)
        }
        query.after?.let { builder.addQueryParameter("after", it.toString()) }
        query.before?.let { builder.addQueryParameter("before", it.toString()) }
        return executeText(profile, Request.Builder().url(builder.build()).get().build())
    }

    override suspend fun setReviewsViewed(
        profile: ConnectionProfile,
        reviewIds: Set<String>,
        reviewed: Boolean,
    ) {
        require(reviewIds.isNotEmpty()) { "At least one Review item is required." }
        require(reviewIds.none(String::isBlank)) { "Review item IDs cannot be blank." }
        val payload = buildString {
            append("{\"ids\":[")
            append(reviewIds.sorted().joinToString(",") { json.encodeToString(it) })
            append("],\"reviewed\":")
            append(reviewed)
            append('}')
        }
        execute(
            profile,
            Request.Builder()
                .url(apiUrl(profile, "reviews", "viewed"))
                .post(oneShotJson(payload))
                .build(),
        )
    }

    override suspend fun getRecordings(
        profile: ConnectionProfile,
        camera: String,
        after: Double,
        before: Double,
    ): String {
        require(before >= after) { "Recording range end must not precede its start." }
        val url = apiUrl(profile, camera, "recordings").newBuilder()
            .addQueryParameter("after", after.toString())
            .addQueryParameter("before", before.toString())
            .build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getRecordingSummary(
        profile: ConnectionProfile,
        camera: String,
        timezone: String,
    ): String {
        require(camera.isNotBlank()) { "Camera is required." }
        val url = apiUrl(profile, camera, "recordings", "summary").newBuilder()
            .addQueryParameter("timezone", timezone)
            .build()
        return executeText(profile, Request.Builder().url(url).get().build())
    }

    override suspend fun getExports(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "exports")))

    override suspend fun startRecordingExport(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
        name: String,
    ): String = submitRecordingExport(profile, camera, startTime, endTime, name, timeLapse = false)

    override suspend fun startTimeLapseExport(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
        name: String,
    ): String = submitRecordingExport(profile, camera, startTime, endTime, name, timeLapse = true)

    private suspend fun submitRecordingExport(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
        name: String,
        timeLapse: Boolean,
        preset: app.opah.tv.data.NamedExportPreset? = null,
    ): String {
        require(camera.isNotBlank()) { "Camera is required." }
        require(endTime > startTime) { "Recording end must follow its start." }
        require(name.isNotBlank() && name.length <= 256) { "Clip name is invalid." }
        val custom = timeLapse || preset != null
        val payload = buildJsonObject {
            if (!custom) put("playback", "realtime")
            put("source", "recordings")
            put("name", name)
            if (preset != null) {
                put("ffmpeg_input_args", preset.inputArgs)
                put("ffmpeg_output_args", preset.outputArgs)
                put("cpu_fallback", true)
            }
        }
        return executeText(
            profile,
            Request.Builder()
                .url(
                    apiUrl(
                        profile,
                        "export",
                        *if (custom) arrayOf("custom") else emptyArray(),
                        camera,
                        "start",
                        startTime.coerceAtLeast(0.0).toString(),
                        "end",
                        endTime.toString(),
                    ),
                )
                .post(oneShotJson(payload.toString()))
                .build(),
        )
    }

    override suspend fun startPresetExport(profile: ConnectionProfile, camera: String, start: Double, end: Double,
        name: String, preset: app.opah.tv.data.NamedExportPreset): String =
        submitRecordingExport(profile, camera, start, end, name, timeLapse = false, preset = preset)

    override suspend fun deleteExport(profile: ConnectionProfile, exportId: String) {
        require(exportId.isNotBlank()) { "Saved recording is required." }
        executeText(
            profile,
            Request.Builder()
                .url(apiUrl(profile, "export", exportId))
                .delete(oneShotBody())
                .build(),
        )
    }

    override suspend fun deleteExports(profile: ConnectionProfile, exportIds: Set<String>) {
        require(exportIds.isNotEmpty() && exportIds.none(String::isBlank)) { "Saved recording is required." }
        val payload = "{\"ids\":${json.encodeToString(exportIds.toList())}}"
        executeText(
            profile,
            Request.Builder()
                .url(apiUrl(profile, "exports", "delete"))
                .post(oneShotJson(payload))
                .build(),
        )
    }

    override suspend fun getProfiles(profile: ConnectionProfile): String =
        executeText(profile,freshGet(apiUrl(profile,"profiles")))

    override suspend fun getActiveProfile(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "profile", "active")))

    override suspend fun setActiveProfile(profile: ConnectionProfile, profileName: String?): String {
        val value = profileName?.trim()?.takeIf(String::isNotEmpty) ?: "none"
        require(value.length <= 100) { "Mode name is too long." }
        return putJson(profile, arrayOf("camera", "*", "set", "profile"), """{"value":${json.encodeToString(value)}}""")
    }

    override suspend fun startMotionSearch(
        profile: ConnectionProfile,
        request: MotionSearchRequest,
    ): String {
        val points = request.polygon.joinToString(separator = ",", prefix = "[", postfix = "]") { point ->
            "[${point.x},${point.y}]"
        }
        val payload = """{"start_time":${request.startTime},"end_time":${request.endTime},"polygon_points":$points,"threshold":${request.threshold},"min_area":${request.minimumAreaPercent},"parallel":${request.parallel},"max_results":${request.maximumResults}}"""
        return postJson(profile, arrayOf(request.camera, "search", "motion"), payload)
    }

    override suspend fun getMotionSearch(
        profile: ConnectionProfile,
        camera: String,
        jobId: String,
    ): String {
        requireIdentifier(camera, "Camera")
        requireIdentifier(jobId, "Motion Search job")
        return getJson(profile, camera, "search", "motion", jobId)
    }

    override suspend fun cancelMotionSearch(
        profile: ConnectionProfile,
        camera: String,
        jobId: String,
    ): String {
        requireIdentifier(camera, "Camera")
        requireIdentifier(jobId, "Motion Search job")
        return postJson(profile, arrayOf(camera, "search", "motion", jobId, "cancel"), "{}")
    }

    override suspend fun startOnDemandRecording(
        profile: ConnectionProfile,
        camera: String,
        durationSeconds: Int?,
    ): String {
        requireIdentifier(camera, "Camera")
        require(durationSeconds == null || durationSeconds in 1..86_400) { "Recording duration is invalid." }
        val duration = durationSeconds?.toString() ?: "null"
        return postJson(
            profile,
            arrayOf("events", camera, "on_demand", "create"),
            """{"include_recording":true,"duration":$duration}""",
        )
    }

    override suspend fun stopOnDemandRecording(profile: ConnectionProfile, eventId: String): String {
        requireIdentifier(eventId, "Recording event")
        return putJson(profile, arrayOf("events", eventId, "end"), "{}")
    }

    override suspend fun startBatchExport(
        profile: ConnectionProfile,
        request: BatchExportRequest,
    ): String {
        val items = request.items.joinToString(separator = ",", prefix = "[", postfix = "]") { item ->
            buildString {
                append("{\"camera\":")
                append(json.encodeToString(item.camera))
                append(",\"start_time\":${item.startTime},\"end_time\":${item.endTime}")
                item.friendlyName?.let { append(",\"friendly_name\":${json.encodeToString(it)}") }
                item.clientItemId?.let { append(",\"client_item_id\":${json.encodeToString(it)}") }
                append('}')
            }
        }
        val payload = buildString {
            append("{\"items\":$items")
            request.existingIncidentId?.let { append(",\"export_case_id\":${json.encodeToString(it)}") }
            request.newIncidentName?.let { append(",\"new_case_name\":${json.encodeToString(it)}") }
            request.newIncidentDescription?.let {
                append(",\"new_case_description\":${json.encodeToString(it)}")
            }
            append('}')
        }
        return postJson(profile, arrayOf("exports", "batch"), payload)
    }

    override suspend fun getActiveExportJobs(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "jobs", "export")))

    override suspend fun getExportJob(profile: ConnectionProfile, exportId: String): String {
        requireIdentifier(exportId, "Clip job")
        return executeText(profile, freshGet(apiUrl(profile, "jobs", "export", exportId)))
    }

    override suspend fun getIncidents(profile: ConnectionProfile): String = executeText(profile, freshGet(apiUrl(profile, "cases")))

    override suspend fun createClassifier(profile: ConnectionProfile, name: String, definition: JsonObject): String {
        require(app.opah.tv.data.newCameraId(name))
        val custom = buildJsonObject { put(name, definition) }
        val fields = buildJsonObject { put("classification", buildJsonObject { put("custom", custom) }) }
        val body = buildJsonObject {
            put("requires_restart", 0)
            put("update_topic", "config/classification/custom/$name")
            put("config_data", fields)
        }
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "config", "set"))
            .put(oneShotJson(body.toString())).build())
    }

    override suspend fun collectClassifierExamples(profile: ConnectionProfile, kind: String, fields: JsonObject): String {
        require(kind == "state" || kind == "object")
        val url = apiUrl(profile, "classification", "generate_examples", kind)
        return executeAccountWrite(profile, Request.Builder().url(url).post(oneShotJson(fields.toString())).build())
    }

    override suspend fun getClassifierDataset(profile: ConnectionProfile, model: String, candidates: Boolean): String {
        require(app.opah.tv.data.validFaceFolder(model))
        return executeText(profile, freshGet(apiUrl(profile, "classification", model, if (candidates) "train" else "dataset")))
    }

    override suspend fun getClassifierPicture(profile: ConnectionProfile, model: String, category: String?, file: String): ByteArray {
        require(app.opah.tv.data.validFaceFolder(model) && app.opah.tv.data.validFaceFile(file))
        require(category == null || app.opah.tv.data.validFaceFolder(category))
        val url = if (category == null) rootUrl(profile, "clips", model, "train", file)
            else rootUrl(profile, "clips", model, "dataset", category, file)
        return (proxy(profile)?.first ?: httpClient).newCall(freshGet(url)).awaitCameraImageBytes(4 * 1024 * 1024)
    }

    override suspend fun labelClassifierPicture(profile: ConnectionProfile, model: String, category: String?, file: String, label: String): String {
        require(app.opah.tv.data.validFaceFolder(model) && app.opah.tv.data.validFaceFile(file) && app.opah.tv.data.validFaceFolder(label))
        require(category == null || app.opah.tv.data.validFaceFolder(category) && category != label)
        val url = if (category == null) apiUrl(profile, "classification", model, "dataset", "categorize")
            else apiUrl(profile, "classification", model, "dataset", category, "reclassify")
        val fields = if (category == null) mapOf("training_file" to JsonPrimitive(file), "category" to JsonPrimitive(label))
            else mapOf("id" to JsonPrimitive(file), "new_category" to JsonPrimitive(label))
        return executeText(profile, Request.Builder().url(url).post(oneShotJson(JsonObject(fields).toString())).build())
    }

    override suspend fun startClassifierTraining(profile: ConnectionProfile, model: String): String {
        require(app.opah.tv.data.validFaceFolder(model))
        return executeText(profile, Request.Builder().url(apiUrl(profile, "classification", model, "train"))
            .post(oneShotJson("{}")).build())
    }

    override suspend fun getClassifierWorkerState(profile: ConnectionProfile, model: String): String? {
        require(app.opah.tv.data.validFaceFolder(model))
        return readClassifierWorkerState(proxy(profile)?.first ?: httpClient, profile, model)
    }

    override suspend fun getFaces(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "faces")))

    override suspend fun getFaceImage(profile: ConnectionProfile, folder: String, file: String): ByteArray {
        require(app.opah.tv.data.validFaceFolder(folder) && app.opah.tv.data.validFaceFile(file))
        val url = rootUrl(profile, "clips", "faces", folder, file)
        return (proxy(profile)?.first ?: httpClient).newCall(freshGet(url)).awaitCameraImageBytes(4 * 1024 * 1024)
    }

    override suspend fun updateFaceSample(profile: ConnectionProfile, folder: String, file: String, destination: String?): String {
        require(app.opah.tv.data.validFaceFolder(folder) && app.opah.tv.data.validFaceFile(file))
        if (destination != null) require(app.opah.tv.data.validFaceFolder(destination) && destination != "train" && destination != folder)
        val url = when {
            destination == null -> apiUrl(profile, "faces", folder, "delete")
            folder == "train" -> apiUrl(profile, "faces", "train", destination, "classify")
            else -> apiUrl(profile, "faces", folder, "reclassify")
        }
        val image = JsonPrimitive(file)
        val payload = when {
            destination == null -> JsonObject(mapOf("ids" to JsonArray(listOf(image))))
            folder == "train" -> JsonObject(mapOf("training_file" to image))
            else -> JsonObject(mapOf("id" to image, "new_name" to JsonPrimitive(destination)))
        }
        return executeText(profile, Request.Builder().url(url).post(oneShotJson(payload.toString())).build())
    }

    override suspend fun reprocessFaceSample(profile: ConnectionProfile, file: String): String {
        require(app.opah.tv.data.validFaceFile(file))
        val body = JsonObject(mapOf("training_file" to JsonPrimitive(file)))
        return executeText(profile, Request.Builder().url(apiUrl(profile, "faces", "reprocess"))
            .post(oneShotJson(body.toString())).build(), acceptedStatus = 400)
    }

    override suspend fun getCurrentMediaScan(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "media", "sync", "current")))

    override suspend fun getSavedConfiguration(profile: ConnectionProfile): String = withContext(Dispatchers.IO) {
        require(!profile.withoutSignIn)
        val client = (proxy(profile)?.first ?: httpClient).newBuilder().followRedirects(false).followSslRedirects(false).build()
        client.newCall(freshGet(apiUrl(profile, "config", "raw"))).execute().use { response ->
            if (!response.isSuccessful) throwStatus(response.code)
            val source = response.body.source()
            check(!source.request(2_097_153)) { "Configuration is too large for this TV" }
            source.readUtf8()
        }
    }

    override suspend fun setConfigurationFields(profile: ConnectionProfile, data: JsonObject): String {
        val payload = buildJsonObject { put("requires_restart", 1); put("config_data", data) }
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "config", "set"))
            .put(oneShotJson(payload.toString())).build())
    }

    override suspend fun getAccountConfiguration(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "config")))

    override suspend fun writeModeDefinition(profile: ConnectionProfile, fields: JsonObject): String {
        val body = buildJsonObject { put("requires_restart",0); put("config_data",fields) }
        return executeAccountWrite(profile,Request.Builder().url(apiUrl(profile,"config","set")).put(oneShotJson(body.toString())).build())
    }

    override suspend fun writeCameraMotionMask(profile: ConnectionProfile, camera: String, id: String, mask: kotlinx.serialization.json.JsonElement): String =
        writeCameraArea(profile,camera,app.opah.tv.data.CameraMaskTarget.Motion.path,id,mask)

    override suspend fun writeCameraObjectMask(profile: ConnectionProfile, camera: String, label: String?, id: String, mask: kotlinx.serialization.json.JsonElement): String =
        writeCameraArea(profile,camera,app.opah.tv.data.CameraMaskTarget.Objects(label).path,id,mask)

    override suspend fun writeCameraZone(profile: ConnectionProfile, camera: String, id: String, fields: kotlinx.serialization.json.JsonElement): String =
        writeCameraArea(profile,camera,listOf("zones"),id,fields)

    private suspend fun writeCameraArea(profile: ConnectionProfile, camera: String, path: List<String>,
        id: String, fields: kotlinx.serialization.json.JsonElement): String {
        require(app.opah.tv.data.editableConfigCamera(camera) && app.opah.tv.data.editableConfigCamera(id))
        val area = buildJsonObject { put(id, fields) }
        val cameraConfig = path.foldRight(area) { key, nested -> buildJsonObject { put(key,nested) } }
        val cameras = buildJsonObject { put(camera, cameraConfig) }
        val body = buildJsonObject {
            put("requires_restart", 0)
            put("update_topic", "config/cameras/$camera/" + path.first())
            put("config_data", buildJsonObject { put("cameras", cameras) })
        }
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "config", "set"))
            .put(oneShotJson(body.toString())).build())
    }

    override suspend fun setCameraRole(profile: ConnectionProfile, name: String, cameras: Set<String>?): String {
        require(app.opah.tv.data.editableCameraRole(name) && (cameras == null || cameras.isNotEmpty() && cameras.all { app.opah.tv.data.cameraForRole(it) }))
        val roles = buildJsonObject { put(name,cameras?.let { buildJsonArray { it.sorted().forEach { camera -> add(JsonPrimitive(camera)) } } }
            ?: kotlinx.serialization.json.JsonNull) }
        val body = buildJsonObject {
            put("requires_restart",0)
            put("update_topic","config/auth")
            put("config_data",buildJsonObject { put("auth",buildJsonObject { put("roles",roles) }) })
        }
        return executeAccountWrite(profile,Request.Builder().url(apiUrl(profile,"config","set")).put(oneShotJson(body.toString())).build())
    }

    override suspend fun getSemanticTriggerNames(profile: ConnectionProfile, camera: String): Set<String> {
        requireIdentifier(camera, "Trigger camera")
        val request = freshGet(apiUrl(profile, "triggers", "status", camera))
        val body = json.parseToJsonElement(executeText(profile, request, acceptedStatus = 404)).jsonObject
        if (body["success"]?.jsonPrimitive?.booleanOrNull == false &&
            body["message"]?.jsonPrimitive?.contentOrNull == "No triggers found for camera $camera") return emptySet()
        check(body["success"]?.jsonPrimitive?.booleanOrNull == true)
        return body.getValue("triggers").jsonObject.keys
    }

    override suspend fun createSemanticReference(profile: ConnectionProfile, camera: String, id: String, seed: JsonObject): String {
        require(app.opah.tv.data.editableConfigCamera(camera) && app.opah.tv.data.editableTriggerId(id))
        val url = apiUrl(profile, "trigger", "embedding").newBuilder()
            .addQueryParameter("camera_name", camera).addQueryParameter("name", id).build()
        return executeAccountWrite(profile, Request.Builder().url(url).post(oneShotJson(seed.toString())).build())
    }

    override suspend fun removeSemanticReference(profile: ConnectionProfile, camera: String, id: String): String {
        require(app.opah.tv.data.editableConfigCamera(camera) && app.opah.tv.data.editableTriggerId(id))
        val url = apiUrl(profile, "trigger", "embedding", camera, id)
        return executeAccountWrite(profile, Request.Builder().url(url).delete(oneShotJson("{}")).build())
    }

    override suspend fun updateSemanticReference(profile: ConnectionProfile, camera: String, id: String, seed: JsonObject): String {
        require(app.opah.tv.data.editableConfigCamera(camera) && app.opah.tv.data.editableTriggerId(id))
        val url = apiUrl(profile, "trigger", "embedding", camera, id)
        return executeAccountWrite(profile, Request.Builder().url(url).put(oneShotJson(seed.toString())).build())
    }

    override suspend fun removeSemanticRule(profile: ConnectionProfile, camera: String, id: String): String =
        writeSemanticRule(profile, camera, id, kotlinx.serialization.json.JsonNull)

    override suspend fun setSemanticTriggerFields(profile: ConnectionProfile, camera: String, name: String, fields: JsonObject): String =
        writeSemanticRule(profile, camera, name, fields)

    private suspend fun writeSemanticRule(profile: ConnectionProfile, camera: String, name: String, fields: kotlinx.serialization.json.JsonElement): String {
        require(app.opah.tv.data.editableConfigCamera(camera) && app.opah.tv.data.editableTriggerId(name))
        val body = buildJsonObject {
            put("requires_restart", 0)
            put("update_topic", "config/cameras/$camera/semantic_search")
            put("config_data", buildJsonObject { put("cameras", buildJsonObject { put(camera, buildJsonObject {
                put("semantic_search", buildJsonObject { put("triggers", buildJsonObject { put(name, fields) }) })
            }) }) })
        }
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "config", "set"))
            .put(oneShotJson(body.toString())).build())
    }

    override suspend fun submitHistoryFrame(profile: ConnectionProfile, camera: String, epochMillis: Long): String {
        requireIdentifier(camera, "Recording camera")
        require(epochMillis >= 0 && !camera.startsWith(REPLAY_CAMERA_PREFIX))
        val time = java.math.BigDecimal.valueOf(epochMillis, 3).stripTrailingZeros().toPlainString()
        val url = apiUrl(profile, camera, "plus", time)
        return executeText(profile, Request.Builder().url(url).post(oneShotJson("{}")).build())
    }

    override suspend fun getReplayStatus(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "debug_replay", "status")))

    override suspend fun getChatTools(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "chat", "tools")))

    override fun chatLines(profile: ConnectionProfile, payload: String) = callbackFlow<String> {
        require(!profile.withoutSignIn)
        val request = Request.Builder().url(apiUrl(profile, "chat", "completion"))
            .header("Accept", "application/x-ndjson").post(oneShotJson(payload)).build()
        val client = (proxy(profile)?.first ?: httpClient).newBuilder().retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false)
            // Local inference can stay silent for minutes. Closing the chat cancels this call.
            .callTimeout(0, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).build()
        val call = client.newCall(request)
        launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    if (!response.isSuccessful) throwStatus(response.code)
                    check(response.body.contentType()?.subtype == "x-ndjson")
                    app.opah.tv.data.readChatLines(response.body.source()) { trySendBlocking(it).getOrThrow() }
                }
                close()
            } catch (error: Exception) {
                close(error)
            }
        }
        awaitClose { call.cancel() }
    }

    override suspend fun getVisualWatch(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "vlm", "monitor")))

    override suspend fun startVisualWatch(profile: ConnectionProfile, draft: app.opah.tv.data.CameraWatchDraft): String {
        requireIdentifier(draft.camera, "Watch camera")
        val body = buildJsonObject {
            put("camera", draft.camera)
            put("condition", draft.condition)
            put("max_duration_minutes", draft.minutes)
            put("labels", json.encodeToJsonElement(draft.labels))
            put("zones", json.encodeToJsonElement(draft.zones))
        }
        return executeText(profile, Request.Builder().url(apiUrl(profile, "vlm", "monitor")).post(oneShotJson(body.toString())).build())
    }

    override suspend fun stopVisualWatch(profile: ConnectionProfile): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "vlm", "monitor")).delete(oneShotJson("{}")).build())

    override suspend fun getHistoryTracking(profile: ConnectionProfile, camera: String, from: Double, until: Double): String {
        requireIdentifier(camera, "Tracking camera")
        require(camera != "all" && ',' !in camera && from.isFinite() && until.isFinite() && from < until)
        val url = apiUrl(profile, "timeline", "hourly").newBuilder().addQueryParameter("cameras", camera)
            .addQueryParameter("after", Math.nextDown(from).toString()).addQueryParameter("before", Math.nextUp(until).toString())
            .addQueryParameter("timezone", "utc").addQueryParameter("limit", (app.opah.tv.data.MAX_TRACKING_MOMENTS + 1).toString()).build()
        return executeText(profile, freshGet(url))
    }

    override suspend fun startRecordingReplay(profile: ConnectionProfile, camera: String, start: Long, end: Long): String {
        requireIdentifier(camera, "Replay source")
        require(start >= 0 && end > start)
        val body = buildJsonObject { put("camera", camera); put("start_time", start); put("end_time", end) }
        return replayRequest(profile, "start", body.toString())
    }

    override suspend fun startClipReplay(profile: ConnectionProfile, clipId: String): String {
        requireIdentifier(clipId, "Saved clip")
        return replayRequest(profile, "start_from_export", json.encodeToString(mapOf("export_id" to clipId)))
    }

    override suspend fun stopReplay(profile: ConnectionProfile): String = replayRequest(profile, "stop", "{}")

    private suspend fun replayRequest(profile: ConnectionProfile, operation: String, body: String): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, "debug_replay", operation)).post(oneShotJson(body)).build())

    override suspend fun getReplayFrame(profile: ConnectionProfile, camera: String, overlays: Set<ReplayOverlay>): ByteArray {
        requireIdentifier(camera, "Replay camera")
        require(camera.startsWith(REPLAY_CAMERA_PREFIX))
        val url = apiUrl(profile, camera, "latest.jpg").newBuilder().addQueryParameter("height", "360")
        for (overlay in ReplayOverlay.entries) url.addQueryParameter(overlay.parameter, if (overlay in overlays) "1" else "0")
        return (proxy(profile)?.first ?: httpClient).newCall(freshGet(url.build())).awaitCameraImageBytes(2 * 1024 * 1024)
    }

    override suspend fun getLocalAccounts(profile: ConnectionProfile): String =
        executeText(profile, freshGet(apiUrl(profile, "users")))

    override suspend fun createLocalAccount(profile: ConnectionProfile, username: String, password: String, role: String): String {
        requireIdentifier(username, "Local account")
        val data = oneShotJson(json.encodeToString(mapOf("username" to username, "password" to password, "role" to role)))
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "users")).post(data).build())
    }

    override suspend fun setLocalPassword(profile: ConnectionProfile, username: String, password: String): String {
        requireIdentifier(username, "Local account")
        val data = oneShotJson(json.encodeToString(mapOf("password" to password)))
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "users", username, "password")).put(data).build())
    }

    override suspend fun removeCameraKeepingExports(profile: ConnectionProfile, camera: String): String {
        require(app.opah.tv.data.editableConfigCamera(camera))
        val url = apiUrl(profile, "cameras", camera).newBuilder().addQueryParameter("delete_exports", "false").build()
        return executeAccountWrite(profile, Request.Builder().url(url).delete(oneShotJson("{}")).build())
    }

    override suspend fun deleteLocalAccount(profile: ConnectionProfile, username: String): String {
        requireIdentifier(username, "Local account")
        require(username != "admin")
        return executeAccountWrite(profile, Request.Builder().url(apiUrl(profile, "users", username)).delete(oneShotJson("{}")).build())
    }

    private suspend fun executeAccountWrite(profile: ConnectionProfile, request: Request): String {
        require(!profile.withoutSignIn)
        val scoped = (proxy(profile)?.first ?: httpClient).newBuilder().followRedirects(false)
            .followSslRedirects(false).retryOnConnectionFailure(false).build()
        return executeText(profile, request, scoped)
    }

    override suspend fun setLocalAccountRole(profile: ConnectionProfile, name: String, role: String): String {
        requireIdentifier(name, "Local account")
        require(name != "admin" && role.isNotBlank())
        val body = json.encodeToString(mapOf("role" to role))
        return executeText(profile, Request.Builder().url(apiUrl(profile, "users", name, "role")).put(oneShotJson(body)).build())
    }

    override suspend fun getMediaScan(profile: ConnectionProfile, id: String): String {
        requireIdentifier(id, "Media check")
        return executeText(profile, freshGet(apiUrl(profile, "media", "sync", "status", id)))
    }

    override suspend fun startMediaScan(profile: ConnectionProfile, categories: Set<app.opah.tv.data.MediaCategory>, dry: Boolean): String {
        require(categories.isNotEmpty())
        val types = json.encodeToString(categories.map { it.key }.sorted())
        val body = "{\"dry_run\":$dry,\"media_types\":$types,\"force\":false,\"verbose\":false}"
        return executeText(profile, Request.Builder().url(apiUrl(profile, "media", "sync")).post(oneShotJson(body)).build())
    }

    override suspend fun createIncident(profile: ConnectionProfile, draft: IncidentDraft): String =
        postJson(profile, arrayOf("cases"), incidentPayload(draft))

    override suspend fun updateIncident(
        profile: ConnectionProfile,
        incidentId: String,
        draft: IncidentDraft,
    ): String {
        requireIdentifier(incidentId, "Incident")
        return patchJson(profile, arrayOf("cases", incidentId), incidentPayload(draft))
    }

    override suspend fun deleteIncident(
        profile: ConnectionProfile,
        incidentId: String,
        deleteClips: Boolean,
    ): String {
        requireIdentifier(incidentId, "Incident")
        val url = apiUrl(profile, "cases", incidentId).newBuilder()
            .addQueryParameter("delete_exports", deleteClips.toString())
            .build()
        return executeText(profile, Request.Builder().url(url).delete(oneShotBody()).build())
    }

    override suspend fun reassignExports(
        profile: ConnectionProfile,
        exportIds: Set<String>,
        incidentId: String?,
    ): String {
        require(exportIds.isNotEmpty() && exportIds.none(String::isBlank)) { "At least one Clip is required." }
        val ids = json.encodeToString(exportIds.sorted())
        val target = incidentId?.let { json.encodeToString(it) } ?: "null"
        return postJson(profile, arrayOf("exports", "reassign"), """{"ids":$ids,"export_case_id":$target}""")
    }

    override suspend fun renameExport(
        profile: ConnectionProfile,
        exportId: String,
        name: String,
    ): String {
        requireIdentifier(exportId, "Clip")
        require(name.isNotBlank() && name.length <= 256) { "Clip name is invalid." }
        return patchJson(
            profile,
            arrayOf("export", exportId, "rename"),
            """{"name":${json.encodeToString(name.trim())}}""",
        )
    }

    override fun reviewPlaybackUrl(profile: ConnectionProfile, item: ReviewItem): String {
        val start = (item.startTime - REVIEW_PADDING_SECONDS).coerceAtLeast(0.0)
        val end = (item.endTime ?: (System.currentTimeMillis() / 1000.0)) + REVIEW_PADDING_SECONDS
        return recordingPlaybackUrl(profile, item.camera, start, end)
    }

    override fun recordingPlaybackUrl(
        profile: ConnectionProfile,
        camera: String,
        startTime: Double,
        endTime: Double,
    ): String {
        require(camera.isNotBlank()) { "Camera is required." }
        require(endTime > startTime) { "Recording end must follow its start." }
        return rootUrl(
            profile,
            "vod",
            camera,
            "start",
            startTime.coerceAtLeast(0.0).toString(),
            "end",
            endTime.toString(),
            "master.m3u8",
        ).toString()
    }

    override fun exportPlaybackUrl(
        profile: ConnectionProfile,
        export: RecordingExport,
    ): String? {
        if (export.inProgress) return null
        val relative = export.videoPath.removePrefix(EXPORT_MEDIA_PREFIX)
        if (relative == export.videoPath || relative.isBlank()) return null
        val segments = relative.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." || '\\' in it }) return null
        return rootUrl(profile, "exports", *segments.toTypedArray()).toString()
    }

    private suspend fun getProfile(profile: ConnectionProfile): FrigateUserProfile {
        val raw = executeText(
            profile,
            freshGet(apiUrl(profile, "profile")),
            client = if (profile.withoutSignIn && profile.proxyId == null) noSignInClient else null,
        )
        val obj = json.parseToJsonElement(raw) as? JsonObject
            ?: throw OpahException(
                OpahFailure(
                    OpahErrorCode.INVALID_RESPONSE,
                    "Frigate returned an invalid profile response.",
                    RecoveryAction.RETRY,
                    retryable = true,
                ),
            )
        val username = obj["username"]?.jsonPrimitive?.contentOrNull ?: profile.username
        val role = obj["role"]?.jsonPrimitive?.contentOrNull ?: "viewer"
        if (profile.proxyId != null && (username.isBlank() || username.equals("anonymous", ignoreCase = true) ||
                obj["username"] == null || obj["role"] == null || obj["allowed_cameras"] !is JsonArray)) {
            throw AuthenticationExpiredException("The proxy did not provide an authenticated Frigate account")
        }
        val allowed = (obj["allowed_cameras"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?.toSet()
            ?: emptySet()
        // Frigate adds its temporary detector camera to /profile while a replay is live.
        // It is accessible only through Debug Replay, under the original camera's local policy.
        val cameras = if (allowed.any { it.startsWith(REPLAY_CAMERA_PREFIX) } &&
            FrigateVersionPolicy().evaluate(getVersion(profile)).apiGeneration != FrigateApiGeneration.V0_17) {
            allowed.filterNotTo(linkedSetOf()) { it.startsWith(REPLAY_CAMERA_PREFIX) }
        } else allowed
        return FrigateUserProfile(username, role, cameras)
    }

    private suspend fun getJson(profile: ConnectionProfile, vararg segments: String): String =
        executeText(profile, Request.Builder().url(apiUrl(profile, *segments)).get().build())

    private fun oneShotJson(payload: String) = oneShotBody(payload.toByteArray(), JSON_MEDIA_TYPE)

    private fun oneShotBody(bytes: ByteArray = byteArrayOf(), mediaType: MediaType? = null) = object : RequestBody() {
        override fun contentType() = mediaType
        override fun contentLength() = bytes.size.toLong()
        override fun isOneShot() = true
        override fun writeTo(sink: okio.BufferedSink) { sink.write(bytes) }
    }

    private suspend fun postJson(
        profile: ConnectionProfile,
        segments: Array<String>,
        payload: String,
    ): String = executeText(
        profile,
        Request.Builder()
            .url(apiUrl(profile, *segments))
            .post(oneShotJson(payload))
            .build(),
    )

    private suspend fun putJson(
        profile: ConnectionProfile,
        segments: Array<String>,
        payload: String,
    ): String = executeText(
        profile,
        Request.Builder()
            .url(apiUrl(profile, *segments))
            .put(oneShotJson(payload))
            .build(),
    )

    private suspend fun patchJson(
        profile: ConnectionProfile,
        segments: Array<String>,
        payload: String,
    ): String = executeText(
        profile,
        Request.Builder()
            .url(apiUrl(profile, *segments))
            .patch(oneShotJson(payload))
            .build(),
    )

    private fun incidentPayload(draft: IncidentDraft): String = buildString {
        append("{\"name\":${json.encodeToString(draft.name.trim())}")
        draft.description?.let { append(",\"description\":${json.encodeToString(it)}") }
        append('}')
    }

    private fun requireIdentifier(value: String, label: String) {
        require(value.isNotBlank() && value.length <= 256 && '/' !in value && '\\' !in value) {
            "$label is invalid"
        }
    }

    private suspend fun executeText(profile: ConnectionProfile, request: Request, client: OkHttpClient? = null, acceptedStatus: Int? = null): String = withContext(Dispatchers.IO) {
        try {
            (client ?: proxy(profile)?.first ?: httpClient).newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != acceptedStatus) throwStatus(response.code)
                response.body.string()
            }
        } catch (error: OpahException) {
            throw error
        } catch (error: Throwable) {
            throw translate(error)
        }
    }

    private suspend fun execute(
        profile: ConnectionProfile,
        request: Request,
        invalidCredentials: Boolean = false,
        acceptedStatusCodes: Set<Int> = emptySet(),
    ) =
        withContext(Dispatchers.IO) {
            try {
                (proxy(profile)?.first ?: httpClient).newCall(request).execute().use { response ->
                    if (!response.isSuccessful && response.code !in acceptedStatusCodes) {
                        throwStatus(response.code, invalidCredentials)
                    }
                }
            } catch (error: OpahException) {
                throw error
            } catch (error: Throwable) {
                throw translate(error)
            }
        }

    private fun throwStatus(code: Int, invalidCredentials: Boolean = false): Nothing {
        if (code == 401 && invalidCredentials) throw InvalidCredentialsException()
        if (code == 401 && !invalidCredentials) throw AuthenticationExpiredException()
        throw OpahException(apiFailureForStatus(code))
    }

    private fun translate(error: Throwable): OpahException = when (error) {
        is SSLPeerUnverifiedException, is SSLHandshakeException -> OpahException(
            OpahFailure(
                OpahErrorCode.TLS_FAILURE,
                "TLS certificate validation failed. Opah does not bypass certificate checks.",
                RecoveryAction.CHECK_SERVER_URL,
                retryable = false,
            ),
            error,
        )
        is UnknownHostException -> OpahException(
            OpahFailure(
                OpahErrorCode.DNS_FAILURE,
                "The Frigate hostname could not be resolved",
                RecoveryAction.CHECK_CONNECTION,
                retryable = true,
            ),
            error,
        )
        is SocketTimeoutException -> OpahException(
            OpahFailure(
                OpahErrorCode.TIMEOUT,
                "The Frigate connection timed out",
                RecoveryAction.RETRY,
                retryable = true,
            ),
            error,
        )
        is ConnectException -> OpahException(
            OpahFailure(
                OpahErrorCode.CONNECTION_REFUSED,
                "The Frigate server refused the connection",
                RecoveryAction.CHECK_CONNECTION,
                retryable = true,
            ),
            error,
        )
        else -> OpahException(
            OpahFailure(
                OpahErrorCode.UNKNOWN,
                "The Frigate request failed",
                RecoveryAction.RETRY,
                retryable = true,
            ),
            error,
        )
    }

    private fun apiUrl(profile: ConnectionProfile, vararg segments: String): HttpUrl =
        profile.apiBaseUrl.toHttpUrl().newBuilder()
            .addPathSegment("api")
            .apply { segments.forEach(::addPathSegment) }
            .build()

    private fun rootUrl(profile: ConnectionProfile, vararg segments: String): HttpUrl =
        profile.apiBaseUrl.toHttpUrl().newBuilder()
            .apply { segments.forEach(::addPathSegment) }
            .build()

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val REVIEW_PADDING_SECONDS = 8.0
        private const val MAX_SEARCH_TEXT_LENGTH = 160
        private const val EXPORT_MEDIA_PREFIX = "/media/frigate/exports/"

        fun defaultClient(cookieJar: CookieJar): OkHttpClient = OkHttpClient.Builder()
            .cookieJar(cookieJar)
            // Keep credentials and cookies on the canonical URL the user entered.
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

internal fun apiFailureForStatus(code: Int): OpahFailure = when (code) {
    400 -> OpahFailure(
        OpahErrorCode.BAD_REQUEST,
        "Frigate could not use that request",
        RecoveryAction.NONE,
        retryable = false,
        httpStatus = code,
    )
    408 -> OpahFailure(
        OpahErrorCode.TIMEOUT,
        "Frigate timed out while processing the request",
        RecoveryAction.RETRY,
        retryable = true,
        httpStatus = code,
    )
    403 -> OpahFailure(
        OpahErrorCode.PERMISSION_DENIED,
        "This Frigate account does not have permission for that operation",
        RecoveryAction.USE_DIFFERENT_ACCOUNT,
        retryable = false,
        httpStatus = code,
    )
    404 -> OpahFailure(
        OpahErrorCode.NOT_FOUND,
        "The requested Frigate endpoint was not found",
        RecoveryAction.CHECK_SERVER_URL,
        retryable = false,
        httpStatus = code,
    )
    409 -> OpahFailure(
        OpahErrorCode.OPERATION_CONFLICT,
        "Frigate could not complete that action in its current state",
        RecoveryAction.RETRY,
        retryable = true,
        httpStatus = code,
    )
    422 -> OpahFailure(
        OpahErrorCode.UNPROCESSABLE_REQUEST,
        "Frigate rejected part of that request",
        RecoveryAction.NONE,
        retryable = false,
        httpStatus = code,
    )
    429 -> OpahFailure(
        OpahErrorCode.RATE_LIMITED,
        "Frigate received too many requests. Wait before trying again.",
        RecoveryAction.RETRY,
        retryable = true,
        httpStatus = code,
    )
    in 300..399 -> OpahFailure(
        OpahErrorCode.REDIRECT_REJECTED,
        "Frigate redirected the API request. Enter the server's canonical base URL.",
        RecoveryAction.CHECK_SERVER_URL,
        retryable = false,
        httpStatus = code,
    )
    in 500..599 -> OpahFailure(
        OpahErrorCode.SERVER_ERROR,
        "Frigate returned a server error ($code)",
        RecoveryAction.RETRY,
        retryable = true,
        httpStatus = code,
    )
    else -> OpahFailure(
        OpahErrorCode.INVALID_RESPONSE,
        "Frigate returned HTTP $code",
        RecoveryAction.RETRY,
        retryable = code >= 500,
        httpStatus = code,
    )
}
