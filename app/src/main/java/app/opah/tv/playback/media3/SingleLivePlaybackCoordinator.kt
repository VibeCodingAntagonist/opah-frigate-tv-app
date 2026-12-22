package app.opah.tv.playback.media3

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.opah.tv.data.model.AudioCodec as DiscoveryAudioCodec
import app.opah.tv.data.model.Camera
import app.opah.tv.data.model.ConnectionProfile
import app.opah.tv.data.model.DeviceDiagnostics
import app.opah.tv.data.model.DiscoverySnapshot
import app.opah.tv.data.model.FrigateUserProfile
import app.opah.tv.data.model.LiveStreamOption
import app.opah.tv.data.model.VideoCodec as DiscoveryVideoCodec
import app.opah.tv.data.compatibilityIdentityComponents
import app.opah.tv.device.AndroidPlaybackResourceCapacityAdapter
import app.opah.tv.playback.compatibility.AudioCodec
import app.opah.tv.playback.compatibility.AudioMode
import app.opah.tv.playback.compatibility.AuthorizingPlaybackRouteGateway
import app.opah.tv.playback.compatibility.CompatibilityIdentityDomain
import app.opah.tv.playback.compatibility.CompatibilityIdentityFactory
import app.opah.tv.playback.compatibility.CompatibilityIdentityKey
import app.opah.tv.playback.compatibility.CurrentPlaybackAccess
import app.opah.tv.playback.compatibility.DecoderMode
import app.opah.tv.playback.compatibility.KnownPlaybackSource
import app.opah.tv.playback.compatibility.MonotonicCoroutinePlaybackDeadlineScheduler
import app.opah.tv.playback.compatibility.PlaybackAccessGuard
import app.opah.tv.playback.compatibility.PlaybackAttemptBudget
import app.opah.tv.playback.compatibility.PlaybackCameraAuthorization
import app.opah.tv.playback.compatibility.PlaybackCandidatePlanner
import app.opah.tv.playback.compatibility.PlaybackCandidate
import app.opah.tv.playback.compatibility.CandidateOrigin
import app.opah.tv.playback.compatibility.PlaybackCompatibilityContext
import app.opah.tv.playback.compatibility.PlaybackCompatibilityIdentity
import app.opah.tv.playback.compatibility.PlaybackCompatibilitySessionRunner
import app.opah.tv.playback.compatibility.PlaybackCompatibilitySessionSnapshot
import app.opah.tv.playback.compatibility.PlaybackCompatibilityState
import app.opah.tv.playback.compatibility.PlaybackElapsedRealtimeClock
import app.opah.tv.playback.compatibility.PlaybackMediaMetadata
import app.opah.tv.playback.compatibility.PlaybackPurpose
import app.opah.tv.playback.compatibility.PlaybackResourceLeaseCoordinator
import app.opah.tv.playback.compatibility.PlaybackResourcePolicy
import app.opah.tv.playback.compatibility.PlaybackRouteId
import app.opah.tv.playback.compatibility.PlaybackRouteLookup
import app.opah.tv.playback.compatibility.PlaybackSessionId
import app.opah.tv.playback.compatibility.PlaybackStrategyPersistenceCoordinator
import app.opah.tv.playback.compatibility.PlaybackStreamId
import app.opah.tv.playback.compatibility.ProcessPlaybackCleanupOwner
import app.opah.tv.playback.compatibility.ProcessPlaybackSnapshotCleanupOwner
import app.opah.tv.playback.compatibility.TransportMode
import app.opah.tv.playback.compatibility.StoredPlaybackStrategy
import app.opah.tv.playback.compatibility.VerifiedPlaybackStrategyStore
import app.opah.tv.playback.compatibility.VideoCodec
import java.net.URI
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/** Opaque UI/navigation capability for one already-authorized single-camera live request. */
@JvmInline
internal value class SingleLivePlaybackRequestId(val value: String) {
    init {
        require(REQUEST_ID_PATTERN.matches(value))
    }
}

/**
 * Process composition for the first production compatibility-engine path.
 *
 * The coordinator retains validated profile and route material behind an opaque request ID. The
 * UI receives neither an RTSP URI nor a host. Only one session may own the process Media3 player,
 * route snapshot, and output slot at a time.
 */
internal class SingleLivePlaybackCoordinator(
    context: Context,
    private val processScope: CoroutineScope,
    private val identityFactory: CompatibilityIdentityFactory,
    private val strategyStore: VerifiedPlaybackStrategyStore,
    private val persistence: PlaybackStrategyPersistenceCoordinator,
    private val authenticatedClient: okhttp3.OkHttpClient,
    capacityAdapter: AndroidPlaybackResourceCapacityAdapter =
        AndroidPlaybackResourceCapacityAdapter(),
    private val clock: PlaybackElapsedRealtimeClock =
        PlaybackElapsedRealtimeClock(SystemClock::elapsedRealtime),
    private val videoOutputs: Media3VideoOutputRegistry =
        ProcessMedia3VideoOutputRegistry.instance,
) {
    private val applicationContext = context.applicationContext
    private val requestLock = Any()
    private val requests = LinkedHashMap<SingleLivePlaybackRequestId, PreparedRequest>()
    private val revision = AtomicLong(0L)
    private val revocationEpoch = AtomicLong(0L)
    private val routeSource = ActiveSingleLiveRouteSnapshotSource()
    private val routeGateway = RevisionBoundRtspRouteGateway(routeSource)
    private val activeAlternative = AtomicReference<ActiveAlternative?>(null)
    private val backend = Media3PlaybackAttemptBackend(
        context = applicationContext,
        tokenRedeemer = routeGateway,
        videoOutputs = videoOutputs,
        authenticatedClient = authenticatedClient,
        automaticAlternativeEnabled = { activeAlternative.get()?.enabled?.invoke() == true },
        prepareAlternative = { attempt -> activeAlternative.get()?.prepare(attempt) },
    )
    private val resourceLeases = PlaybackResourceLeaseCoordinator(
        capacity = capacityAdapter.currentCapacity(),
    )
    private val deadlines = MonotonicCoroutinePlaybackDeadlineScheduler(
        schedulerScope = processScope,
        clock = clock,
    )
    private val cleanupOwner = ProcessPlaybackCleanupOwner(
        backend = backend,
        resourceLeases = resourceLeases,
        processScope = processScope,
        clock = clock,
    )
    private val snapshotCleanupOwner = ProcessPlaybackSnapshotCleanupOwner(
        backend = backend,
        processScope = processScope,
        clock = clock,
    )
    private val sessionMutex = Mutex()
    private val fallbackHistory = SingleLiveFallbackHistory()
    @Volatile
    private var activeSession: SingleLivePlaybackSession? = null

    fun prepare(
        profile: ConnectionProfile,
        snapshot: DiscoverySnapshot,
        camera: Camera,
        preferredStreamName: String,
        device: DeviceDiagnostics,
        preferRtpTcp: Boolean,
        useSavedStrategyFirst: Boolean = true,
        purpose: PlaybackPurpose = PlaybackPurpose.SINGLE_LIVE,
        automaticAlternativeEnabled: () -> Boolean = { false },
        prepareAlternative: (suspend (SingleLivePlaybackRequestId, String) -> app.opah.tv.playback.AuthenticatedHttpLive?)? = null,
        compatibilityCheck: Boolean = false,
    ): SingleLivePlaybackRequestId {
        require(purpose == PlaybackPurpose.SINGLE_LIVE || purpose == PlaybackPurpose.MONITOR) {
            "This coordinator only accepts single-output live playback purposes"
        }
        require(camera.name in snapshot.user.allowedCameras) { "Camera is not permitted" }
        require(snapshot.cameras.any { it.name == camera.name }) { "Camera is unavailable" }
        require(preferredStreamName.isNotBlank()) { "Live stream is unavailable" }
        require(camera.streams.any { it.streamName == preferredStreamName }) {
            "Live stream is unavailable"
        }
        val currentCamera = snapshot.cameras.first { it.name == camera.name }
        require(camera.streams.all { requested -> currentCamera.streams.any { it.streamName == requested.streamName } }) {
            "Live stream is no longer available"
        }

        val prepared = PreparedRequest(
            revocationEpoch = revocationEpoch.get(),
            profile = profile,
            user = snapshot.user,
            frigateVersion = snapshot.frigateVersion,
            camera = camera.copy(streams = camera.streams.map { requested ->
                currentCamera.streams.first { it.streamName == requested.streamName }
            }),
            preferredStreamName = preferredStreamName,
            device = device,
            preferRtpTcp = preferRtpTcp,
            useSavedStrategyFirst = useSavedStrategyFirst,
            purpose = purpose,
            automaticAlternativeEnabled = automaticAlternativeEnabled,
            prepareAlternative = prepareAlternative,
            compatibilityCheck = compatibilityCheck,
        )
        val id = SingleLivePlaybackRequestId("live-${UUID.randomUUID()}")
        synchronized(requestLock) {
            requests[id] = prepared
            while (requests.size > MAX_PREPARED_REQUESTS) {
                requests.remove(requests.keys.first())
            }
        }
        return id
    }

    suspend fun open(
        requestId: SingleLivePlaybackRequestId,
        output: Media3VideoOutputTarget,
        videoOnly: Boolean,
    ): SingleLivePlaybackSession = sessionMutex.withLock {
        check(activeSession == null) { "Another live camera is still closing" }
        val request = synchronized(requestLock) { requests[requestId] }
            ?: error("This live camera request has expired")
        val materialized = materialize(request, videoOnly)
        val identity = materialized.context.identity
        val temporarySource = if (identity.purpose == PlaybackPurpose.SINGLE_LIVE && !request.compatibilityCheck) {
            fallbackHistory.source(identity, clock.elapsedRealtimeMillis())
        } else null
        val saved = if (request.useSavedStrategyFirst) {
            loadRememberedChoice(identity, materialized.preferredScope)
        } else null
        val explicit = saved?.takeIf { it.record.identity == identity.explicitChoiceIdentity() }
        val context = when {
            request.compatibilityCheck -> materialized.contextFor(identity.explicitChoiceIdentity(), null)
            explicit != null -> materialized.contextFor(explicit.record.identity, explicit.record.sourceScope)
            identity.purpose == PlaybackPurpose.SINGLE_LIVE ->
                materialized.contextFor(identity, materialized.preferredScope)
            else -> materialized.context
        }
        check(request.revocationEpoch == revocationEpoch.get()) {
            "This live camera request has expired"
        }
        val plan = PlaybackCandidatePlanner().plan(context, saved, temporarySource.takeIf { explicit == null })
        check(plan.candidates.isNotEmpty()) { "No compatible live stream is available" }

        val registration = when (val result = videoOutputs.register(output)) {
            is Media3VideoOutputRegistrationResult.Registered -> result.registration
            Media3VideoOutputRegistrationResult.RejectedClaimed ->
                error("Another live camera is still closing")
            Media3VideoOutputRegistrationResult.RejectedGenerationExhausted ->
                error("Live playback needs an app restart")
        }
        val activation = routeSource.activate(materialized.routeSnapshot)
        val sessionId = PlaybackSessionId("single-${UUID.randomUUID()}")
        val runner = PlaybackCompatibilitySessionRunner(
            scope = processScope,
            plan = plan,
            sessionId = sessionId,
            clock = clock,
            routeGateway = AuthorizingPlaybackRouteGateway(routeGateway),
            resourceLeases = resourceLeases,
            backend = backend,
            persistence = persistence,
            deadlines = deadlines,
            cleanupHandoff = cleanupOwner,
            snapshotCleanupHandoff = snapshotCleanupOwner,
        )
        // The runner assigns a fresh run ID. The requested ID is not an execution capability.
        activeAlternative.set(ActiveAlternative.fromRunner(runner, request.automaticAlternativeEnabled,
            { stream -> request.prepareAlternative?.invoke(requestId, stream) }, materialized.streamNames))
        lateinit var session: SingleLivePlaybackSession
        var fallbackObservation: Job? = null
        session = SingleLivePlaybackSession(
            snapshots = runner.snapshots,
            explanationDescriptor = materialized.explanationDescriptor,
            streamNames = materialized.streamNames,
            beginAction = runner::begin,
            revokeAction = {
                runner.accessRevoked(
                    app.opah.tv.playback.compatibility.PlaybackAccessRevocation.SESSION_EXPIRED,
                )
            },
            closeAction = {
                fallbackObservation?.cancel()
                sessionMutex.withLock {
                    if (activeSession !== session) return@withLock
                    try {
                        cleanupExact(runner, registration, activation)
                    } finally {
                        activeSession = null
                    }
                }
            },
        )
        activeSession = session
        try {
            check(request.revocationEpoch == revocationEpoch.get()) {
                "This live camera request has expired"
            }
            session.begin()
            if (context.persistentSourceScope == materialized.preferredScope && explicit == null &&
                plan.candidates.first().sourceScope == materialized.preferredScope) {
                fallbackObservation = processScope.launch {
                    val stable = runner.snapshots.first { snapshot ->
                        snapshot.state is PlaybackCompatibilityState.Verified ||
                            snapshot.state is PlaybackCompatibilityState.UnpersistedLive ||
                            snapshot.state is PlaybackCompatibilityState.Finished
                    }.state
                    synchronized(requestLock) {
                        if (request.revocationEpoch != revocationEpoch.get()) return@synchronized
                        when (stable) {
                            is PlaybackCompatibilityState.Verified -> fallbackHistory.clear(identity)
                            is PlaybackCompatibilityState.UnpersistedLive -> {
                                val candidate = stable.attempt.candidate
                                if (!candidate.alternativeConnection && candidate.sourceScope != materialized.preferredScope) {
                                    fallbackHistory.record(identity, candidate.sourceScope, clock.elapsedRealtimeMillis())
                                } else if (candidate.sourceScope == materialized.preferredScope) fallbackHistory.clear(identity)
                            }
                            else -> Unit
                        }
                    }
                }
            }
            session
        } catch (error: Throwable) {
            try {
                withContext(NonCancellable) {
                    cleanupExact(runner, registration, activation)
                }
            } finally {
                activeSession = null
            }
            throw error
        }
    }

    suspend fun reset(requestId: SingleLivePlaybackRequestId) {
        val request = synchronized(requestLock) { requests[requestId] }
            ?: error("This camera request has expired")
        val identity = materialize(request, videoOnly = false).context.identity
        fallbackHistory.clear(identity)
        strategyStore.reset(identity.explicitChoiceIdentity())
        strategyStore.reset(identity)
    }

    suspend fun loadSavedStrategy(requestId: SingleLivePlaybackRequestId): StoredPlaybackStrategy? {
        val request = synchronized(requestLock) { requests[requestId] }
            ?: error("This camera request has expired")
        val materialized = materialize(request, videoOnly = false)
        return loadRememberedChoice(materialized.context.identity, materialized.preferredScope)
    }

    private suspend fun loadRememberedChoice(
        identity: PlaybackCompatibilityIdentity,
        preferredScope: CompatibilityIdentityKey,
    ): StoredPlaybackStrategy? {
        suspend fun load(key: PlaybackCompatibilityIdentity): StoredPlaybackStrategy? = try {
            strategyStore.load(key)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (identity.purpose == PlaybackPurpose.SINGLE_LIVE) {
            load(identity.explicitChoiceIdentity())?.let { return it }
        }
        // Old records have no provenance. Their transport and decoder can still help
        // when the verified stream matches the current preference.
        return load(identity)?.takeIf {
            identity.purpose != PlaybackPurpose.SINGLE_LIVE || it.record.sourceScope == preferredScope
        }
    }

    private fun PlaybackCompatibilityIdentity.explicitChoiceIdentity() =
        copy(appCompatibilityRevision = EXPLICIT_CHECK_COMPATIBILITY_REVISION)

    /** Immediately removes route/request material, then asynchronously releases any live owner. */
    fun revokeAll() {
        revocationEpoch.updateAndGet { current ->
            check(current != Long.MAX_VALUE) { "Playback revocation epoch is exhausted" }
            current + 1L
        }
        synchronized(requestLock) {
            requests.clear()
            fallbackHistory.clear()
        }
        activeAlternative.set(null)
        routeSource.revokeAll()
        val session = activeSession
        processScope.launch {
            try {
                session?.revokeAccess()
            } finally {
                routeGateway.invalidate()
            }
        }
    }

    private suspend fun cleanupExact(
        runner: PlaybackCompatibilitySessionRunner,
        registration: Media3VideoOutputRegistration,
        activation: RouteSnapshotActivation,
    ) {
        try {
            runner.stop()
        } finally {
            activeAlternative.set(null)
            routeSource.deactivate(activation)
            routeGateway.invalidate()
            check(videoOutputs.unregister(registration)) {
                "Live video output could not be released"
            }
        }
    }

    private fun materialize(
        request: PreparedRequest,
        videoOnly: Boolean,
    ): MaterializedRequest {
        val revisionValue = revision.updateAndGet { current ->
            check(current != Long.MAX_VALUE) { "Live authorization revision is exhausted" }
            current + 1L
        }
        val profileScope = identityFactory.derive(
            CompatibilityIdentityDomain.PROFILE,
            request.profile.compatibilityIdentityComponents(),
        )
        val cameraScope = identityFactory.derive(
            CompatibilityIdentityDomain.CAMERA,
            mapOf("camera" to request.camera.name),
        )
        val authorizationScope = identityFactory.derive(
            CompatibilityIdentityDomain.AUTHORIZATION,
            mapOf(
                "username" to request.user.username,
                "role" to request.user.role,
                "allowed_cameras" to request.user.allowedCameras.sorted().joinToString("\u001f"),
            ),
        )
        val deviceScope = identityFactory.derive(
            CompatibilityIdentityDomain.DEVICE,
            request.device.identityComponents(),
        )
        val serverScope = identityFactory.derive(
            CompatibilityIdentityDomain.SERVER_API,
            mapOf("frigate_version" to request.frigateVersion),
        )
        val orderedOptions = request.camera.streams
            .filter { it.streamName.isNotBlank() }
            .distinctBy(LiveStreamOption::streamName)
            .sortedWith(
                compareBy<LiveStreamOption> { it.streamName != request.preferredStreamName }
                    .thenBy { it.streamName },
            )
            .take(MAX_LIVE_SOURCES)
        val streamConfigurationScope = identityFactory.derive(
            CompatibilityIdentityDomain.STREAM_CONFIGURATION,
            mapOf(
                "camera" to request.camera.name,
                "streams" to orderedOptions.joinToString("\u001e") { it.configurationIdentity() },
            ),
        )
        val resourcePolicy = PlaybackResourcePolicy.defaultFor(request.purpose).copy(
            audioPermitted = !videoOnly,
        )
        val identity = PlaybackCompatibilityIdentity(
            profileScope = profileScope,
            cameraScope = cameraScope,
            authorizationScope = authorizationScope,
            deviceScope = deviceScope,
            osApiLevel = request.device.apiLevel,
            appCompatibilityRevision = SINGLE_LIVE_COMPATIBILITY_REVISION,
            serverApiGeneration = serverScope,
            streamConfigurationRevision = streamConfigurationScope,
            purpose = request.purpose,
            resourceClass = resourcePolicy.resourceClass,
        )
        val guard = PlaybackAccessGuard(
            profileScope = profileScope,
            cameraScope = cameraScope,
            authorizationScope = authorizationScope,
            authorizationRevision = revisionValue,
            privacyRevision = 0L,
        )
        val routes = LinkedHashMap<PlaybackRouteLookup, PrevalidatedRtspUri>()
        val streamNames = LinkedHashMap<PlaybackRouteLookup, String>()
        val sourcePresentations = LinkedHashMap<
            app.opah.tv.playback.compatibility.CompatibilityIdentityKey,
            SingleLiveSourcePresentation,
        >()
        val sources = orderedOptions.mapIndexed { index, option ->
            val sourceScope = identityFactory.derive(
                CompatibilityIdentityDomain.PLAYBACK_SOURCE,
                mapOf(
                    "camera" to request.camera.name,
                    "stream" to option.streamName,
                    "metadata" to option.configurationIdentity(),
                ),
            )
            val routeKey = identityFactory.derive(
                CompatibilityIdentityDomain.PLAYBACK_SOURCE,
                mapOf("kind" to "route", "camera" to request.camera.name, "stream" to option.streamName),
            )
            val streamKey = identityFactory.derive(
                CompatibilityIdentityDomain.PLAYBACK_SOURCE,
                mapOf("kind" to "stream", "camera" to request.camera.name, "stream" to option.streamName),
            )
            val source = KnownPlaybackSource(
                routeId = PlaybackRouteId(routeKey.value),
                streamId = PlaybackStreamId(streamKey.value),
                persistenceScope = sourceScope,
                media = option.toPlaybackMetadata(),
                preferenceRank = index,
                supportedTransports = listOf(TransportMode.DEFAULT, TransportMode.FORCE_RTP_TCP),
                preferredTransport = if (request.preferRtpTcp) {
                    TransportMode.FORCE_RTP_TCP
                } else {
                    TransportMode.DEFAULT
                },
                supportedDecoders = listOf(
                    DecoderMode.PREFER_HARDWARE,
                    DecoderMode.PLATFORM_DEFAULT,
                    DecoderMode.ALLOW_SOFTWARE,
                ),
                available = option.metadata?.available != false,
                automaticAlternativeAllowed = request.purpose == PlaybackPurpose.SINGLE_LIVE &&
                    request.prepareAlternative != null && request.automaticAlternativeEnabled() &&
                    app.opah.tv.playback.supportsAuthorizedHttpsLive(request.frigateVersion) &&
                    app.opah.tv.playback.httpLiveUri(request.profile.apiBaseUrl, option.streamName) != null &&
                    (option.metadata?.videoCodec?.mimeType?.let { mime -> request.device.codecs.any { it.supported && it.mimeType == mime } } != false),
            )
            routes[PlaybackRouteLookup(source.routeId, source.streamId)] =
                request.profile.prevalidatedRtspRoute(option.streamName)
            streamNames[PlaybackRouteLookup(source.routeId, source.streamId)] = option.streamName
            sourcePresentations[source.persistenceScope] = SingleLiveSourcePresentation(
                preferred = index == 0,
                pixels = option.metadata?.let { metadata ->
                    val width = metadata.width ?: return@let null
                    val height = metadata.height ?: return@let null
                    width.toLong() * height.toLong()
                },
            )
            source
        }
        check(sources.isNotEmpty()) { "No configured live stream is available" }
        val currentAccess = CurrentPlaybackAccess(
            guard = guard,
            cameraAuthorization = PlaybackCameraAuthorization.AUTHORIZED,
            authorizedSources = sources,
            authorizedSnapshotRoutes = emptyList(),
        )
        return MaterializedRequest(
            context = PlaybackCompatibilityContext(
                identity = identity,
                knownSources = sources,
                accessGuard = guard,
                resourcePolicy = resourcePolicy,
                budget = PlaybackAttemptBudget(
                    earlyStableVideoProgressMillis = 1_250L.takeIf {
                        request.purpose == PlaybackPurpose.SINGLE_LIVE && !request.compatibilityCheck
                    },
                ),
            ),
            routeSnapshot = TrustedRtspRouteSnapshot(
                currentAccess = currentAccess,
                routes = routes,
            ),
            explanationDescriptor = SingleLiveExplanationDescriptor(
                audioRequested = !videoOnly,
                rtpTcpPreferred = request.preferRtpTcp,
                sources = sourcePresentations,
            ),
            streamNames = streamNames,
            preferredScope = sources.first().persistenceScope,
        )
    }

    private data class PreparedRequest(
        val revocationEpoch: Long,
        val profile: ConnectionProfile,
        val user: FrigateUserProfile,
        val frigateVersion: String,
        val camera: Camera,
        val preferredStreamName: String,
        val device: DeviceDiagnostics,
        val preferRtpTcp: Boolean,
        val useSavedStrategyFirst: Boolean,
        val purpose: PlaybackPurpose,
        val automaticAlternativeEnabled: () -> Boolean,
        val prepareAlternative: (suspend (SingleLivePlaybackRequestId, String) -> app.opah.tv.playback.AuthenticatedHttpLive?)?,
        val compatibilityCheck: Boolean,
    )

    private data class MaterializedRequest(
        val context: PlaybackCompatibilityContext,
        val routeSnapshot: TrustedRtspRouteSnapshot,
        val explanationDescriptor: SingleLiveExplanationDescriptor,
        val streamNames: Map<PlaybackRouteLookup, String>,
        val preferredScope: CompatibilityIdentityKey,
    ) {
        fun contextFor(identity: PlaybackCompatibilityIdentity, persistentSourceScope: CompatibilityIdentityKey?) =
            PlaybackCompatibilityContext(
                identity = identity,
                knownSources = context.knownSources,
                accessGuard = context.accessGuard,
                snapshotRouteId = context.snapshotRouteId,
                budget = context.budget,
                resourcePolicy = context.resourcePolicy,
                persistentSourceScope = persistentSourceScope,
            )
    }

    internal class ActiveAlternative private constructor(private val sessionId: PlaybackSessionId,
        val enabled: () -> Boolean,
        private val prepareRoute: suspend (String) -> app.opah.tv.playback.AuthenticatedHttpLive?,
        private val streamNames: Map<PlaybackRouteLookup, String>) {
        suspend fun prepare(attempt: app.opah.tv.playback.compatibility.AuthorizedPlaybackAttempt): app.opah.tv.playback.AuthenticatedHttpLive? {
            val candidate = attempt.attempt.candidate
            if (attempt.attempt.id.sessionId != sessionId || !candidate.alternativeConnection || !enabled()) return null
            return streamNames[PlaybackRouteLookup(candidate.routeId, candidate.streamId)]?.let { prepareRoute(it) }
        }
        companion object {
            fun fromRunner(runner: PlaybackCompatibilitySessionRunner, enabled: () -> Boolean,
                prepareRoute: suspend (String) -> app.opah.tv.playback.AuthenticatedHttpLive?,
                streamNames: Map<PlaybackRouteLookup, String>): ActiveAlternative = ActiveAlternative(
                    runner.snapshots.value.state.sessionId, enabled, prepareRoute, streamNames.toMap())
        }
    }

    private companion object {
        const val MAX_PREPARED_REQUESTS = 16
        const val MAX_LIVE_SOURCES = 32
        const val SINGLE_LIVE_COMPATIBILITY_REVISION = 2
        const val EXPLICIT_CHECK_COMPATIBILITY_REVISION = 3
    }
}

internal class SingleLivePlaybackSession(
    val snapshots: StateFlow<PlaybackCompatibilitySessionSnapshot>,
    private val explanationDescriptor: SingleLiveExplanationDescriptor,
    private val beginAction: suspend () -> PlaybackCompatibilitySessionSnapshot,
    private val revokeAction: suspend () -> PlaybackCompatibilitySessionSnapshot,
    private val closeAction: suspend () -> Unit,
    private val streamNames: Map<PlaybackRouteLookup, String> = emptyMap(),
) {
    private val closeMutex = Mutex()
    private var begun = false
    private var closed = false

    fun streamName(candidate: PlaybackCandidate): String? =
        streamNames[PlaybackRouteLookup(candidate.routeId, candidate.streamId)]

    suspend fun begin(): PlaybackCompatibilitySessionSnapshot {
        check(!closed) { "Live playback session is closed" }
        check(!begun) { "Live playback session already began" }
        begun = true
        return beginAction()
    }

    fun downgradeNotice(snapshot: PlaybackCompatibilitySessionSnapshot): SingleLiveDowngradeNotice? {
        val candidate = when (val state = snapshot.state) {
            is PlaybackCompatibilityState.Persisting -> state.attempt.candidate
            is app.opah.tv.playback.compatibility.PlaybackCompatibilityState.Verified ->
                state.strategyCandidate()
            is app.opah.tv.playback.compatibility.PlaybackCompatibilityState.UnpersistedLive ->
                state.strategy.candidate
            is app.opah.tv.playback.compatibility.PlaybackCompatibilityState.Finished ->
                when (val result = state.result) {
                    is app.opah.tv.playback.compatibility.PlaybackResult.VerifiedLive ->
                        result.strategy.candidate
                    is app.opah.tv.playback.compatibility.PlaybackResult.UnpersistedLive ->
                        result.candidate
                    else -> null
                }
            else -> null
        }
        return candidate?.let { singleLiveDowngradeNotice(it, explanationDescriptor) }
    }

    suspend fun revokeAccess() = withContext(NonCancellable) {
        revokeAction()
        close()
    }

    suspend fun close() = withContext(NonCancellable) {
        closeMutex.withLock {
            if (closed) return@withLock
            closed = true
            closeAction()
        }
    }
}

private fun app.opah.tv.playback.compatibility.PlaybackCompatibilityState.Verified
    .strategyCandidate(): PlaybackCandidate = result.strategy.candidate

internal data class SingleLiveExplanationDescriptor(
    val audioRequested: Boolean,
    val rtpTcpPreferred: Boolean,
    val sources: Map<
        app.opah.tv.playback.compatibility.CompatibilityIdentityKey,
        SingleLiveSourcePresentation,
    >,
)

internal data class SingleLiveSourcePresentation(
    val preferred: Boolean,
    val pixels: Long?,
)

internal data class SingleLiveDowngradeNotice(
    val audioUnavailable: Boolean,
    val videoMessage: String?,
) {
    fun message(muted: Boolean): String? =
        if (audioUnavailable && !muted) "Camera audio is unavailable" else videoMessage
}

internal fun singleLiveDowngradeNotice(
    candidate: PlaybackCandidate,
    descriptor: SingleLiveExplanationDescriptor,
): SingleLiveDowngradeNotice? {
    // A remembered strategy should normally be quiet after it has already been accepted and saved.
    if (candidate.origin == CandidateOrigin.KNOWN_GOOD) return null
    val audioUnavailable = descriptor.audioRequested &&
        candidate.audioMode == AudioMode.VIDEO_ONLY &&
        candidate.media.audioCodec != null
    val selectedSource = descriptor.sources[candidate.sourceScope]
    val videoMessage = when {
        selectedSource?.preferred == false -> {
            val preferredPixels = descriptor.sources.values.firstOrNull { it.preferred }?.pixels
            if (selectedSource.pixels != null && preferredPixels != null && selectedSource.pixels < preferredPixels) {
                "Using the lower-bandwidth stream on this TV"
            } else {
                "Using another camera stream for more reliable playback"
            }
        }
        !descriptor.rtpTcpPreferred && candidate.transportMode == TransportMode.FORCE_RTP_TCP ->
            "Using RTP over TCP for a more stable connection"
        candidate.decoderMode == DecoderMode.ALLOW_SOFTWARE -> "Using a compatible decoder on this TV"
        else -> null
    }
    if (!audioUnavailable && videoMessage == null) return null
    return SingleLiveDowngradeNotice(audioUnavailable, videoMessage)
}

internal class ActiveSingleLiveRouteSnapshotSource : TrustedRtspRouteSnapshotSource {
    private val active = AtomicReference<ActiveRouteSnapshot?>(null)

    fun activate(snapshot: TrustedRtspRouteSnapshot): RouteSnapshotActivation {
        val activation = RouteSnapshotActivation(UUID.randomUUID())
        active.set(ActiveRouteSnapshot(activation, snapshot))
        return activation
    }

    fun deactivate(activation: RouteSnapshotActivation) {
        while (true) {
            val observed = active.get() ?: return
            if (observed.activation != activation) return
            if (active.compareAndSet(observed, null)) return
        }
    }

    fun revokeAll() {
        active.set(null)
    }

    override suspend fun freshSnapshot(): TrustedRtspRouteSnapshotResult =
        active.get()?.let { TrustedRtspRouteSnapshotResult.Available(it.snapshot) }
            ?: TrustedRtspRouteSnapshotResult.AuthenticationRequired

    private data class ActiveRouteSnapshot(
        val activation: RouteSnapshotActivation,
        val snapshot: TrustedRtspRouteSnapshot,
    )
}

internal data class RouteSnapshotActivation(val id: UUID)

private fun ConnectionProfile.prevalidatedRtspRoute(streamName: String): PrevalidatedRtspUri {
    require(streamName.isNotBlank())
    val apiHost = URI(apiBaseUrl).host ?: error("Frigate URL is invalid")
    val host = rtspHostOverride ?: apiHost
    val route = URI("rtsp", null, host, rtspPort, "/$streamName", null, null)
    return PrevalidatedRtspUri.fromTrustedAdapter(Uri.parse(route.toASCIIString()))
}

private fun DeviceDiagnostics.identityComponents(): Map<String, String> = mapOf(
    "manufacturer" to manufacturer,
    "model" to model,
    "device" to device,
    "android_release" to androidRelease,
    "api_level" to apiLevel.toString(),
    "codec_fingerprint" to codecs
        .sortedBy { it.mimeType }
        .joinToString("\u001e") { codec ->
            listOf(
                codec.mimeType,
                codec.supported.toString(),
                codec.hasHardwareDecoder.toString(),
                codec.decoders.size.toString(),
            ).joinToString("\u001f")
        },
)

private fun LiveStreamOption.configurationIdentity(): String = listOf(
    streamName,
    metadata?.available?.toString().orEmpty(),
    metadata?.videoCodec?.name.orEmpty(),
    metadata?.audioCodec?.name.orEmpty(),
    metadata?.width?.toString().orEmpty(),
    metadata?.height?.toString().orEmpty(),
).joinToString("\u001f")

private fun LiveStreamOption.toPlaybackMetadata(): PlaybackMediaMetadata = PlaybackMediaMetadata(
    videoCodec = when (metadata?.videoCodec) {
        DiscoveryVideoCodec.AVC -> VideoCodec.AVC
        DiscoveryVideoCodec.HEVC -> VideoCodec.HEVC
        DiscoveryVideoCodec.UNKNOWN,
        null,
        -> VideoCodec.UNKNOWN
    },
    audioCodec = when (metadata?.audioCodec) {
        DiscoveryAudioCodec.AAC -> AudioCodec.AAC
        DiscoveryAudioCodec.PCMA -> AudioCodec.PCMA
        DiscoveryAudioCodec.PCMU -> AudioCodec.PCMU
        DiscoveryAudioCodec.OPUS -> AudioCodec.OPUS
        DiscoveryAudioCodec.UNKNOWN -> AudioCodec.UNKNOWN
        DiscoveryAudioCodec.NONE,
        null,
        -> null
    },
    width = metadata?.width,
    height = metadata?.height,
)

private val REQUEST_ID_PATTERN = Regex("live-[0-9a-fA-F-]{36}")
