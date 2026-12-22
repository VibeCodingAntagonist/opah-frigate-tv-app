package app.opah.tv.ui.views

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Parcelable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.opah.tv.BuildConfig
import app.opah.tv.OpahApplication
import app.opah.tv.ui.guestSelection
import app.opah.tv.ui.guestAccountKey
import app.opah.tv.homeassistant.HomeAssistantConnectionPhase
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import app.opah.tv.PictureInPictureRequest
import app.opah.tv.R
import app.opah.tv.data.ConnectionProfileFactory
import app.opah.tv.data.model.Camera
import app.opah.tv.data.model.ThemeColorPolicy
import app.opah.tv.data.model.FrigateFeature
import app.opah.tv.data.model.LiveStreamOption
import app.opah.tv.data.model.FrigateCapabilityAvailability
import app.opah.tv.data.model.ReviewItem
import app.opah.tv.data.model.RecordingExport
import app.opah.tv.data.ReplayOverlay
import app.opah.tv.data.ReplaySource
import app.opah.tv.data.model.StartupTarget
import app.opah.tv.data.model.StartupTargetKind
import app.opah.tv.data.model.StreamPreference
import app.opah.tv.notifications.AlertMode
import app.opah.tv.notifications.AndroidNotificationIdentity
import app.opah.tv.notifications.NotificationPrivacy
import app.opah.tv.notifications.android.TvAlertOverlayHorizontalPosition
import app.opah.tv.notifications.android.TvAlertOverlayImageSize
import app.opah.tv.notifications.android.TvAlertOverlayVerticalPosition
import app.opah.tv.notifications.android.TvAlertDeliveryStatus
import app.opah.tv.awareness.AwarenessReviewSeverity
import app.opah.tv.privacy.PinScope
import app.opah.tv.playback.BIRDSEYE_STRETCH_PREFERENCE_KEY
import app.opah.tv.ui.Phase0UiState
import app.opah.tv.ui.Phase0ViewModel
import app.opah.tv.ui.ConnectionFormSubmission
import app.opah.tv.ui.PlaybackCompatibilityTestMode
import app.opah.tv.ui.ActivitySearchFilters
import app.opah.tv.data.model.EventSearchScope
import app.opah.tv.data.model.EventMetadataField
import app.opah.tv.data.network.toOpahFailure
import app.opah.tv.ui.activitySimilaritySeed
import app.opah.tv.ui.isSimilaritySearch
import app.opah.tv.ui.searchDescription
import app.opah.tv.ui.ActivitySearchTimeRange
import app.opah.tv.ui.NativeBrowseSelections
import app.opah.tv.ui.NativeBrowseRestoreResult
import app.opah.tv.ui.nativeSelection
import app.opah.tv.ui.filters
import app.opah.tv.ui.ReviewStatusFilter
import app.opah.tv.ui.ReviewFilters
import app.opah.tv.ui.ReviewTimeRange
import app.opah.tv.ui.ReviewAction
import app.opah.tv.ui.ReviewActionError
import app.opah.tv.ui.actionErrorFor
import app.opah.tv.ui.visibleReviewItems
import app.opah.tv.ui.hasPendingWrite
import app.opah.tv.ui.SettingsPage
import app.opah.tv.ui.TvAlertSchedulePreset
import app.opah.tv.ui.TvAlertSnoozeChoice
import app.opah.tv.ui.TvAlertNavigationDestination
import app.opah.tv.ui.OPAH_REPOSITORY_URL
import app.opah.tv.ui.aboutOpahText
import app.opah.tv.ui.cameraTechnicalReport
import app.opah.tv.ui.PlaybackDiagnosticRow
import app.opah.tv.ui.safeTechnicalIdentifier
import app.opah.tv.ui.adjustTvAlertOverlayDisplayDuration
import app.opah.tv.ui.canDeleteSavedRecordings
import app.opah.tv.ui.cameraNeighbors
import app.opah.tv.ui.nativeHistoryRowKey
import app.opah.tv.ui.historySlots
import app.opah.tv.ui.HistoryRange
import app.opah.tv.ui.historyMomentLabel
import app.opah.tv.playback.PlaybackRequest
import app.opah.tv.ui.historyDateChoices
import app.opah.tv.ui.historyHourChoices
import app.opah.tv.ui.shiftHistoryDate
import app.opah.tv.ui.motionRegionLabel
import app.opah.tv.ui.modeDisplayName
import app.opah.tv.ui.nextActivityControlState
import app.opah.tv.ui.nextReviewPlaybackItem
import app.opah.tv.ui.projectForPrivacy
import app.opah.tv.ui.resolveConfiguredStartupTarget
import app.opah.tv.ui.tvAlertOverlayDisplayDurationLabel
import app.opah.tv.ui.unreviewedShownActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal data class NativeHostActions(
    val onExitRequested: () -> Unit,
    val onInstallUpdate: (String) -> Unit,
    val onEnableTvAlerts: () -> Unit,
    val onTestTvAlert: (Boolean) -> Unit,
    val onOpenNotificationSettings: () -> Unit,
    val onOpenOverlaySettings: () -> Unit,
    val pictureInPictureAvailable: Boolean,
    val onEnterPictureInPicture: (PictureInPictureRequest) -> Boolean,
    val onShareSnapshot: (Bitmap, String) -> Boolean,
    val onShareClip: (RecordingExport) -> Unit,
    val onFullyDrawn: () -> Unit,
    val onSaveIncident: ((app.opah.tv.data.IncidentArchive) -> Unit)? = null,
)

internal fun nativeDialogListHeightDp(itemCount: Int): Int =
    (itemCount.coerceAtLeast(1) * 58).coerceIn(96, 360)

internal fun nativeReadingDialogHeightDp(characterCount: Int): Int = when {
    characterCount <= 160 -> 130
    characterCount <= 480 -> 230
    else -> 380
}

private data class PendingProtectedAction(
    val scope: PinScope,
    val title: String,
    val action: () -> Unit,
    val submitted: Boolean = false,
)

@UnstableApi
internal class NativeOpahController(
    private val activity: ComponentActivity,
    private val viewModel: Phase0ViewModel,
    private val actions: NativeHostActions,
    initialDestinationName: String? = null,
    initialSettingsPageName: String? = null,
    initialInformationTabName: String? = null,
    initialActivityPageName: String? = null,
    initialClipsPageName: String? = null,
    restoredUiState: Bundle? = null,
) {
    val root: NativeRootLayout = LayoutInflater.from(activity)
        .inflate(R.layout.native_opah_root, FrameLayout(activity), false) as NativeRootLayout

    private val contentHost: FrameLayout = root.findViewById(R.id.native_content_host)
    private val navigationRail: LinearLayout = root.findViewById(R.id.native_nav_rail)
    private val navigationItems: LinearLayout = root.findViewById(R.id.native_nav_items)
    private val navViews = linkedMapOf<NativeDestination, TextView>()
    private val focusMemory = mutableMapOf<String, String>()
    private var homeBookmark: NativeHomeBookmark? = null
    private var settingsPosition: NativeSettingsPosition? = null
    private var motionBookmark: NativeMotionSearchBookmark? = null
    private var appearancePosition: NativeAppearancePosition? = null
    private var alertSection = NativeAlertSection.ACTIVITY
    private val browserBookmarks = mutableMapOf<String, NativeMediaBrowserBookmark>()
    private val listScrollMemory = mutableMapOf<String, Parcelable>()
    private val destinationLocations = mutableMapOf<NativeDestination, NativeLocation>()
    private var navigationAppearanceKey: String? = null
    private var openDialogCount = 0
    private val activeDialogs = mutableSetOf<Dialog>()
    private var suppressDialogFocusRestore = false
    private val handlers = mutableMapOf<String, () -> Unit>()
    private val adjustmentHandlers = mutableMapOf<String, (Int) -> Unit>()
    private var route = initialRoute(initialDestinationName, initialSettingsPageName)
    private var currentState = Phase0UiState()
    private var currentListAdapter: NativeListAdapter? = null
    private var currentRecyclerView: RecyclerView? = null
    private var activeSurfaceKey: String? = null
    private var activeHome: NativeHomeSurface? = null
    private var activeSettings: NativeSettingsSurface? = null
    private var activeHomeAssistantSetup: NativeHomeAssistantSetup? = null
    private var activeHomeAssistantPage: SettingsPage? = null
    private var activeGuidedSetupPage: SettingsPage? = null
    private var activeGuidedSetup: NativeGuidedSetup? = null
    private var notificationPreview: AndroidNotificationIdentity? = null
    private val homeAssistant by lazy { (activity.application as OpahApplication).container.homeAssistantConnection }
    private var activeAppearance: NativeAppearanceSurface? = null
    private var activeAbout: NativeAboutSurface? = null
    private var activeWelcome: NativeWelcomeSurface? = null
    private var activeBrowser: NativeMediaBrowserSurface? = null
    private var activeMotionSearch: NativeMotionSearchSurface? = null
    private var activePtz: NativePtzSurface? = null
    private var activePlayback: NativePlaybackSurface? = null
    private var historySwitch: Job? = null
    private var historyRange: HistoryRange? = null
    private var activeCameraGroup: NativeCameraGroupSurface? = null
    private var activeMonitor: NativeMonitorSurface? = null
    private var stateJob: Job? = null
    private var homeAssistantStateJob: Job? = null
    private var hasPresentedState = false
    private var liveActionMessageJob: Job? = null
    private var scheduledLiveActionMessage: String? = null
    private var pendingProtectedAction: PendingProtectedAction? = null
    private var playbackCompatibilityLoadKey: String? = null
    private val playbackDiagnostics = linkedMapOf<String, List<PlaybackDiagnosticRow>>()
    private val thumbnailJobs = mutableMapOf<String, Job>()
    private val thumbnailTargets = mutableMapOf<String, MutableList<WeakReference<ImageView>>>()
    private var fullyDrawnReported = false
    private var lastNavigationRequestId: Long? = null
    private var lastGlobalErrorMessage: String? = null
    private var activityPage = initialActivityPageName
        ?.let { name -> runCatching { NativeActivityPage.valueOf(name) }.getOrNull() }
        ?: NativeActivityPage.NEW
    private var clipsPage = initialClipsPageName
        ?.let { name -> runCatching { NativeClipsPage.valueOf(name) }.getOrNull() }
        ?: NativeClipsPage.RECORDINGS
    private var serverPage = initialInformationTabName
        ?.let { name -> runCatching { NativeServerPage.valueOf(name) }.getOrNull() }
        ?: NativeServerPage.PERFORMANCE
    private var activitySearchDraftFilters: ActivitySearchFilters? = null
    private var pendingBrowseSelections: NativeBrowseSelections? = null
    private var configuredStartupApplied = initialDestinationName != null
    private var pendingDocumentationCameraChooser = BuildConfig.DOCUMENTATION_MODE &&
        initialDestinationName == "CREATE_VIEW"
    private val navigationHistory = NativeNavigationHistory(NativeLocation())

    init {
        if (restoredUiState != null) restoreUiState(restoredUiState)
        else navigationHistory.reset(currentLocation())
        viewModel.attachNativeBrowseSelections(pendingBrowseSelections)
        buildNavigation()
        styleRoot()
        root.onBackFromContent = ::handleBack
        root.onNavigationStateChanged = { open -> updateNavigationAppearance(open) }
        root.onRestoreContentFocus = {
            (contentHost.findViewWithTag<View>(focusMemory[route.focusMemoryKey])?.requestFocus()
                ?: contentHost.focusSearch(View.FOCUS_DOWN)?.requestFocus()) == true
        }
    }

    fun start() {
        if (stateJob != null) return
        homeAssistantStateJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                homeAssistant.loadState()
                homeAssistant.state.map { Triple(it.phase, it.enabled, it.deviceName) }.distinctUntilChanged().collectLatest {
                    if (hasPresentedState && route.destination == NativeDestination.SETTINGS &&
                        route.settingsPage.nativeCategory in setOf(SettingsPage.CONNECTION, SettingsPage.TV_ALERTS)
                    ) render(currentState)
                }
            }
        }
        stateJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collectLatest { unprojected ->
                    val restoration = viewModel.restoreNativeBrowseSelectionsIfReady()
                    val draftReady = pendingBrowseSelections == null ||
                        (unprojected.activeProfile != null && unprojected.snapshot != null && !unprojected.privacy.loading)
                    if (draftReady) {
                        pendingBrowseSelections?.let { saved ->
                            val valid = viewModel.validatedNativeBrowseSelections(saved)
                            activitySearchDraftFilters = valid?.searchDraft?.filters()
                            if (valid == null) clearBrowseBookmarks()
                            pendingBrowseSelections = null
                        }
                    }
                    if (restoration == NativeBrowseRestoreResult.REJECTED_PROFILE) clearBrowseBookmarks()
                    val presented = if (restoration == NativeBrowseRestoreResult.APPLIED) {
                        viewModel.state.value.projectForPrivacy()
                    } else unprojected.projectForPrivacy()
                    hasPresentedState = true
                    render(if ((restoration == NativeBrowseRestoreResult.WAITING || !draftReady) &&
                        presented.activeProfile != null && presented.snapshot != null
                    ) {
                        presented.copy(snapshot = null, loading = true)
                    } else presented)
                }
            }
        }
    }

    fun stop() {
        historySwitch?.cancel()
        dismissNotificationPreview()
        activeGuidedSetup?.close()
        activeGuidedSetup = null
        homeAssistantStateJob?.cancel()
        homeAssistantStateJob = null
        hasPresentedState = false
        activeHomeAssistantSetup?.close()
        activeHomeAssistantSetup = null
        activeHomeAssistantPage = null
        activeGuidedSetupPage = null
        stateJob?.cancel()
        stateJob = null
        liveActionMessageJob?.cancel()
        liveActionMessageJob = null
        scheduledLiveActionMessage = null
        pendingProtectedAction = null
        playbackCompatibilityLoadKey = null
        playbackDiagnostics.clear()
        thumbnailJobs.values.forEach(Job::cancel)
        thumbnailJobs.clear()
        thumbnailTargets.clear()
        suppressDialogFocusRestore = true
        activeDialogs.toList().forEach(Dialog::dismiss)
        activeHome?.close()
        activeHome = null
        activeSettings = null
        activeBrowser = null
        activeMotionSearch?.close()
        activeMotionSearch = null
        activePtz?.close()
        activePtz = null
        activePlayback?.close()
        activePlayback = null
        activeCameraGroup?.close()
        activeCameraGroup = null
        activeMonitor?.close()
        activeMonitor = null
    }

    fun handleSystemBack(): Boolean {
        handleBack()
        return true
    }

    fun onPictureInPictureModeChanged(active: Boolean) {
        activeCameraGroup?.setPictureInPictureActive(active)
        activePlayback?.setPictureInPictureActive(active)
    }

    private fun currentLocation() = NativeLocation(route, activityPage, clipsPage, serverPage)

    fun saveUiState(): Bundle {
        captureSurfacePosition()
        destinationLocations[route.destination] = currentLocation()
        return NativeNavigationStateCodec.encode(NativeSavedNavigationState(
            location = currentLocation(),
            history = navigationHistory.snapshot(),
            perDestinationLocations = destinationLocations,
            home = homeBookmark,
            browsers = browserBookmarks,
            motion = motionBookmark,
            settingsPosition = settingsPosition,
            appearancePosition = appearancePosition,
            alertSection = alertSection,
            focus = focusMemory,
            listScroll = listScrollMemory,
            browse = viewModel.captureNativeBrowseSelections().copy(
                searchDraft = activitySearchDraftFilters?.nativeSelection() ?: pendingBrowseSelections?.searchDraft,
            ),
        ), activity)
    }

    private fun restoreUiState(saved: Bundle) {
        val restored = NativeNavigationStateCodec.decode(saved, activity)
        applyLocation(restored.location)
        navigationHistory.restore(restored.location, restored.history)
        destinationLocations.putAll(restored.perDestinationLocations)
        focusMemory.putAll(restored.focus)
        homeBookmark = restored.home
        browserBookmarks.putAll(restored.browsers)
        motionBookmark = restored.motion
        settingsPosition = restored.settingsPosition
        appearancePosition = restored.appearancePosition
        alertSection = restored.alertSection
        listScrollMemory.putAll(restored.listScroll)
        pendingBrowseSelections = restored.browse
        configuredStartupApplied = true
    }

    private fun clearBrowseBookmarks() {
        homeBookmark = null
        motionBookmark = null
        browserBookmarks.clear()
        focusMemory.clear()
        listScrollMemory.clear()
    }

    private fun applyLocation(location: NativeLocation) {
        route = location.route
        activityPage = location.activityPage
        clipsPage = location.clipsPage
        serverPage = location.serverPage
    }

    private fun createDialog(onDismiss: (() -> Unit)? = null): Dialog {
        val origin = root.findFocus()
        val originKey = origin?.tag as? String
        val originLocation = currentLocation()
        return Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            openDialogCount += 1
            activeDialogs.add(this)
            activePlayback?.setInteractionOverlayOpen(true)
            window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window?.setDimAmount(0.45f)
            setOnDismissListener {
                onDismiss?.invoke()
                activeDialogs.remove(this)
                openDialogCount = (openDialogCount - 1).coerceAtLeast(0)
                activePlayback?.setInteractionOverlayOpen(openDialogCount > 0)
                if (!suppressDialogFocusRestore && currentLocation() == originLocation && !root.navigationOpen) {
                    val target = if (originKey != null) root.findViewWithTag<View>(originKey) else origin
                    if (target?.isAttachedToWindow == true && target.isShown && target.isEnabled && target.isFocusable) {
                        target.requestFocus()
                    }
                }
            }
        }
    }

    private fun render(state: Phase0UiState) {
        if (state.privacy.guestModeActive != currentState.privacy.guestModeActive) {
            route = NativeRoute(NativeDestination.HOME)
            pendingProtectedAction = null
            historySwitch?.cancel()
            clearActiveSurface()
        }
        val removedCameraAccess = currentState.snapshot?.cameras.orEmpty().any { previous ->
            state.snapshot?.cameras.orEmpty().none { it.name == previous.name }
        }
        val privacyRevoked = (!currentState.privacy.guestModeActive && state.privacy.guestModeActive) ||
            !state.privacy.unlockedScopes.containsAll(currentState.privacy.unlockedScopes) ||
            (currentState.privacy.available && !state.privacy.available) || removedCameraAccess
        val accountChanged = currentState.activeProfile != null && (state.activeProfile != currentState.activeProfile ||
            currentState.snapshot?.user != null && currentState.snapshot?.user != state.snapshot?.user)
        if (privacyRevoked || accountChanged || state.privacy.epoch != currentState.privacy.epoch) {
            playbackDiagnostics.clear()
        }
        val libraryAccessRemoved = listOf(FrigateFeature.FACE_LIBRARY, FrigateFeature.CLASSIFIER_TRAINING).any {
            currentState.snapshot?.capabilities?.supports(it) == true && state.snapshot?.capabilities?.supports(it) != true
        }
        if (privacyRevoked || accountChanged || libraryAccessRemoved || state.privacy.epoch != currentState.privacy.epoch ||
            (!currentState.tvAlertPrivacyGateOpen && state.tvAlertPrivacyGateOpen)
        ) {
            trackingLoad?.cancel()
            activePlayback?.clearHistoryTracking()
            suppressDialogFocusRestore = true
            activeDialogs.toList().forEach(Dialog::dismiss)
            suppressDialogFocusRestore = false
            if (privacyRevoked || accountChanged) pendingProtectedAction = null
        }
        if (NativeTheme.update(activity, state.settings)) {
            val preserveSurface = activeAppearance != null || activePlayback != null ||
                activeCameraGroup != null || activeMonitor != null
            if (!preserveSurface) {
                clearActiveSurface()
                contentHost.removeAllViews()
            } else {
                activeSettings?.refreshTheme()
                activeAppearance?.refreshTheme()
            }
            styleRoot()
        }
        currentState = state
        scheduleLiveActionMessageClear(state)
        resumeProtectedActionIfReady(state)
        if (!state.tvAlertPrivacyGateOpen) {
            state.tvAlertNavigation?.let { request ->
                if (lastNavigationRequestId != request.requestId) {
                    configuredStartupApplied = true
                    lastNavigationRequestId = request.requestId
                    route = when (request.destination) {
                        TvAlertNavigationDestination.ACTIVITY -> NativeRoute(NativeDestination.ACTIVITY)
                        TvAlertNavigationDestination.TV_ALERT_SETTINGS ->
                            NativeRoute(NativeDestination.SETTINGS, SettingsPage.NOTIFICATION_FRIGATE)
                    }
                    viewModel.consumeTvAlertNavigation(request.requestId)
                }
            }
            applyConfiguredStartupIfReady(state)
        }
        val requestedLocation = currentLocation()
        navigationHistory.visit(requestedLocation)
        when {
            state.privacy.guestModeActive && state.snapshot == null && !state.loading -> {
                setNavigationVisible(false)
                showGuestExit(state)
            }
            state.tvAlertPrivacyGateOpen -> showTvAlertPrivacyGate(state)
            state.playback != null -> showPlayback(state)
            state.monitorMode != null -> showMonitor(state)
            state.cameraGroupView != null -> showCameraGroup(state)
            state.ptz.cameraName != null -> showPtz(state)
            route.destination == NativeDestination.SETTINGS &&
                (state.privacy.available || route.settingsPage.nativeCategory in setOf(SettingsPage.CONNECTION, SettingsPage.TV_ALERTS)) -> {
                setNavigationVisible(true)
                updateNavigationSelection()
                updateNavigationAppearance(root.navigationOpen)
                showSettings(state)
            }
            state.activeProfile != null && state.snapshot != null -> showConnected(state)
            state.connectionWorkInProgress || state.loading -> showLoading(state)
            state.savedSessionRecoveryAvailable -> showRecovery(state)
            else -> showConnectionSetup(state)
        }
        if (currentLocation() != requestedLocation) navigationHistory.replaceCurrent(currentLocation())
        destinationLocations[route.destination] = currentLocation()
        showGlobalErrorIfNeeded(state)
        if (!fullyDrawnReported && (
                state.activeProfile != null || !state.loading || state.savedSessionRecoveryAvailable
            )
        ) {
            fullyDrawnReported = true
            actions.onFullyDrawn()
        }
    }

    private fun applyConfiguredStartupIfReady(state: Phase0UiState) {
        if (configuredStartupApplied) return
        if (route.destination == NativeDestination.SETTINGS && route.settingsPage != SettingsPage.MAIN) {
            configuredStartupApplied = true
            return
        }
        if (
            state.playback != null ||
            state.monitorMode != null ||
            state.cameraGroupView != null ||
            state.ptz.cameraName != null
        ) {
            configuredStartupApplied = true
            return
        }
        val snapshot = state.snapshot ?: return
        if (state.activeProfile == null || !state.settingsLoaded) return

        val target = resolveConfiguredStartupTarget(state.settings, snapshot)
        configuredStartupApplied = true
        route = NativeRoute(NativeDestination.HOME)
        when (target.kind) {
            StartupTargetKind.HOME,
            StartupTargetKind.LAST_VIEWED,
            -> Unit
            StartupTargetKind.CAMERA -> snapshot.cameras
                .firstOrNull { it.name == target.value }
                ?.let(viewModel::playAutomatic)
            StartupTargetKind.SAVED_VIEW -> state.settings.savedCameraViews
                .firstOrNull { it.id == target.value }
                ?.let { view -> viewModel.openCameraGroup(view.name, view.cameraNames, view.id) }
            StartupTargetKind.CAMERA_GROUP -> snapshot.cameraGroups
                .firstOrNull { it.name == target.value }
                ?.let { group -> viewModel.openCameraGroup(group.displayName, group.cameraNames) }
            StartupTargetKind.BIRDSEYE -> viewModel.playBirdseye()
        }
    }

    private fun showGlobalErrorIfNeeded(state: Phase0UiState) {
        val message = state.errorMessage
        if (message == null) {
            lastGlobalErrorMessage = null
            return
        }
        if (state.activeProfile == null || state.snapshot == null || message == lastGlobalErrorMessage) return
        lastGlobalErrorMessage = message
        root.post {
            if (!activity.isFinishing && !activity.isDestroyed) {
                showChoiceDialog(
                    title = "Opah needs attention",
                    explanation = message,
                    choices = listOf(Triple("dismiss", "Dismiss", "Return to Opah")),
                ) { viewModel.clearError() }
            }
        }
    }

    private fun scheduleLiveActionMessageClear(state: Phase0UiState) {
        val message = state.liveActions.errorMessage ?: state.liveActions.message
        if (message == null) {
            liveActionMessageJob?.cancel()
            liveActionMessageJob = null
            scheduledLiveActionMessage = null
            return
        }
        if (message == scheduledLiveActionMessage) return
        liveActionMessageJob?.cancel()
        scheduledLiveActionMessage = message
        liveActionMessageJob = activity.lifecycleScope.launch {
            delay(LIVE_ACTION_MESSAGE_DISPLAY_MILLIS)
            if (scheduledLiveActionMessage == message) {
                scheduledLiveActionMessage = null
                viewModel.clearLiveActionMessage()
            }
        }
    }

    private fun runProtectedAction(scope: PinScope, title: String, action: () -> Unit) {
        val privacy = currentState.privacy
        if (privacy.guestModeActive) return
        if (
            !privacy.pinConfigured ||
            scope !in privacy.protectedScopes ||
            scope in privacy.unlockedScopes
        ) {
            action()
            return
        }
        val pending = PendingProtectedAction(scope, title, action)
        pendingProtectedAction = pending
        showPinDialog(
            title = "Unlock $title",
            onCancelled = {
                if (pendingProtectedAction?.submitted == false) pendingProtectedAction = null
            },
        ) { pin ->
            pendingProtectedAction = pending.copy(submitted = true)
            viewModel.unlockPrivacy(pin)
        }
    }

    private fun resumeProtectedActionIfReady(state: Phase0UiState) {
        val pending = pendingProtectedAction ?: return
        if (!pending.submitted || state.privacy.busy) return
        if (pending.scope in state.privacy.unlockedScopes) {
            pendingProtectedAction = null
            root.post(pending.action)
            return
        }
        val error = state.privacy.errorMessage ?: return
        pendingProtectedAction = null
        root.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            showChoiceDialog(
                title = "PIN not accepted",
                explanation = error,
                choices = listOf(
                    Triple("retry", "Try again", "Enter the PIN again"),
                    Triple("cancel", "Cancel", "Do not continue with ${pending.title.lowercase()}"),
                ),
            ) { choice ->
                if (choice == "retry") runProtectedAction(pending.scope, pending.title, pending.action)
            }
        }
    }

    private fun showConnected(state: Phase0UiState) {
        setNavigationVisible(true)
        updateNavigationSelection()
        updateNavigationAppearance(root.navigationOpen)
        when (route.destination) {
            NativeDestination.HOME -> showHome(state)
            NativeDestination.ACTIVITY -> showActivity(state)
            NativeDestination.CLIPS -> showClips(state)
            NativeDestination.SETTINGS -> showSettings(state)
        }
        if (pendingDocumentationCameraChooser) {
            pendingDocumentationCameraChooser = false
            root.post(::showCreateCameraViewDialog)
        }
    }

    private fun showHome(state: Phase0UiState) {
        val snapshot = requireNotNull(state.snapshot)
        val cameras = orderedCameras(snapshot.cameras, state.settings.favoriteCameraNames)
            .filterNot { !state.privacy.guestModeActive && it.name in state.settings.hiddenHomeCameraNames }
        val availableNames = snapshot.cameras.mapTo(mutableSetOf(), Camera::name)
        val tiles = buildList {
            state.settings.savedCameraViews
                .filter { saved -> saved.cameraNames.all(availableNames::contains) }
                .forEach { saved ->
                    val key = "saved:${saved.id}"
                    add(
                        NativeHomeTile(
                            key = key,
                            title = saved.name,
                            subtitle = "Saved view • ${saved.cameraNames.size} cameras",
                            kind = NativeHomeTileKind.SAVED_VIEW,
                            sourceId = saved.id,
                            previewCameraName = saved.cameraNames.firstOrNull(),
                            cameraNames = saved.cameraNames,
                            favorite = key in state.settings.favoriteViewIds,
                        ),
                    )
                }
            snapshot.cameraGroups.sortedBy { it.order }
                .filter { group -> group.cameraNames.size >= 2 && group.cameraNames.all(availableNames::contains) }
                .forEach { group ->
                    val key = "group:${group.name}"
                    val cameraCount = group.cameraNames.size
                    add(
                        NativeHomeTile(
                            key = key,
                            title = group.displayName,
                            subtitle = if (cameraCount <= 4) {
                                "Camera group • $cameraCount cameras"
                            } else {
                                "Camera group • $cameraCount cameras • Choose up to four"
                            },
                            kind = NativeHomeTileKind.CAMERA_GROUP,
                            sourceId = group.name,
                            previewCameraName = group.cameraNames.firstOrNull(),
                            cameraNames = group.cameraNames,
                            favorite = key in state.settings.favoriteViewIds,
                        ),
                    )
                }
            if (snapshot.birdseye.playable) {
                add(
                    NativeHomeTile(
                        key = "birdseye",
                        title = "All cameras",
                        subtitle = "Birdseye",
                        kind = NativeHomeTileKind.BIRDSEYE,
                        previewCameraName = cameras.firstOrNull()?.name,
                    ),
                )
            }
            cameras.forEach { camera ->
                add(
                    NativeHomeTile(
                        key = "camera:${camera.name}",
                        title = camera.displayName,
                        subtitle = state.health.messagesByCamera[camera.name] ?: "Camera preview",
                        kind = NativeHomeTileKind.CAMERA,
                        sourceId = camera.name,
                        previewCameraName = camera.name,
                        cameraNames = listOf(camera.name),
                        favorite = camera.name in state.settings.favoriteCameraNames,
                    ),
                )
            }
        }
        val quickActions = buildList {
            val unreviewed = state.review.counts.unreviewedAlerts
            add(
                NativeHomeQuickAction(
                    key = "activity",
                    title = "Activity",
                    detail = if (unreviewed > 0) "Unreviewed alerts from the last 24 hours" else "Review recent camera activity",
                    iconRes = R.drawable.ic_review,
                    accentColor = NativeTheme.palette.activityBadge,
                    value = if (unreviewed > 0) "$unreviewed new" else "Caught up",
                    onClick = { navigate(NativeDestination.ACTIVITY) },
                ),
            )
            state.briefing.summary?.let { briefing ->
                add(
                    NativeHomeQuickAction(
                        key = "briefing",
                        title = "Highlights",
                        detail = state.briefing.errorMessage ?: "${briefing.headline} • ${briefing.detail}",
                        iconRes = R.drawable.ic_play,
                        accentColor = NativeTheme.palette.focus,
                        value = if (state.briefing.loading) "Saving" else "${briefing.entries.size} clips",
                        enabled = !state.briefing.loading,
                        onClick = ::showBriefingActions,
                    ),
                )
            }
            if (snapshot.capabilities.supports(FrigateFeature.PROFILE_MODES)) {
                add(
                    NativeHomeQuickAction(
                        key = "mode",
                        title = "Mode",
                        detail = state.modes.statusMessage ?: state.modes.errorMessage ?: "Change how Frigate is operating",
                        iconRes = R.drawable.ic_mode,
                        accentColor = NativeTheme.palette.activityBadge,
                        value = state.modes.activeMode?.let { modeDisplayName(it, state.modes.modes) }
                            ?: if (state.modes.loading) "Loading" else "Choose",
                        enabled = !state.modes.loading && !state.modes.switching,
                        onClick = ::showModeActions,
                    ),
                )
            }
            if (cameras.size >= 2) {
                add(
                    NativeHomeQuickAction(
                        key = "create-view",
                        title = "New view",
                        detail = "Put two to four cameras together",
                        iconRes = R.drawable.ic_videocam,
                        accentColor = NativeTheme.palette.text,
                        value = "Create",
                        onClick = ::showCreateCameraViewDialog,
                    ),
                )
                add(
                    NativeHomeQuickAction(
                        key = "monitor",
                        title = "Monitor",
                        detail = "Automatically bring important activity forward",
                        iconRes = R.drawable.ic_picture_in_picture,
                        accentColor = NativeTheme.palette.focus,
                        value = "Start",
                        onClick = {
                            val cameraNames = cameras.map(Camera::name)
                            if (cameraNames.size <= 4) {
                                viewModel.startMonitorModeForView("All cameras", cameraNames)
                            } else {
                                showCameraGroupChooserDialog("Monitor mode", cameraNames, preferMonitor = true)
                            }
                        },
                    ),
                )
            }
            if (state.settings.hiddenHomeCameraNames.isNotEmpty()) {
                add(
                    NativeHomeQuickAction(
                        key = "restore",
                        title = "Restore",
                        detail = "Restore the default camera layout",
                        iconRes = R.drawable.ic_retry,
                        accentColor = NativeTheme.palette.secondaryText,
                        value = "Cameras",
                        onClick = viewModel::restoreHomeDefaults,
                    ),
                )
            }
        }
        val homeState = NativeHomeUiState(
            subtitle = if (state.privacy.guestModeActive) "Guest Mode • Leave in Settings"
                else "${snapshot.cameras.size} cameras • ${state.review.counts.unreviewedAlerts} new alerts",
            tiles = tiles.sortedBy { if (it.kind == NativeHomeTileKind.CAMERA) 0 else 1 },
            quickActions = if (state.privacy.guestModeActive) quickActions.filterNot {
                it.key in setOf("mode", "create-view", "restore")
            } else quickActions,
        )
        if (activeSurfaceKey == "home:dashboard" && activeHome != null) {
            activeHome?.update(homeState)
            return
        }
        clearActiveSurface()
        setContentInsets(fullScreen = false)
        activeSurfaceKey = "home:dashboard"
        val surface = NativeHomeSurface(
            activity = activity,
            initialState = homeState,
            imageLoadedAtMillis = { cameraName -> viewModel.cachedCameraImage(cameraName)?.loadedAtMillis },
            cachedBitmap = { cameraName -> viewModel.cachedCameraImage(cameraName)?.bitmap },
            refreshBitmap = { cameraName, height -> viewModel.refreshCameraImage(cameraName, height).getOrNull()?.bitmap },
            onPrimary = ::activateHomeTile,
            onOptions = ::showHomeTileOptions,
        )
        activeHome = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        homeBookmark?.let { surface.restoreBookmark(it, requestFocus = !root.navigationOpen) }
    }

    private fun activateHomeTile(tile: NativeHomeTile) {
        val snapshot = currentState.snapshot ?: return
        when (tile.kind) {
            NativeHomeTileKind.CAMERA -> snapshot.cameras.firstOrNull { it.name == tile.sourceId }?.let(viewModel::playAutomatic)
            NativeHomeTileKind.BIRDSEYE -> viewModel.playBirdseye()
            NativeHomeTileKind.CAMERA_GROUP -> {
                tile.sourceId?.let { id -> viewModel.rememberLastViewedTarget(StartupTarget(StartupTargetKind.CAMERA_GROUP, id)) }
                if (tile.cameraNames.size <= 4) {
                    viewModel.openCameraGroup(tile.title, tile.cameraNames)
                } else {
                    showCameraGroupChooserDialog(tile.title, tile.cameraNames)
                }
            }
            NativeHomeTileKind.SAVED_VIEW -> {
                tile.sourceId?.let { id -> viewModel.rememberLastViewedTarget(StartupTarget(StartupTargetKind.SAVED_VIEW, id)) }
                viewModel.openCameraGroup(tile.title, tile.cameraNames, tile.sourceId)
            }
        }
    }

    private fun showHomeTileOptions(tile: NativeHomeTile) {
        if (currentState.privacy.guestModeActive) return
        val state = currentState
        when (tile.kind) {
            NativeHomeTileKind.CAMERA -> {
                val cameraName = tile.sourceId ?: return
                val camera = state.snapshot?.cameras?.firstOrNull { it.name == cameraName } ?: return
                val favoriteIndex = state.settings.favoriteCameraNames.indexOf(cameraName)
                val choices = buildList {
                    if (viewModel.canPlayUsingHttps(camera)) {
                        add(Triple("https-live", "Play using another connection",
                            if (app.opah.tv.playback.isLocalHttpLiveBase(state.activeProfile?.apiBaseUrl))
                                "This local connection is not encrypted and does not use Frigate account permissions"
                            else "Use this connection for this viewing session"))
                    }
                    add(Triple("refresh", "Refresh preview", ""))
                    if (viewModel.canPlayUsingWebRtc(camera)) add(Triple("webrtc-live", "Low-delay live video",
                        "Connect directly to the camera stream through Frigate"))
                    add(Triple("favorite", if (tile.favorite) "Remove favorite" else "Pin as favorite", ""))
                    if (favoriteIndex > 0) add(Triple("earlier", "Move favorite earlier", ""))
                    if (favoriteIndex >= 0 && favoriteIndex < state.settings.favoriteCameraNames.lastIndex) {
                        add(Triple("later", "Move favorite later", ""))
                    }
                    if (state.snapshot.ptzCameras.containsKey(cameraName)) {
                        add(Triple("controls", "Camera controls", "Pan, tilt, zoom, and presets"))
                    }
                    add(Triple("hide", "Hide from Cameras", "You can restore hidden cameras from Cameras"))
                }
                showChoiceDialog(camera.displayName, "Camera options", choices) { choice ->
                    when (choice) {
                        "https-live" -> viewModel.playUsingHttps(camera)
                        "webrtc-live" -> viewModel.playUsingHttps(camera, webRtc = true)
                        "refresh" -> activeHome?.refreshPreview(tile.key)
                        "favorite" -> viewModel.toggleFavoriteCamera(cameraName)
                        "earlier" -> viewModel.moveFavoriteCamera(cameraName, -1)
                        "later" -> viewModel.moveFavoriteCamera(cameraName, 1)
                        "controls" -> runProtectedAction(
                            PinScope.ADMINISTRATIVE_ACTIONS,
                            "camera controls",
                        ) { viewModel.openPtzControls(camera) }
                        "hide" -> viewModel.hideCameraFromHome(cameraName)
                    }
                }
            }
            NativeHomeTileKind.CAMERA_GROUP,
            NativeHomeTileKind.SAVED_VIEW,
            -> {
                val favoriteIndex = state.settings.favoriteViewIds.indexOf(tile.key)
                val choices = buildList {
                    add(Triple("refresh", "Refresh preview", ""))
                    add(Triple("favorite", if (tile.favorite) "Remove favorite" else "Pin as favorite", ""))
                    if (favoriteIndex > 0) add(Triple("earlier", "Move favorite earlier", ""))
                    if (favoriteIndex >= 0 && favoriteIndex < state.settings.favoriteViewIds.lastIndex) {
                        add(Triple("later", "Move favorite later", ""))
                    }
                    add(Triple("monitor", "Start Monitor mode", "Automatically bring important activity forward"))
                    if (tile.kind == NativeHomeTileKind.SAVED_VIEW) {
                        if (state.guestAccountKey() != null) add(Triple("layout", "Edit layout", "Move or resize the camera tiles"))
                        add(Triple("delete", "Delete saved view", "The cameras themselves are not changed"))
                    }
                }
                showChoiceDialog(tile.title, "View options", choices) { choice ->
                    when (choice) {
                        "refresh" -> activeHome?.refreshPreview(tile.key)
                        "favorite" -> viewModel.toggleFavoriteView(tile.key)
                        "earlier" -> viewModel.moveFavoriteView(tile.key, -1)
                        "later" -> viewModel.moveFavoriteView(tile.key, 1)
                        "monitor" -> if (tile.cameraNames.size <= 4) {
                            viewModel.startMonitorModeForView(tile.title, tile.cameraNames)
                        } else {
                            showCameraGroupChooserDialog(tile.title, tile.cameraNames, preferMonitor = true)
                        }
                        "layout" -> editSavedLayout(tile)
                        "delete" -> tile.sourceId?.let { viewId ->
                            runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "deleting saved views") {
                                viewModel.deleteCameraView(viewId)
                            }
                        }
                    }
                }
            }
            NativeHomeTileKind.BIRDSEYE -> showChoiceDialog(tile.title, "View options",
                listOf(Triple("refresh", "Refresh preview", ""))) { activeHome?.refreshPreview(tile.key) }
        }
    }

    private fun editSavedLayout(tile: NativeHomeTile) {
        val state = currentState
        if (state.privacy.guestModeActive) return
        val account = state.guestAccountKey() ?: return
        val view = state.settings.savedCameraViews.firstOrNull { it.id == tile.sourceId } ?: return
        val cameras = state.snapshot?.cameras.orEmpty().associateBy { it.name }
        if (view.cameraNames.any { it !in cameras }) return
        val labels = view.cameraNames.associateWith { cameras.getValue(it).displayName }
        val layout = view.layoutsByAccount[account] ?: app.opah.tv.data.model.initialSavedLayout(view.cameraNames)
        showSavedViewEditor(activity, createDialog(), view.name, labels, layout) { draft ->
            viewModel.saveCameraLayout(view, account, draft)
        }
    }

    private fun showBriefingActions() {
        if (currentState.briefing.loading) return
        val briefing = currentState.briefing.summary ?: return
        showChoiceDialog(
            title = briefing.headline,
            explanation = currentState.briefing.errorMessage ?: briefing.detail,
            choices = listOf(
                Triple("play", "Play highlights", "${briefing.entries.size} clips play automatically"),
                Triple("review", "Review as a list", "Open the highlighted activity"),
                Triple("dismiss", "Dismiss this summary", "It will not be shown again"),
            ),
        ) { choice ->
            when (choice) {
                "play" -> viewModel.playBriefingHighlights()
                "review" -> {
                    destinationLocations[route.destination] = currentLocation()
                    applyLocation(NativeLocation(NativeRoute(NativeDestination.ACTIVITY)))
                    viewModel.openBriefingReviewQueue()
                    render(viewModel.state.value)
                }
                "dismiss" -> viewModel.dismissBriefing()
            }
        }
    }

    private fun showCreateCameraViewDialog() {
        val cameras = currentState.snapshot?.cameras.orEmpty()
        if (cameras.size < 2) return
        showNativeCameraViewDialog(activity, createDialog(), cameras) { name, selected ->
            viewModel.saveCameraView(name, selected)
        }
    }

    private fun showCameraGroupChooserDialog(
        title: String,
        cameraNames: List<String>,
        preferMonitor: Boolean = false,
    ) {
        val cameras = currentState.snapshot?.cameras.orEmpty()
            .filter { it.name in cameraNames }
        if (cameras.size < 2) return
        val dialog = createDialog()
        val selected = linkedSetOf<String>()
        val explanation = TextView(activity).apply {
            textSize = 14f
            setTextColor(NativeTheme.palette.secondaryText)
            setPadding(0, activity.dp(4), 0, activity.dp(10))
        }
        val recycler = RecyclerView(activity).apply {
            layoutManager = NativeLinearLayoutManager(activity)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val watchButton = dialogButton("Watch") {
            if (selected.size in 2..4) {
                dialog.dismiss()
                viewModel.openCameraGroup(title, selected.toList())
            }
        }
        val monitorButton = dialogButton("Start Monitor mode") {
            if (selected.size in 2..4) {
                dialog.dismiss()
                viewModel.startMonitorModeForView(title, selected.toList())
            }
        }
        lateinit var adapter: NativeListAdapter
        fun updateChoices(restoreKey: String? = null) {
            explanation.text = activity.resources.getQuantityString(
                R.plurals.native_camera_selection_count,
                selected.size,
                selected.size,
            )
            val valid = selected.size in 2..4
            watchButton.isEnabled = valid
            watchButton.alpha = if (valid) 1f else 0.42f
            monitorButton.isEnabled = valid
            monitorButton.alpha = if (valid) 1f else 0.42f
            val models = cameras.map { camera ->
                val chosen = camera.name in selected
                NativeRowModel(
                    key = "camera:${camera.name}",
                    title = camera.displayName,
                    description = if (chosen) "Included in this view" else "Not included",
                    kind = NativeRowKind.CHOICE,
                    enabled = chosen || selected.size < 4,
                    selected = chosen,
                )
            }
            adapter.submitList(models) {
                val position = models.indexOfFirst { it.key == restoreKey }.takeIf { it >= 0 } ?: 0
                recycler.post {
                    recycler.scrollToPosition(position)
                    recycler.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
                }
            }
        }
        adapter = NativeListAdapter(
            onActivate = { key ->
                val cameraName = key.removePrefix("camera:")
                if (cameraName in selected) selected.remove(cameraName) else if (selected.size < 4) selected.add(cameraName)
                updateChoices(key)
            },
            onFocused = { _, _ -> Unit },
        )
        recycler.addNativeFlatDividers()
        recycler.adapter = adapter
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(explanation)
            addView(
                recycler,
                LinearLayout.LayoutParams(
                    activity.dp(680),
                    activity.dp(nativeDialogListHeightDp(cameras.size)),
                ),
            )
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(dialogButton("Cancel") { dialog.dismiss() })
                    addView(watchButton)
                    addView(monitorButton)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(58)).apply {
                    topMargin = activity.dp(10)
                },
            )
        }
        dialog.setContentView(container)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.setOnShowListener {
            dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            updateChoices()
            if (preferMonitor) monitorButton.contentDescription = "Start Monitor mode after choosing two to four cameras"
        }
        dialog.show()
    }

    private fun showModeActions() {
        val modes = currentState.modes
        if (!modes.loadedOnce) {
            viewModel.loadModes()
            return
        }
        val canSwitch = currentState.snapshot?.capabilities?.supports(FrigateFeature.PROFILE_MODE_SWITCH) == true
        if (!canSwitch || modes.switching) return
        val choices = buildList {
            add(Triple("__default__", "Default", if (modes.activeMode == null) "Selected" else ""))
            modes.modes.forEach { mode ->
                add(Triple(mode.name, mode.displayName, if (modes.activeMode == mode.name) "Selected" else ""))
            }
            if (modes.undoAvailable) add(Triple("__undo__", "Undo last mode change", ""))
        }
        showChoiceDialog("Choose a Mode", "Modes change Frigate behavior", choices) { choice ->
            when (choice) {
                "__default__" -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "Mode changes") {
                    viewModel.switchMode(null)
                }
                "__undo__" -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "Mode changes") {
                    viewModel.undoModeSwitch()
                }
                else -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "Mode changes") {
                    viewModel.switchMode(choice)
                }
            }
        }
    }

    private fun showActivity(state: Phase0UiState) {
        if (state.privacy.guestModeActive && PinScope.ACTIVITY_HISTORY_SEARCH in state.privacy.protectedScopes) {
            showGuestExit(state)
            return
        }
        if (
            state.privacy.pinConfigured &&
            PinScope.ACTIVITY_HISTORY_SEARCH in state.privacy.protectedScopes &&
            PinScope.ACTIVITY_HISTORY_SEARCH !in state.privacy.unlockedScopes
        ) {
            showProtectedContentGate(
                surfaceKey = "activity-tools",
                title = "Activity tools are locked",
                description = "Enter the Opah PIN to use history and search on this TV",
            )
            return
        }
        if (
            activityPage == NativeActivityPage.MOTION &&
            state.snapshot?.capabilities?.supports(FrigateFeature.MOTION_SEARCH) != true
        ) {
            activityPage = NativeActivityPage.NEW
        }
        when (activityPage) {
            NativeActivityPage.NEW -> showReviewActivity(state, reviewed = false)
            NativeActivityPage.REVIEWED -> showReviewActivity(state, reviewed = true)
            NativeActivityPage.HISTORY -> showActivityHistory(state)
            NativeActivityPage.SEARCH -> showActivitySearch(state)
            NativeActivityPage.MOTION -> showMotionSearch(state)
        }
    }

    private fun showReviewActivity(state: Phase0UiState, reviewed: Boolean) {
        if (!state.review.loadedOnce && !state.review.loading) viewModel.loadReview()
        val visibleItems = state.review.visibleReviewItems(reviewed)
        val visibleItemIds = visibleItems.map(ReviewItem::id)
        val rows = buildList {
            visibleItems.forEach { item -> add(reviewRow("activity:item", item, state, visibleItemIds)) }
            if (!state.review.queueActive && (state.review.hasMore || state.review.loadingMore)) {
                add(action("activity:load-more", if (state.review.loadingMore) "Loading more activity" else "Load more activity",
                    enabled = !state.review.loadingMore) { viewModel.loadMoreReview() })
            }
        }
        val details = visibleItems.associate { item ->
            val objectLabel = (item.objects + item.audio).distinct().take(4)
                .joinToString(", ") { it.replace('_', ' ').replaceFirstChar(Char::uppercase) }
                .ifBlank { "Camera activity" }
            val relative = DateUtils.getRelativeTimeSpanString(
                (item.startTime * 1_000.0).toLong(),
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            ).toString()
            val actions = buildList {
                state.review.actionErrorFor(item.id)?.takeIf { it.canRetry && !state.privacy.guestModeActive }?.let { failure ->
                    add(action("activity:detail:retry:${item.id}", "Retry", failure.message,
                        enabled = !state.review.hasPendingWrite()) {
                        retryReviewAction(item, failure)
                    })
                }
                add(
                    action(
                        "activity:detail:play:${item.id}",
                        "Play recording",
                        enabled = item.recordingAvailable != false,
                    ) { viewModel.playReview(item, visibleActivityItemIds = visibleItemIds) },
                )
                if (!state.privacy.guestModeActive) add(
                    action(
                        "activity:detail:reviewed:${item.id}",
                        if (item.hasBeenReviewed) "Mark unreviewed" else "Mark reviewed",
                        value = if (item.hasBeenReviewed) "Reviewed" else "New",
                        enabled = !state.review.hasPendingWrite(),
                    ) { viewModel.setReviewReviewed(item, !item.hasBeenReviewed) },
                )
                if (!state.privacy.guestModeActive && item.recordingAvailable != false) {
                    val saved = item.id in state.review.savedClipItemIds
                    add(
                        action(
                            "activity:detail:save:${item.id}",
                            if (saved) "Recording saved" else "Save recording",
                            enabled = !saved && !state.review.hasPendingWrite(),
                            selected = saved,
                        ) {
                            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "saving recordings") {
                                viewModel.saveReviewClip(item)
                            }
                        },
                    )
                    if (
                        state.snapshot?.capabilities?.supports(FrigateFeature.MULTI_CAMERA_EXPORT) == true &&
                        state.snapshot.cameras.size > 1
                    ) {
                        add(
                            action(
                                "activity:detail:save-all:${item.id}",
                                "Save all camera angles",
                                "Choose cameras covering the same moment",
                                enabled = !state.review.hasPendingWrite(),
                            ) { showSaveAllAnglesDialog(item) },
                        )
                    }
                }
                if (state.snapshot?.capabilities?.supports(FrigateFeature.SEMANTIC_SEARCH) == true &&
                    item.activitySimilaritySeed() != null) {
                    add(action("activity:detail:similar:${item.id}", "Find similar activity") {
                        if (viewModel.findSimilarActivity(item)) {
                            activitySearchDraftFilters = null
                            activityPage = NativeActivityPage.SEARCH
                            render(viewModel.state.value.projectForPrivacy())
                        }
                    })
                }
            }
            val body = buildList {
                item.zones.takeIf(List<String>::isNotEmpty)?.let { add("Zones: ${it.joinToString { zone -> zone.humanize() }}") }
                item.summary?.shortSummary?.takeIf(String::isNotBlank)?.let(::add)
                add(if (item.hasBeenReviewed) "Reviewed" else "Not reviewed")
            }.joinToString(" • ")
            "activity:item:${item.id}" to NativeBrowserDetail(
                key = item.id,
                title = cameraDisplayName(item.camera, state),
                subtitle = "$objectLabel • $relative",
                body = body,
                errorMessage = state.review.actionErrorFor(item.id)?.message,
                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.REVIEW, item.id),
                actions = actions,
            )
        }
        val pageLabel = if (reviewed) "Reviewed" else "New"
        val count = visibleItems.size
        showMediaBrowser(
            surfaceKey = "activity:${if (reviewed) "reviewed" else "new"}",
            state = NativeBrowserUiState(
                title = "Activity",
                subtitle = when {
                    state.review.loading -> "Loading activity"
                    state.review.errorMessage != null -> state.review.errorMessage
                    state.review.queueActive -> "${state.review.queueTitle} • $count ${if (count == 1) "item" else "items"} in this review"
                    state.review.queueCompleted -> "Review complete"
                    else -> "$count ${pageLabel.lowercase()} ${if (count == 1) "item" else "items"} • ${state.review.filters.timeRange.displayName}"
                },
                tabs = activityTabs(state),
                tools = activityTools(state),
                rows = rows,
                details = details,
                preferredSelectionKey = state.review.selectedItemId?.takeIf { state.review.queueActive }?.let { "activity:item:$it" },
                // The first load may begin after this render's state snapshot was collected.
                loading = state.review.loading || (!state.review.loadedOnce &&
                    (viewModel.state.value.review.loading || viewModel.state.value.review.loadedOnce)),
                emptyTitle = if (state.review.loading) "Loading activity" else "No ${pageLabel.lowercase()} activity",
                emptyBody = if (reviewed) {
                    "Activity you review or finish playing will appear here"
                } else {
                    "New camera activity will appear here"
                },
            ),
        )
    }

    private fun retryReviewAction(item: ReviewItem, error: ReviewActionError) {
        if (error.itemId != item.id) return
        when (error.action) {
            ReviewAction.MARK_REVIEWED -> viewModel.setReviewReviewed(item, error.reviewed)
            ReviewAction.SAVE_CLIP -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "saving recordings") {
                viewModel.saveReviewClip(item)
            }
            ReviewAction.SAVE_ALL_ANGLES -> if (error.cameraNames.isEmpty()) showSaveAllAnglesDialog(item) else {
                runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "saving recordings") {
                    viewModel.saveReviewAllAngles(item, error.cameraNames)
                }
            }
        }
    }

    private fun activityTabs(state: Phase0UiState): List<NativeBrowserTab> {
        fun page(key: String, label: String, page: NativeActivityPage, enabled: Boolean = true): NativeBrowserTab {
            handlers[key] = {
                activityPage = page
                when (page) {
                    NativeActivityPage.NEW,
                    NativeActivityPage.REVIEWED,
                    -> viewModel.loadReview()
                    NativeActivityPage.HISTORY -> if (!currentState.history.loadedOnce) viewModel.loadHistory()
                    NativeActivityPage.SEARCH,
                    NativeActivityPage.MOTION,
                    -> Unit
                }
                render(currentState)
            }
            return NativeBrowserTab(key, label, activityPage == page, enabled)
        }
        handlers["activity:refresh"] = {
            when (activityPage) {
                NativeActivityPage.NEW,
                NativeActivityPage.REVIEWED,
                -> viewModel.loadReview()
                NativeActivityPage.HISTORY -> viewModel.loadHistory()
                NativeActivityPage.SEARCH -> viewModel.repeatActivitySearch(
                    activitySearchDraftFilters ?: state.activitySearch.filters,
                )
                NativeActivityPage.MOTION -> Unit
            }
        }
        handlers["activity:filter"] = ::showActivityFilterActions
        return buildList {
            add(page("activity:page:new", "New", NativeActivityPage.NEW))
            add(page("activity:page:reviewed", "Reviewed", NativeActivityPage.REVIEWED))
            add(page("activity:page:history", "History", NativeActivityPage.HISTORY))
            add(page("activity:page:search", "Search", NativeActivityPage.SEARCH))
            add(page(
                "activity:page:motion",
                "Motion",
                NativeActivityPage.MOTION,
                state.snapshot?.capabilities?.supports(FrigateFeature.MOTION_SEARCH) == true,
            ))
        }
    }

    private fun activityTools(state: Phase0UiState): List<NativeBrowserTool> {
        if (state.review.queueActive && activityPage in listOf(NativeActivityPage.NEW, NativeActivityPage.REVIEWED)) {
            handlers["activity:leave-queue"] = { viewModel.endReviewQueue(); viewModel.loadReview() }
            return listOf(NativeBrowserTool("activity:leave-queue", "All activity", "Leave this review"))
        }
        val options = NativeBrowserTool("activity:options", "Options").takeUnless {
            connectionsAccess(state.privacy) == ConnectionsAccess.UNAVAILABLE
        }
        handlers["activity:options"] = {
            runProtectedAction(PinScope.SETTINGS, "settings", ::showActivityOptions)
        }
        return when (activityPage) {
            NativeActivityPage.NEW -> {
                val count = state.review.unreviewedShownActivity().size
                handlers["activity:mark-all"] = { showMarkShownActivityReviewedConfirmation(count) }
                handlers["activity:watch"] = ::openVisualWatch
                handlers["activity:ask"] = ::openFrigateChat
                handlers["activity:local-search"] = ::showLocalActivitySearch
                listOfNotNull(
                    NativeBrowserTool("activity:filter", "Filter", state.review.filters.summaryWithoutStatus()),
                    if (viewModel.offersFullChat()) NativeBrowserTool("activity:ask", "Ask Frigate")
                    else NativeBrowserTool("activity:local-search", "Search by camera").takeIf {
                        state.snapshot?.capabilities?.get(FrigateFeature.CHAT)?.availability in setOf(
                            app.opah.tv.data.model.FrigateCapabilityAvailability.NOT_PERMITTED,
                            app.opah.tv.data.model.FrigateCapabilityAvailability.NOT_CONFIGURED,
                            app.opah.tv.data.model.FrigateCapabilityAvailability.AVAILABLE) &&
                            viewModel.localActivitySearchCameras().isNotEmpty()
                    },
                    NativeBrowserTool("activity:watch", "Watch for…").takeIf {
                        !state.privacy.guestModeActive && state.activeProfile?.withoutSignIn == false &&
                            state.snapshot?.capabilities?.supports(FrigateFeature.VISUAL_WATCH) == true &&
                            state.privacy.ownerRecognitionDisclosure == app.opah.tv.privacy.RecognitionDisclosure.SHOW_ALL
                    },
                    NativeBrowserTool(
                        "activity:mark-all",
                        if (state.review.markingAllReviewed) "Saving" else "Mark all reviewed",
                        if (count > 0) "$count new" else "Caught up",
                        enabled = count > 0 && !state.review.hasPendingWrite(),
                        primary = true,
                    ).takeUnless { state.privacy.guestModeActive },
                    NativeBrowserTool("activity:refresh", "Refresh", enabled = !state.review.loading),
                    options,
                )
            }
            NativeActivityPage.REVIEWED -> listOfNotNull(
                NativeBrowserTool("activity:filter", "Filter", state.review.filters.summaryWithoutStatus()),
                NativeBrowserTool("activity:refresh", "Refresh", enabled = !state.review.loading),
                options,
            )
            NativeActivityPage.HISTORY -> listOf(
                NativeBrowserTool("activity:refresh", "Refresh", enabled = !state.history.loading),
            )
            NativeActivityPage.SEARCH -> emptyList()
            NativeActivityPage.MOTION -> emptyList()
        }
    }

    private fun showLocalActivitySearch() {
        val cameras = viewModel.localActivitySearchCameras().sorted()
        if (cameras.isEmpty()) return
        showPagedChoices("Search by camera", "Show new activity from the past 24 hours", cameras.mapIndexed { i, camera ->
            Triple(i.toString(), cameraDisplayName(camera, currentState), "Show recent activity")
        }) { key ->
            val camera = key.toIntOrNull()?.let(cameras::getOrNull) ?: return@showPagedChoices
            if (camera in viewModel.localActivitySearchCameras()) {
                viewModel.applyReviewFilters(app.opah.tv.ui.ReviewFilters(severity = null, camera = camera))
                activityPage = NativeActivityPage.NEW
                render(currentState)
            }
        }
    }

    private fun openFrigateChat() {
        val start = currentState
        val location = currentLocation()
        fun active() = stateJob?.isActive == true && currentLocation() == location &&
            viewModel.state.value.privacy.epoch == start.privacy.epoch &&
            viewModel.state.value.activeProfile == start.activeProfile && viewModel.offersFullChat()
        if (!active()) { showLocalActivitySearch(); return }
        activity.lifecycleScope.launch {
            try {
                val service = viewModel.openFrigateChat()
                val setup = service.setup()
                val enabled = service.enabled(setup)
                if (!active()) return@launch
                var surface: NativeFrigateChat? = null
                val dialog = createDialog { surface?.close() }
                surface = NativeFrigateChat(activity, dialog, service, setup,
                    enter = { initial, done ->
                        showTextEntryDialog("Question", "Ask about cameras or activity", initial, onComplete = done)
                    },
                    chooseQuestion = { use ->
                        val examples = listOf("What happened in the past hour?", "Which cameras saw a person today?")
                        showChoiceDialog("Question", "Choose a question to edit", listOf(Triple("write", "Write a question", "")) +
                            examples.mapIndexed { i, value -> Triple(i.toString(), value, "") }) { key ->
                            if (active() && dialog.isShowing) use(key.toIntOrNull()?.let(examples::getOrNull).orEmpty())
                        }
                    },
                    confirm = { accept ->
                        showChoiceDialog("Enable tool-capable chat?", "Frigate can send camera and activity data to " + setup.provider +
                            ". It can change camera settings and start or stop a shared watch. Stop receiving ends the TV response only",
                            listOf(Triple("back", "Go back", ""), Triple("enable", "Enable for this account", ""))) {
                            if (it == "enable" && active() && dialog.isShowing) accept()
                        }
                    },
                    name = { cameraDisplayName(it, currentState) }, formatDateTime = ::formatDateTime,
                    open = { target ->
                        val played = active() && viewModel.playChatRecording(target.camera, target.time) {
                            active() && dialog.isShowing
                        }
                        if (played) activityPage = NativeActivityPage.HISTORY
                        played
                    })
                surface.show(enabled)
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) showLocalActivitySearch() }
        }
    }

    private fun openVisualWatch() {
        runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "opening the server watch") {
            val location = currentLocation()
            val origin = currentState.activeProfile
            val epoch = currentState.privacy.epoch
            fun active() = currentLocation() == location && currentState.activeProfile == origin &&
                currentState.privacy.epoch == epoch && !currentState.privacy.guestModeActive
            activity.lifecycleScope.launch {
                val service = try { viewModel.openVisualWatch() }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        if (active()) showReadingDialog("Watch for…", "", "Unlock all cameras and sign in as a Frigate administrator to review the shared watch")
                        return@launch
                    }
                if (!active()) return@launch
                var poll: Job? = null
                val dialog = createDialog { poll?.cancel() }
                val cameraLabel = { camera: String -> cameraDisplayName(camera, currentState) }
                showVisualWatchDialog(activity, dialog, service, cameraLabel,
                    draft = { options, submit ->
                        editVisualWatch(options, cameraLabel,
                            choose = { title, description, choices, done ->
                                if (dialog.isShowing && active()) showPagedChoices(title, description, choices, done)
                            },
                            enter = { initial, done ->
                                if (dialog.isShowing && active()) showTextEntryDialog("Watch for", "What should Frigate look for?", initial, onComplete = done)
                            }, submit = { if (dialog.isShowing && active()) submit(it) })
                    },
                    confirmCancel = { job, cancel ->
                        showChoiceDialog("Cancel this server watch?", cameraLabel(job.camera) + " • " + job.condition, listOf(
                            Triple("keep", "Keep watching", ""), Triple("cancel", "Cancel watch", "Stops this watch for everyone"),
                        )) { if (it == "cancel" && active() && dialog.isShowing) cancel() }
                    }, track = { poll = it })
            }
        }
    }

    private fun showActivityOptions() {
        if (route.destination != NativeDestination.ACTIVITY || connectionsAccess(currentState.privacy) != ConnectionsAccess.ALLOWED) return
        val enabled = currentState.settings.autoMarkReviewedAfterPlayback
        showChoiceDialog(
            title = "Mark activity reviewed after playback",
            explanation = "Change how Opah handles activity after you watch its recording",
            choices = listOf(
                Triple("manual", "Mark manually", if (!enabled) "Selected" else ""),
                Triple("auto", "Mark after playback", if (enabled) "Selected" else ""),
            ),
        ) { selection ->
            if (connectionsAccess(currentState.privacy) == ConnectionsAccess.ALLOWED) {
                viewModel.updateAutoMarkReviewedAfterPlayback(selection == "auto")
            }
        }
    }

    private fun showActivityFilterActions() {
        val filters = currentState.review.filters
        val selected = filters.severity
        val unreviewedShownCount = currentState.review.unreviewedShownActivity().size
        showChoiceDialog(
            "Show activity",
            "Choose the activity type, camera, object, area, and time",
            buildList {
                add(Triple("alerts", "Alerts", if (selected == app.opah.tv.data.model.ReviewSeverity.ALERT) "Selected" else ""))
                add(Triple("detections", "Detections", if (selected == app.opah.tv.data.model.ReviewSeverity.DETECTION) "Selected" else ""))
                add(Triple("motion", "Significant motion", if (selected == app.opah.tv.data.model.ReviewSeverity.SIGNIFICANT_MOTION) "Selected" else ""))
                add(Triple("all", "All activity", if (selected == null) "Selected" else ""))
                add(Triple("camera", "Camera", filters.camera?.let { cameraDisplayName(it, currentState) } ?: "All cameras"))
                add(Triple("label", "Object", filters.label?.humanize() ?: "All objects"))
                add(Triple("zone", "Area", filters.zone?.humanize() ?: "All areas"))
                add(Triple("time", "Time", filters.timeRange.displayName))
                add(Triple("clear", "Clear detailed filters", "Keep the selected activity type"))
                if (unreviewedShownCount > 0 && !currentState.review.queueActive) {
                    add(Triple("queue", "Review all new activity", "$unreviewedShownCount items"))
                }
                if (currentState.review.hasMore && !currentState.review.loadingMore) {
                    add(Triple("more", "Load more", "More activity is available"))
                }
            },
        ) { choice ->
            when (choice) {
                "alerts" -> viewModel.updateReviewSeverity(app.opah.tv.data.model.ReviewSeverity.ALERT)
                "detections" -> viewModel.updateReviewSeverity(app.opah.tv.data.model.ReviewSeverity.DETECTION)
                "motion" -> viewModel.updateReviewSeverity(app.opah.tv.data.model.ReviewSeverity.SIGNIFICANT_MOTION)
                "all" -> viewModel.updateReviewSeverity(null)
                "camera" -> showReviewCameraFilter()
                "label" -> showReviewLabelFilter()
                "zone" -> showReviewZoneFilter()
                "time" -> showReviewTimeFilter()
                "clear" -> viewModel.applyReviewFilters(
                    filters.copy(
                        camera = null,
                        label = null,
                        zone = null,
                        timeRange = ReviewTimeRange.LAST_DAY,
                        reviewStatus = ReviewStatusFilter.ALL,
                    ),
                )
                "queue" -> {
                    activityPage = NativeActivityPage.NEW
                    viewModel.startReviewQueue()
                    render(viewModel.state.value)
                }
                "more" -> viewModel.loadMoreReview()
            }
        }
    }

    private fun showMarkShownActivityReviewedConfirmation(count: Int) {
        if (count <= 0 || currentState.review.hasPendingWrite()) return
        showChoiceDialog(
            title = "Mark $count ${if (count == 1) "item" else "items"} reviewed?",
            explanation = "This updates the new activity currently shown in Frigate",
            choices = listOf(
                Triple("cancel", "Keep as new", "Nothing changes"),
                Triple("confirm", "Mark reviewed", "You can change individual items later"),
            ),
        ) { choice ->
            if (choice == "confirm") viewModel.markAllShownActivityReviewed()
        }
    }

    private fun showReviewCameraFilter() {
        val selected = currentState.review.filters.camera
        val choices = listOf(Triple("__all__", "All cameras", if (selected == null) "Selected" else "")) +
            currentState.snapshot?.cameras.orEmpty().map { camera ->
                Triple(camera.name, camera.displayName, if (selected == camera.name) "Selected" else "")
            }
        showChoiceDialog("Choose camera", "Only show activity from one camera", choices) { value ->
            viewModel.applyReviewFilters(currentState.review.filters.copy(camera = value.takeUnless { it == "__all__" }))
        }
    }

    private fun showReviewLabelFilter() {
        val selected = currentState.review.filters.label
        val choices = listOf(Triple("__all__", "All objects", if (selected == null) "Selected" else "")) +
            currentState.review.knownLabels.sorted().map { label ->
                Triple(label, label.humanize(), if (selected == label) "Selected" else "")
            }
        showChoiceDialog("Choose object", "Filter using object labels already seen by this TV", choices) { value ->
            viewModel.applyReviewFilters(currentState.review.filters.copy(label = value.takeUnless { it == "__all__" }))
        }
    }

    private fun showReviewZoneFilter() {
        val selected = currentState.review.filters.zone
        val choices = listOf(Triple("__all__", "All areas", if (selected == null) "Selected" else "")) +
            currentState.review.knownZones.sorted().map { zone ->
                Triple(zone, zone.humanize(), if (selected == zone) "Selected" else "")
            }
        showChoiceDialog("Choose area", "Filter using Frigate zones already seen by this TV", choices) { value ->
            viewModel.applyReviewFilters(currentState.review.filters.copy(zone = value.takeUnless { it == "__all__" }))
        }
    }

    private fun showReviewTimeFilter() {
        val selected = currentState.review.filters.timeRange
        showChoiceDialog(
            "Choose recent period",
            "How far back Activity should look",
            ReviewTimeRange.entries.map { range ->
                Triple(range.name, range.displayName, if (selected == range) "Selected" else "")
            },
        ) { value ->
            viewModel.applyReviewFilters(currentState.review.filters.copy(timeRange = ReviewTimeRange.valueOf(value)))
        }
    }

    private fun showSaveAllAnglesDialog(item: ReviewItem, selectedCameraNames: Set<String> = setOf(item.camera)) {
        val cameras = currentState.snapshot?.cameras.orEmpty()
        if (cameras.isEmpty()) return
        val selected = selectedCameraNames.intersect(cameras.mapTo(linkedSetOf(), Camera::name)) + item.camera
        val displayNames = cameras.associate { it.name to it.displayName }
        val choices = buildList {
            add(
                Triple(
                    "__save__",
                    "Save ${selected.size} ${if (selected.size == 1) "angle" else "angles"}",
                    selected.joinToString(" • ") { displayNames[it] ?: it },
                ),
            )
            cameras.forEach { camera ->
                if (camera.name == item.camera) {
                    add(Triple("required:${camera.name}", camera.displayName, "Current camera • always included"))
                } else {
                    add(
                        Triple(
                            "camera:${camera.name}",
                            camera.displayName,
                            if (camera.name in selected) "Included • select to remove" else "Not included • select to add",
                        ),
                    )
                }
            }
        }
        showChoiceDialog(
            "Save all angles",
            "Choose cameras covering the same moment",
            choices,
        ) { choice ->
            when {
                choice == "__save__" -> runProtectedAction(
                    PinScope.ADMINISTRATIVE_ACTIONS,
                    "saving recordings",
                ) { viewModel.saveReviewAllAngles(item, selected) }
                choice.startsWith("camera:") -> {
                    val cameraName = choice.removePrefix("camera:")
                    showSaveAllAnglesDialog(
                        item,
                        if (cameraName in selected) selected - cameraName else selected + cameraName,
                    )
                }
                choice.startsWith("required:") -> showSaveAllAnglesDialog(item, selected)
            }
        }
    }

    private fun showActivityHistory(state: Phase0UiState) {
        if (!state.history.loadedOnce && !state.history.loading) viewModel.loadHistory()
        val cameraName = state.history.cameraName
        val cameraLabel = cameraName?.let { cameraDisplayName(it, state) } ?: "Camera"
        val hourStart = state.history.hourStartSeconds
        val slots = if (hourStart != null) {
            historySlots(hourStart, state.history.segments, System.currentTimeMillis() / 1_000.0)
        } else {
            emptyList()
        }
        val rows = slots.map { slot ->
            val key = nativeHistoryRowKey(cameraName, slot)
            action(
                key = key,
                title = "${formatTime(slot.startTime)}–${formatTime(slot.endTime)}",
                description = if (slot.available) "Recording available" else "No recording in this period",
                value = if (slot.available) "Play" else "Unavailable",
                enabled = slot.available,
            ) { viewModel.playHistorySlot(slot) }
        }
        val details = slots.map { slot ->
            val key = nativeHistoryRowKey(cameraName, slot)
            val motion = state.history.motion
                .filter { it.startTime >= slot.startTime && it.startTime < slot.endTime }
                .sumOf { it.motion }
            key to NativeBrowserDetail(
                key = key,
                title = cameraLabel,
                subtitle = "${formatDate(slot.startTime)} • ${formatTime(slot.startTime)}–${formatTime(slot.endTime)}",
                body = if (slot.available) "Recording available • ${motion.toInt()} motion points" else "Frigate reported no recording for this period",
                actions = buildList {
                    add(action("$key:play", "Play this period", enabled = slot.available) { viewModel.playHistorySlot(slot) })
                    if (cameraName != null && slot.available) {
                        add(action("$key:motion", "Find motion near here") {
                            viewModel.startMotionSearch(cameraName, slot.startTime)
                            activityPage = NativeActivityPage.MOTION
                            render(currentState)
                        })
                    }
                },
            )
        }.toMap()
        handlers["activity:history:camera"] = ::showHistoryCameraChoices
        handlers["activity:history:date"] = { showHistoryDateChoices() }
        handlers["activity:history:earlier"] = { viewModel.moveHistoryHour(-1) }
        handlers["activity:history:later"] = { viewModel.moveHistoryHour(1) }
        showMediaBrowser(
            "activity:history",
            NativeBrowserUiState(
                title = "Activity",
                subtitle = when {
                    state.history.loading -> "Loading recording history"
                    state.history.errorMessage != null -> state.history.errorMessage
                    hourStart != null -> "$cameraLabel • ${formatDate(hourStart)} • ${formatTime(hourStart)}"
                    else -> "Choose a camera to browse recordings"
                },
                tabs = activityTabs(state),
                tools = listOf(
                    NativeBrowserTool("activity:history:camera", "Camera", cameraLabel, field = true),
                    NativeBrowserTool("activity:history:date", "Date & time", enabled = !state.history.loading),
                    NativeBrowserTool("activity:history:earlier", "Earlier", enabled = !state.history.loading),
                    NativeBrowserTool("activity:history:later", "Later", enabled = !state.history.loading &&
                        hourStart != null && hourStart + 3_600.0 <= System.currentTimeMillis() / 1_000.0),
                    NativeBrowserTool("activity:refresh", "Refresh", enabled = !state.history.loading),
                ),
                rows = rows,
                details = details,
                loading = state.history.loading || (!state.history.loadedOnce &&
                    (viewModel.state.value.history.loading || viewModel.state.value.history.loadedOnce)),
                emptyTitle = if (state.history.loading) "Loading history" else "No recording periods found",
                emptyBody = "Choose another camera or hour",
            ),
        )
    }

    private fun showHistoryCameraChoices() {
        val cameras = viewModel.historyCameras()
        showChoiceDialog(
            "History camera",
            "Choose which camera recording history to browse",
            cameras.map { camera -> Triple(camera.name, camera.displayName, if (camera.name == currentState.history.cameraName) "Selected" else "") },
        ) { cameraName -> viewModel.loadHistory(cameraName) }
    }

    private fun showMomentCameras(request: PlaybackRequest, selected: Double) {
        val choices = viewModel.historyCameras().filter { it.name != request.cameraName }
        if (choices.isEmpty()) return
        showChoiceDialog(
            "Switch camera",
            historyMomentLabel(selected),
            choices.map { Triple(it.name, it.displayName, "") },
            preview = { camera -> viewModel.historyPreview(request, camera, selected) },
        ) { camera ->
            val label = choices.first { it.name == camera }.displayName
            switchMoment(request, camera, label, selected)
        }
    }

    private fun switchMoment(request: PlaybackRequest, camera: String, label: String, selected: Double) {
        historySwitch?.cancel()
        val epoch = currentState.privacy.epoch
        val loading = createDialog()
        loading.setContentView(dialogButton("Checking recordings…   Back to cancel") { loading.cancel() })
        loading.setOnCancelListener { historySwitch?.cancel() }
        loading.show()
        historySwitch = activity.lifecycleScope.launch {
            val result = try {
                runCatching { viewModel.switchHistoryCamera(request, camera, selected) }
            } finally {
                loading.dismiss()
            }
            if (!isActive || viewModel.state.value.playback !== request || currentState.privacy.epoch != epoch ||
                viewModel.historyCameras().none { it.name == camera } ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            ) return@launch
            if (result.isFailure) {
                showReadingDialog("Couldn’t check recordings", "Try switching cameras again", label)
                return@launch
            }
            val gap = result.getOrNull() ?: return@launch
            showChoiceDialog(
                "No recording on $label",
                historyMomentLabel(gap.selected),
                buildList {
                    gap.next?.let { add(Triple("next", "Play next recording", historyMomentLabel(it))) }
                    add(Triple("choose", "Choose another camera", "Keep this time"))
                    add(Triple("stay", "Stay on ${request.title}", "Keep this time"))
                },
            ) { choice ->
                when (choice) {
                    "next" -> gap.next?.let { switchMoment(request, camera, label, it) }
                    "choose" -> showMomentCameras(request, selected)
                }
            }
        }
    }

    private var trackingLoad: Job? = null

    private fun openHistoryTracking(request: PlaybackRequest) {
        val surface = activePlayback ?: return
        val existing = surface.historyTracking
        if (existing != null) {
            showTrackingMenu(surface, existing)
            return
        }
        if (trackingLoad?.isActive == true) return
        trackingLoad = activity.lifecycleScope.launch {
            val data = try { viewModel.loadHistoryTracking(request) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (activePlayback === surface) android.widget.Toast.makeText(activity, "Could not load tracking for this recording", android.widget.Toast.LENGTH_LONG).show()
                    return@launch
                }
            if (activePlayback !== surface || currentState.playback !== request) return@launch
            if (data.moments.isEmpty()) {
                showReadingDialog("Tracking", request.title, "Frigate has no saved tracking moments in this recording")
                return@launch
            }
            surface.showHistoryTracking(data)
            surface.historyTracking?.let { showTrackingMenu(surface, it) }
        }
    }

    private fun showTrackingMenu(surface: NativePlaybackSurface, layer: NativeHistoryTracking) {
        if (surface !== activePlayback || surface.historyTracking !== layer) return
        val data = layer.data
        val moments = layer.recordingMoments
        val limited = if (data.limited) " • Most recent results" else ""
        val geometry = if (data.config?.width != null && data.config.height != null && moments.any { it.box != null })
            "Boxes appear at observed frames" else "Lifecycle markers only"
        showChoiceDialog("Tracking", "${moments.size} saved moments$limited • $geometry", buildList {
            add(Triple("watch", "Return to recording", ""))
            if (moments.isNotEmpty()) add(Triple("moments", "Lifecycle moments", "Go to an observation"))
            add(Triple("timing", "Annotation timing", "${layer.offsetMillis} ms"))
            add(Triple("hide", "Hide tracking", ""))
        }) { choice ->
            if (surface !== activePlayback || surface.historyTracking !== layer) return@showChoiceDialog
            when (choice) {
                "moments" -> {
                    val rows = moments.mapIndexed { index, moment ->
                        val description = moment.label + (moment.attribute?.let { " • $it" } ?: "")
                        Triple(index.toString(), historyMomentLabel(moment.timestamp + layer.offsetMillis / 1000.0),
                            description + " • " + moment.kind.replace('_', ' '))
                    }
                    showPagedChoices("Lifecycle moments", "Choose a saved observation", rows) { index ->
                        val time = moments[index.toInt()].timestamp + layer.offsetMillis / 1000.0
                        if (surface === activePlayback && surface.historyTracking === layer && !surface.seekHistoryObservation(time)) {
                            android.widget.Toast.makeText(activity, "No recording at this observation", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
                "timing" -> showTrackingTiming(surface, layer)
                "hide" -> surface.clearHistoryTracking()
            }
        }
    }

    private fun showTrackingTiming(surface: NativePlaybackSurface, layer: NativeHistoryTracking) {
        val original = layer.data.config?.offsetMillis ?: 0
        val delta = layer.offsetMillis.toLong() - original
        val rows = buildList {
            if (delta > -3000) add(Triple("earlier", "100 ms earlier", ""))
            if (delta < 3000) add(Triple("later", "100 ms later", ""))
            add(Triple("reset", "Use camera setting", "$original ms"))
            add(Triple("done", "Done", "Return to recording"))
        }
        showChoiceDialog("Annotation timing", "${layer.offsetMillis} ms • Applies to this playback", rows) { key ->
            if (surface !== activePlayback || surface.historyTracking !== layer || key == "done") return@showChoiceDialog
            layer.offsetMillis = when (key) {
                "earlier" -> (layer.offsetMillis.toLong() - 100).coerceAtLeast(Int.MIN_VALUE.toLong()).toInt()
                "later" -> (layer.offsetMillis.toLong() + 100).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                else -> original
            }
            showTrackingTiming(surface, layer)
        }
    }

    private fun showMomentShare(request: PlaybackRequest, selected: Double) {
        showChoiceDialog(
            "Share ${request.title} • ${historyMomentLabel(selected)}",
            "The recipient needs access to this server and camera",
            listOf(Triple("share", "Share link", ""), Triple("read", "Show link", "")),
        ) { choice ->
            val link = viewModel.historyLink(request, selected) ?: return@showChoiceDialog
            if (choice == "share") {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                if (runCatching { activity.startActivity(Intent.createChooser(send, "Share time")) }.isSuccess) {
                    return@showChoiceDialog
                }
            }
            showReadingDialog("Recording link", "Open this link on a device with access to the camera", link)
        }
    }

    private fun openPlusFrame(surface: NativePlaybackSurface, request: PlaybackRequest, selected: Double) {
        var task: Job? = null
        val dialog = createDialog { task?.cancel() }
        showPlusFrameDialog(activity, dialog, request.title, selected, prepare = {
            viewModel.preparePlusFrame(request, selected) {
                dialog.isShowing && activePlayback === surface && surface.isPausedAt(selected) &&
                    activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            }
        }, loadPicture = { frame ->
            viewModel.historyPreview(request, frame.camera, frame.epochMillis / 1000.0, 540)
        }, track = { task = it })
    }

    private fun showMomentRange(request: PlaybackRequest, selected: Double, forReplay: Boolean = false) {
        val clock = request.historyClock ?: return
        val first = request.recordingStartTime?.toLong() ?: return
        val last = request.recordingEndTime?.toLong() ?: return
        if (last <= first) return
        val here = selected.toLong().coerceIn(first, last)
        var range = historyRange ?: HistoryRange(first, last)
        var timeLapse = false
        var preset: app.opah.tv.data.NamedExportPreset? = null
        var inspection: Job? = null
        var picker: Dialog? = null
        val dialog = createDialog { inspection?.cancel(); picker?.dismiss() }
        val summary = TextView(activity).apply {
            textSize = 15f
            setTextColor(NativeTheme.palette.secondaryText)
            setPadding(0, activity.dp(8), 0, activity.dp(8))
        }
        val start = dialogButton("") {}
        val end = dialogButton("") {}
        val applyRange = dialogButton(if (forReplay) "Review replay" else "Export range") {
            dialog.dismiss()
            if (forReplay) {
                val camera = request.cameraName
                if (camera != null && currentState.playback === request) {
                    showDebugReplay(ReplaySource.Recording(camera, range.start, range.end))
                }
            } else runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "saving recordings") {
                viewModel.saveHistoryRange(request, range, timeLapse, preset)
            }
        }
        fun describe(footage: Boolean, gaps: Boolean) {
            applyRange.isEnabled = footage
            applyRange.alpha = if (footage) 1f else 0.5f
            val gapLabel = if (gaps) " • Gaps will be skipped" else ""
            val result = if (forReplay) "Review before starting on Frigate"
                else listOfNotNull(preset?.description, "Save to Clips on Frigate").joinToString(" • ")
            summary.text = if (footage) {
                "${range.duration / 60} min ${range.duration % 60} sec$gapLabel • $result"
            } else "No recording in this range"
        }
        fun refresh() {
            inspection?.cancel()
            start.text = start.context.getString(R.string.range_start_value, historyMomentLabel(range.start.toDouble()))
            end.text = end.context.getString(R.string.range_end_value, historyMomentLabel(range.end.toDouble()))
            historyRange = range
            if (range.start >= first && range.end <= last && range.duration > 0) {
                describe(range.hasFootage(clock.segments), range.hasGaps(clock.segments))
                return
            }
            applyRange.isEnabled = false
            applyRange.alpha = 0.5f
            when {
                range.end <= range.start -> summary.text = summary.context.getString(R.string.tv_choose_an_end_after_the_start)
                range.end > System.currentTimeMillis() / 1000 -> summary.text = summary.context.getString(R.string.tv_choose_an_end_in_the_past)
                else -> {
                    val selection = range
                    summary.text = summary.context.getString(R.string.tv_checking_available_recordings)
                    inspection = activity.lifecycleScope.launch {
                        delay(220)
                        try {
                            val coverage = viewModel.inspectHistoryExport(request, selection)
                            if (dialog.isShowing && selection == range) describe(coverage.hasFootage, coverage.hasGaps)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (dialog.isShowing && selection == range) summary.text = summary.context.getString(R.string.tv_could_not_check_recordings_choose_the_dates_again)
                        }
                    }
                }
            }
        }
        fun editDate(editStart: Boolean) {
            val initial = if (editStart) range.start else range.end
            chooseRecordingTime(activity, initial, java.util.TimeZone.getDefault(),
                show = { child -> if (dialog.isShowing) { picker = child; child.show() } },
                onSkippedTime = { summary.text = summary.context.getString(R.string.tv_the_clock_skips_that_time_choose_another_time) },
                onTime = { value ->
                    range = if (editStart) range.copy(start = value) else range.copy(end = value)
                    refresh()
                }, use24HourClock = true)
        }
        fun setHere(isStart: Boolean) {
            range = if (isStart) {
                val value = here.coerceAtMost(last - 1)
                HistoryRange(value, maxOf(value + 1, range.end))
            } else {
                val value = here.coerceAtLeast(first + 1)
                HistoryRange(minOf(range.start, value - 1), value)
            }
            refresh()
        }
        listOf(start, end).forEach { row ->
            row.setOnClickListener { setHere(row === start) }
            row.setOnKeyListener { _, code, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val direction = when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -1
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                    else -> return@setOnKeyListener false
                }
                val step = when {
                    event.repeatCount >= 18 -> 60L
                    event.repeatCount >= 4 -> 10L
                    else -> 1L
                }
                val earliest = minOf(first, range.start, range.end - 1)
                val latest = maxOf(last, range.end, range.start + 1)
                range = range.adjust(row === start, direction * step, earliest, latest)
                refresh()
                true
            }
        }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(16), activity.dp(20), activity.dp(16))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = context.getString(R.string.range_action_title, context.getString(if (forReplay) R.string.debug_selected_range else R.string.export_selected_range), request.title)
                textSize = 20f
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                text = context.getString(R.string.range_adjust_hint, historyMomentLabel(selected))
                textSize = 14f
                setTextColor(NativeTheme.palette.secondaryText)
            })
            addView(start, activity.dp(500), activity.dp(42))
            addView(end, activity.dp(500), activity.dp(42))
            if (!BuildConfig.DOCUMENTATION_MODE) {
                addView(dialogButton("Change dates and times") {
                    showChoiceDialog("Change dates and times", "", listOf(
                        Triple("start", "Start", historyMomentLabel(range.start.toDouble())),
                        Triple("end", "End", historyMomentLabel(range.end.toDouble())),
                    )) { editDate(it == "start") }
                }, activity.dp(500), activity.dp(42))
            }
            if (!forReplay && currentState.snapshot?.capabilities?.supports(FrigateFeature.CUSTOM_EXPORTS) == true) {
                val speed = dialogButton("Speed • Original") {}
                speed.setOnClickListener {
                    val speeds = mutableListOf(
                        Triple("original", "Original speed", "Keep the recorded timing"),
                        Triple("time-lapse", "Time-lapse", "Save a faster, silent video"),
                    )
                    if (viewModel.offersExportPresets()) speeds.add(Triple("saved", "Saved presets", "Use settings saved on this TV"))
                    showChoiceDialog("Export speed", "", speeds) { choice ->
                        if (choice == "saved") {
                            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "choosing an export preset") {
                                showExportPresets { chosen ->
                                    if (dialog.isShowing && currentState.playback === request) {
                                        preset = chosen
                                        timeLapse = false
                                        speed.text = speed.context.getString(R.string.range_preset_value, chosen.name)
                                        refresh()
                                        speed.requestFocus()
                                    }
                                }
                            }
                        } else {
                            preset = null
                            timeLapse = choice == "time-lapse"
                            speed.text = if (timeLapse) "Speed • Time-lapse" else "Speed • Original"
                            refresh()
                            speed.requestFocus()
                        }
                    }
                }
                addView(speed, activity.dp(500), activity.dp(42))
            }
            addView(summary)
            addView(LinearLayout(activity).apply {
                addView(dialogButton("Set start here") { setHere(true) })
                addView(dialogButton("Set end here") { setHere(false) })
                addView(applyRange)
            })
        }
        refresh()
        dialog.setContentView(panel)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.show()
        start.requestFocus()
    }

    private fun showHistoryDateChoices(
        anchorMillis: Long = currentState.history.hourStartSeconds?.let { (it * 1_000).toLong() }
            ?: System.currentTimeMillis(),
    ) {
        val now = System.currentTimeMillis()
        val zone = java.util.TimeZone.getDefault()
        val dates = historyDateChoices(anchorMillis, now, zone)
        if (dates.isEmpty()) return
        val today = historyDateChoices(now, now, zone).first()
        val yesterday = shiftHistoryDate(today, -1, zone)
        val selectedDate = currentState.history.hourStartSeconds?.let {
            historyDateChoices((it * 1_000).toLong(), now, zone).firstOrNull()
        }
        val choices = buildList {
            if (dates.first() != today) add(Triple("today", "Today", "Jump to today's recordings"))
            dates.forEach { day ->
                val label = when (day) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> DateFormat.getDateInstance(DateFormat.FULL).apply { timeZone = zone }.format(Date(day))
                }
                add(Triple("history:date:$day", label, if (day == selectedDate) "Selected date" else "Choose an hour"))
            }
            if (shiftHistoryDate(dates.last(), -1, zone) >= 0L) {
                add(Triple("older", "Earlier dates", "Previous seven days"))
            }
            if (dates.first() != today) add(Triple("newer", "More recent dates", "Next seven days"))
        }
        showChoiceDialog("Recording date", "Choose a date in ${zone.id.replace('_', ' ')}", choices) { choice ->
            when (choice) {
                "today" -> showHistoryHourChoices(today)
                "older" -> showHistoryDateChoices(shiftHistoryDate(dates.last(), -1, zone))
                "newer" -> showHistoryDateChoices(shiftHistoryDate(dates.first(), 7, zone))
                else -> choice.removePrefix("history:date:").toLongOrNull()?.let(::showHistoryHourChoices)
            }
        }
    }

    private fun showHistoryHourChoices(dayMillis: Long) {
        val zone = java.util.TimeZone.getDefault()
        val hours = historyHourChoices(dayMillis, System.currentTimeMillis(), zone)
        val date = DateFormat.getDateInstance(DateFormat.FULL).apply { timeZone = zone }.format(Date(dayMillis))
        showChoiceDialog(
            "Recording time",
            "$date • ${zone.id.replace('_', ' ')}",
            hours.map { hour -> Triple("history:hour:${hour.startMillis}", hour.label, hour.zoneLabel) } +
                Triple("date", "Choose another date", "Return to dates"),
        ) { choice ->
            if (choice == "date") {
                showHistoryDateChoices(dayMillis)
            } else {
                choice.removePrefix("history:hour:").toLongOrNull()?.let { selected ->
                    // Recheck against the current clock before asking the existing history loader.
                    if (selected <= System.currentTimeMillis()) {
                        viewModel.loadHistory(currentState.history.cameraName, selected / 1_000.0)
                    }
                }
            }
        }
    }

    private fun showActivitySearch(state: Phase0UiState) {
        val search = state.activitySearch
        val triggerCameras = viewModel.triggerCameras().mapTo(mutableSetOf()) { it.name }
        val filters = activitySearchDraftFilters ?: search.filters
        val capability = state.snapshot?.capabilities?.get(FrigateFeature.SEMANTIC_SEARCH)
        val available = capability?.available == true
        val resultRows = search.results.map { event ->
            val key = "activity:search:event:${event.id}"
            action(
                key = key,
                title = cameraDisplayName(event.camera, state),
                description = "${event.label.humanize()} • ${formatDateTime(event.startTime)}",
                value = if (event.hasClip) "Play" else "Details",
                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.SEARCH, event.id),
            ) {
                if (event.hasClip) viewModel.playSearchEvent(event) else activeBrowser?.focusDetailActions()
            }
        }
        val resultDetails = search.results.associate { event ->
            val key = "activity:search:event:${event.id}"
            key to NativeBrowserDetail(
                key = event.id,
                title = event.label.humanize(),
                subtitle = "${cameraDisplayName(event.camera, state)} • ${formatDateTime(event.startTime)}",
                body = buildList {
                    when (event.matchedScope) {
                        EventSearchScope.IMAGES -> add("Matched the image")
                        EventSearchScope.DESCRIPTIONS -> add("Matched the description")
                        else -> Unit
                    }
                    event.subLabel?.takeIf(String::isNotBlank)?.let { add(it.humanize()) }
                    event.description?.takeIf(String::isNotBlank)?.let(::add)
                    if (event.zones.isNotEmpty()) add("Zones: ${event.zones.joinToString { it.humanize() }}")
                    event.recognizedLicensePlate?.let { add("Plate: $it") }
                }.joinToString(" • "),
                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.SEARCH, event.id),
                actions = buildList {
                    add(action("$key:play", "Play recording", enabled = event.hasClip) { viewModel.playSearchEvent(event) })
                    add(action("$key:history", "Open recording history") {
                        viewModel.openHistoryAt(event.camera, event.startTime)
                        activityPage = NativeActivityPage.HISTORY
                        render(currentState)
                    })
                    if (!state.privacy.guestModeActive &&
                        state.privacy.ownerRecognitionDisclosure == app.opah.tv.privacy.RecognitionDisclosure.SHOW_ALL &&
                        state.snapshot?.capabilities?.supports(FrigateFeature.EVENT_METADATA_EDIT) == true) {
                        add(action("$key:edit", "Edit details") {
                            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "editing activity details") { editEventDetails(event) }
                        })
                    }
                    if (event.camera in triggerCameras && (event.objectType == null || event.objectType == "object")) {
                        add(action("$key:trigger", "Create trigger from image") {
                            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "creating an activity trigger") {
                                showTriggerAuthoring(event.camera, app.opah.tv.data.TriggerDraft("",event.id,event.startTime))
                            }
                        })
                    }
                },
            )
        }
        handlers["activity:search:query"] = { showSearchTextDialog(search.query) }
        handlers["activity:search:filters"] = ::showActivitySearchFilters
        handlers["activity:search:suggestions"] = ::showSearchSuggestions
        handlers["activity:search:recent"] = ::showRecentActivitySearches
        handlers["activity:search:more"] = { viewModel.loadMoreActivitySearch() }
        handlers["activity:search:trigger"] = {
            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "creating an activity trigger") {
                val choices = viewModel.triggerCameras().map { Triple(it.name,it.displayName,"") }
                if (choices.isNotEmpty()) showPagedChoices("Create trigger from search", "Choose the camera to watch", choices) {
                    showTriggerAuthoring(it,app.opah.tv.data.TriggerDraft("",search.query.trim()))
                }
            }
        }
        val filterCount = filters.activeFilterCount()
        val tools = if (available) buildList {
            add(
                NativeBrowserTool(
                    key = "activity:search:query",
                    label = "Search activity",
                    value = search.searchDescription.ifBlank { "Describe what you want to find" },
                    field = true,
                    primary = true,
                ),
            )
            add(
                NativeBrowserTool(
                    "activity:search:filters",
                    if (filterCount == 0) "Filters" else "Filters ($filterCount)",
                ),
            )
            add(NativeBrowserTool("activity:search:suggestions", "Ideas"))
            if (triggerCameras.isNotEmpty() && search.searchedOnce && !search.isSimilaritySearch && search.query.isNotBlank()) {
                add(NativeBrowserTool("activity:search:trigger", "Create trigger"))
            }
            if (state.settings.recentActivitySearches.isNotEmpty()) {
                add(NativeBrowserTool("activity:search:recent", "Recent"))
            }
        } else {
            emptyList()
        }
        val moreRow = if (available && (search.hasMore || search.loadingMore)) {
            listOf(
                action(
                    "activity:search:more",
                    if (search.loadingMore) "Loading more results" else "Load more results",
                    "Continue this search",
                    enabled = !search.loadingMore,
                ) { viewModel.loadMoreActivitySearch() },
            )
        } else {
            emptyList()
        }
        val rows = resultRows + moreRow
        val details = resultDetails + if (moreRow.isNotEmpty()) {
            mapOf(
                "activity:search:more" to NativeBrowserDetail(
                    key = "search-more",
                    title = "More results",
                    subtitle = "Continue the current search",
                ),
            )
        } else {
            emptyMap()
        }
        val unavailableMessage = when (capability?.availability) {
            FrigateCapabilityAvailability.NOT_CONFIGURED -> "Activity search is not turned on in Frigate"
            FrigateCapabilityAvailability.NOT_PERMITTED -> "This Frigate account cannot use activity search"
            FrigateCapabilityAvailability.NOT_SUPPORTED -> "This Frigate server does not offer activity search"
            else -> "Activity search is not available from this server"
        }
        showMediaBrowser(
            "activity:search",
            NativeBrowserUiState(
                title = "Activity",
                subtitle = when {
                    !available -> unavailableMessage
                    search.searching -> if (search.isSimilaritySearch) "Finding similar activity" else "Searching Frigate"
                    search.errorMessage != null -> search.errorMessage
                    search.searchedOnce -> buildString {
                        append("${search.results.size} ${if (search.results.size == 1) "result" else "results"}")
                        append(if (search.isSimilaritySearch) " • ${search.searchDescription}" else " for ${search.query.ifBlank { "activity" }}")
                        filters.summary(state).takeIf(String::isNotBlank)?.let { append(" • $it") }
                    }
                    else -> "Search descriptions, objects, people, plates, and more"
                },
                tabs = activityTabs(state),
                tools = tools,
                rows = rows,
                details = details,
                loading = available && search.searching,
                emptyTitle = when {
                    !available -> "Search unavailable"
                    search.searching -> "Searching"
                    search.searchedOnce -> if (search.isSimilaritySearch) "No similar activity" else "No matching activity"
                    else -> "Start a search"
                },
                emptyBody = if (available) {
                    if (search.isSimilaritySearch) "Try another activity item or change the filters"
                    else if (search.searchedOnce && search.filters.scope == EventSearchScope.DESCRIPTIONS) "No matching indexed descriptions. Try Images or change the filters"
                    else "Enter a search or choose a suggestion"
                } else {
                    unavailableMessage
                },
            ),
        )
    }

    private fun editEventDetails(event: app.opah.tv.data.model.SearchEvent) {
        val start = currentState
        fun stillVisible() = !activity.isFinishing && !activity.isDestroyed &&
            route.destination == NativeDestination.ACTIVITY && activityPage == NativeActivityPage.SEARCH &&
            currentState.privacy.epoch == start.privacy.epoch && currentState.activeProfile == start.activeProfile &&
            currentState.activitySearch.results.any { it.id == event.id && it.camera == event.camera }
        fun feedback(message: String) {
            if (stillVisible()) android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show()
        }
        activity.lifecycleScope.launch {
            val editor = try {
                viewModel.prepareEventEditor(event)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                feedback(error.toOpahFailure().userMessage)
                return@launch
            }
            if (editor == null || !stillVisible()) return@launch
            val service = editor.processing
            val processing = try { service?.review() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            if (!stillVisible()) return@launch
            val current = editor.current
            val fields = EventMetadataField.entries.map { field ->
                Triple(field.name, field.label, field.value(current).ifBlank { "Empty" })
            } + when {
                processing == null -> emptyList()
                processing.receipt != null -> listOf(Triple("processing", "Check requested description", processing.receipt.kind.title))
                else -> processing.choices.map { Triple("processing-" + it.name, it.title, "") }
            }
            showChoiceDialog("Edit details", cameraDisplayName(event.camera, currentState), fields) { key ->
                if (key.startsWith("processing") && service != null && processing != null) {
                    val kind = processing.choices.singleOrNull { key == "processing-" + it.name }
                    NativeEventProcessing(service,activity.lifecycleScope,cameraDisplayName(event.camera,currentState),
                        ::stillVisible,{ title, detail, rows, done -> showChoiceDialog(title, detail, rows, onComplete = done) },
                        ::feedback).open(processing,kind)
                    return@showChoiceDialog
                }
                val field = EventMetadataField.valueOf(key)
                showTextEntryDialog(field.label, "Leave empty to clear the saved value", field.value(current),
                    multiline = field == EventMetadataField.DESCRIPTION) { value ->
                    activity.lifecycleScope.launch {
                        try {
                            feedback(editor.save(field, value))
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            feedback(error.toOpahFailure().userMessage)
                        }
                    }
                }
            }
        }
    }

    private fun showSearchTextDialog(initial: String) {
        showTextEntryDialog("Search activity", "Describe what you want to find", initial) { query ->
            if (query.isNotBlank()) {
                val filters = activitySearchDraftFilters ?: currentState.activitySearch.filters
                activitySearchDraftFilters = filters
                viewModel.searchActivity(query, filters)
            }
        }
    }

    private fun showSearchSuggestions() {
        showChoiceDialog(
            "Search suggestions",
            "Choose a common search or enter your own words",
            listOf("person", "car", "package", "animal", "activity").map { query -> Triple(query, query.humanize(), "") } +
                Triple("__custom__", "Enter my own search", ""),
        ) { choice ->
            if (choice == "__custom__") showSearchTextDialog("")
            else {
                val filters = activitySearchDraftFilters ?: currentState.activitySearch.filters
                activitySearchDraftFilters = filters
                viewModel.searchActivity(choice, filters)
            }
        }
    }

    private fun showRecentActivitySearches() {
        val searches = currentState.settings.recentActivitySearches
        if (searches.isEmpty()) return
        showChoiceDialog(
            "Recent searches",
            "Choose a previous search",
            searches.mapIndexed { index, query -> Triple(index.toString(), query, "Search again") },
        ) { index ->
            val query = searches.getOrNull(index.toIntOrNull() ?: -1) ?: return@showChoiceDialog
            val filters = activitySearchDraftFilters ?: currentState.activitySearch.filters
            activitySearchDraftFilters = filters
            viewModel.searchActivity(query, filters)
        }
    }

    private fun showActivitySearchFilters() {
        val filters = activitySearchDraftFilters ?: currentState.activitySearch.filters
        val results = currentState.activitySearch.results
        val labels = (currentState.review.knownLabels + results.map { it.label }).distinct().sorted()
        val subLabels = results.mapNotNull { it.subLabel?.takeIf(String::isNotBlank) }.distinct().sorted()
        val zones = (currentState.review.knownZones + results.flatMap { it.zones }).distinct().sorted()
        val plates = results.mapNotNull { it.recognizedLicensePlate?.trim()?.takeIf(String::isNotBlank) }.distinct().sorted()
        val choices = buildList {
            if (!currentState.activitySearch.isSimilaritySearch) add(Triple("scope", "Search in", filters.scope.label))
            add(Triple("camera", "Camera", filters.cameraName?.let { cameraDisplayName(it, currentState) } ?: "All cameras"))
            if (labels.isNotEmpty()) add(Triple("label", "Object", filters.label?.humanize() ?: "All objects"))
            if (subLabels.isNotEmpty()) add(Triple("recognized", "Recognized", filters.subLabel?.humanize() ?: "All"))
            if (zones.isNotEmpty()) add(Triple("zone", "Area", filters.zone?.humanize() ?: "All areas"))
            if (plates.isNotEmpty()) add(Triple("plate", "License plate", filters.recognizedLicensePlate ?: "All"))
            add(Triple("time", "Time", filters.timeRange.displayName))
            add(Triple("clear", "Clear filters", "Show activity from every camera and time"))
            if (currentState.activitySearch.query.isNotBlank() || currentState.activitySearch.isSimilaritySearch) {
                add(Triple("apply", "Search with these filters", filters.summary(currentState).ifBlank { "No filters selected" }))
            }
        }
        showChoiceDialog("Search filters", "Choose only the details that matter for this search", choices) { choice ->
            when (choice) {
                "scope" -> showChoiceDialog("Search in", "Choose what to match against your words",
                    EventSearchScope.entries.map { scope ->
                        Triple(scope.name, scope.label, if (scope == filters.scope) "Selected" else "")
                    }) { value -> updateActivitySearchDraft(filters.copy(scope = EventSearchScope.valueOf(value))) }
                "camera" -> showActivitySearchFilterChoice(
                    title = "Camera",
                    allLabel = "All cameras",
                    current = filters.cameraName,
                    values = currentState.snapshot?.cameras.orEmpty().map { it.name to it.displayName },
                ) { updateActivitySearchDraft(filters.copy(cameraName = it)) }
                "label" -> showActivitySearchFilterChoice(
                    "Object",
                    "All objects",
                    filters.label,
                    labels.map { it to it.humanize() },
                ) { updateActivitySearchDraft(filters.copy(label = it)) }
                "recognized" -> showActivitySearchFilterChoice(
                    "Recognized",
                    "All",
                    filters.subLabel,
                    subLabels.map { it to it.humanize() },
                ) { updateActivitySearchDraft(filters.copy(subLabel = it)) }
                "zone" -> showActivitySearchFilterChoice(
                    "Area",
                    "All areas",
                    filters.zone,
                    zones.map { it to it.humanize() },
                ) { updateActivitySearchDraft(filters.copy(zone = it)) }
                "plate" -> showActivitySearchFilterChoice(
                    "License plate",
                    "All plates",
                    filters.recognizedLicensePlate,
                    plates.map { it to it },
                ) { updateActivitySearchDraft(filters.copy(recognizedLicensePlate = it)) }
                "time" -> showChoiceDialog(
                    "Time",
                    "Choose when activity happened",
                    ActivitySearchTimeRange.entries.map { range ->
                        Triple(range.name, range.displayName, if (range == filters.timeRange) "Selected" else "")
                    },
                ) { value -> updateActivitySearchDraft(filters.copy(timeRange = ActivitySearchTimeRange.valueOf(value))) }
                "clear" -> updateActivitySearchDraft(ActivitySearchFilters())
                "apply" -> viewModel.repeatActivitySearch(filters)
            }
        }
    }

    private fun showActivitySearchFilterChoice(
        title: String,
        allLabel: String,
        current: String?,
        values: List<Pair<String, String>>,
        onSelected: (String?) -> Unit,
    ) {
        showChoiceDialog(
            title,
            "Choose one option",
            listOf(Triple("__all__", allLabel, if (current == null) "Selected" else "")) +
                values.map { (value, label) -> Triple(value, label, if (value == current) "Selected" else "") },
        ) { value -> onSelected(value.takeUnless { it == "__all__" }) }
    }

    private fun updateActivitySearchDraft(filters: ActivitySearchFilters) {
        activitySearchDraftFilters = filters
        render(currentState)
    }

    private fun showMotionSearch(state: Phase0UiState) {
        val motion = state.motionReview
        val cameras = viewModel.motionCameras()
        val cameraName = motion.cameraName?.takeIf { name -> cameras.any { it.name == name } } ?: cameras.firstOrNull()?.name
        val areaName = if (motion.customRegion != null) "Custom region" else motionRegionLabel(motion.regionIndex)
        val visibleResults = motion.results.takeIf { cameraName != null && motion.cameraName == cameraName }.orEmpty()
        val rows = visibleResults.map { result ->
            val key = "activity:motion:result:$cameraName:${motion.regionIndex}:${result.timestamp}"
            action(
                key = key,
                title = formatDateTime(result.timestamp),
                description = "${result.changedAreaPercent.toInt()}% of ${areaName.lowercase(Locale.US)} changed",
                value = "Open history",
            ) {
                cameraName?.let { viewModel.openHistoryAt(it, result.timestamp) }
                activityPage = NativeActivityPage.HISTORY
                render(currentState)
            }
        }
        val uiState = NativeMotionSearchUiState(
            subtitle = when {
                motion.searching -> "Searching recordings${motion.progress?.let { " • ${(it * 100).toInt()}%" }.orEmpty()}"
                motion.errorMessage != null -> motion.errorMessage
                motion.searchedOnce -> "${motion.results.size} motion matches"
                else -> "Choose a camera and an area directly on the picture"
            },
            tabs = activityTabs(state),
            cameras = cameras.map { camera ->
                NativeMotionCamera(camera.name, camera.displayName)
            },
            selectedCameraName = cameraName,
            regionIndex = motion.regionIndex,
            customRegion = motion.customRegion.takeIf { cameraName == motion.cameraName },
            scanOptions = motion.scanOptions,
            awaitingJobId = motion.searching && (motion.jobId == null || motion.cancelling),
            checkStatus = !motion.searching && motion.jobId != null && motion.jobState == app.opah.tv.data.model.MotionSearchJobState.UNKNOWN,
            privacyEpoch = state.privacy.epoch,
            searching = motion.searching,
            progress = motion.progress,
            resultRows = rows,
            emptyMessage = when {
                motion.searching -> "Searching the selected area"
                motion.errorMessage != null -> "Scan status unavailable"
                motion.jobState == app.opah.tv.data.model.MotionSearchJobState.CANCELLED -> "Scan cancelled"
                motion.searchedOnce -> "No motion was found in this area"
                else -> "Results will appear here"
            },
        )
        if (activeSurfaceKey == "activity:motion:visual" && activeMotionSearch != null) {
            activeMotionSearch?.update(uiState)
            return
        }
        clearActiveSurface()
        setContentInsets(fullScreen = false)
        activeSurfaceKey = "activity:motion:visual"
        val surface = NativeMotionSearchSurface(
            activity = activity,
            initialState = uiState,
            cachedBitmap = { name -> viewModel.cachedCameraImage(name)?.bitmap },
            refreshBitmap = { name, height -> viewModel.refreshCameraImage(name, height).getOrNull()?.bitmap },
            onActivate = { key -> handlers[key]?.invoke() },
            onCamera = viewModel::chooseMotionSearchCamera,
            onRegion = viewModel::chooseMotionSearchRegion,
            onSearch = {
                if (currentState.motionReview.searching) viewModel.cancelMotionSearch()
                else viewModel.startMotionSearch()
            },
            onFocused = { key, view ->
                focusMemory[route.focusMemoryKey] = key
                root.rememberContentFocus(view)
            },
            onNavigateOutLeft = root::openNavigation,
            initialBookmark = motionBookmark,
            onPolygon = viewModel::setMotionPolygon,
            onOptions = viewModel::setMotionScanOptions,
            previewsDialog = { camera, options ->
                motionPreviewsDialog(activity, options,
                    load = { after, before -> viewModel.motionPreviews(camera, after, before) },
                    frame = { timestamp -> viewModel.motionPreviewFrame(camera, timestamp) },
                    openHistory = { timestamp ->
                        if (viewModel.historyCameras().any { it.name == camera }) {
                            viewModel.openHistoryAt(camera, timestamp)
                            activityPage = NativeActivityPage.HISTORY
                            render(currentState)
                        }
                    },
                )
            },
        )
        activeMotionSearch = surface
        contentHost.removeAllViews()
        contentHost.addView(
            surface,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    @Suppress("unused")
    private fun showMotionSearchLegacy(state: Phase0UiState) {
        val motion = state.motionReview
        val cameraName = motion.cameraName ?: state.snapshot?.cameras?.firstOrNull()?.name
        val cameraLabel = cameraName?.let { cameraDisplayName(it, state) } ?: "Choose camera"
        val rows = motion.results.mapIndexed { index, result ->
            val key = "activity:motion:result:$index"
            action(
                key,
                formatDateTime(result.timestamp),
                "${result.changedAreaPercent.toInt()}% of the selected area changed",
                "Open",
            ) {
                cameraName?.let { viewModel.openHistoryAt(it, result.timestamp) }
                activityPage = NativeActivityPage.HISTORY
                render(currentState)
            }
        }
        val details = motion.results.mapIndexed { index, result ->
            val key = "activity:motion:result:$index"
            key to NativeBrowserDetail(
                key = key,
                title = cameraLabel,
                subtitle = formatDateTime(result.timestamp),
                body = "${result.changedAreaPercent.toInt()}% of ${motionRegionLabel(motion.regionIndex).lowercase(Locale.US)} changed",
                actions = listOf(
                    action("$key:open", "Open recording history") {
                        cameraName?.let { viewModel.openHistoryAt(it, result.timestamp) }
                        activityPage = NativeActivityPage.HISTORY
                        render(currentState)
                    },
                ),
            )
        }.toMap()
        handlers["activity:motion:camera"] = ::showMotionCameraChoices
        handlers["activity:motion:region"] = ::showMotionRegionChoices
        handlers["activity:motion:start"] = {
            if (motion.searching) viewModel.cancelMotionSearch() else viewModel.startMotionSearch()
        }
        showMediaBrowser(
            "activity:motion",
            NativeBrowserUiState(
                title = "Activity",
                subtitle = when {
                    motion.searching -> "Searching recordings${motion.progress?.let { " • ${(it * 100).toInt()}%" }.orEmpty()}"
                    motion.errorMessage != null -> motion.errorMessage
                    motion.searchedOnce -> "${motion.results.size} motion matches • ${motionRegionLabel(motion.regionIndex)}"
                    else -> "Choose a camera and screen area, then search recorded video"
                },
                tabs = activityTabs(state),
                tools = listOf(
                    NativeBrowserTool("activity:motion:camera", "Camera", cameraLabel, enabled = !motion.searching, field = true),
                    NativeBrowserTool("activity:motion:region", "Area", motionRegionLabel(motion.regionIndex), enabled = !motion.searching),
                    NativeBrowserTool(
                        "activity:motion:start",
                        if (motion.searching) "Cancel search" else "Find motion",
                        primary = true,
                    ),
                ),
                rows = rows,
                details = details,
                loading = motion.searching,
                emptyTitle = if (motion.searching) "Searching for motion" else if (motion.searchedOnce) "No motion matches" else "Motion search",
                emptyBody = "Use the controls above to search a selected area",
            ),
        )
    }

    private fun showMotionCameraChoices() {
        val cameras = currentState.snapshot?.cameras.orEmpty()
        showChoiceDialog(
            "Motion search camera",
            "Choose a camera",
            cameras.map { Triple(it.name, it.displayName, if (it.name == currentState.motionReview.cameraName) "Selected" else "") },
        ) { viewModel.chooseMotionSearchCamera(it) }
    }

    private fun showMotionRegionChoices() {
        showChoiceDialog(
            "Screen area",
            "Choose which part of the picture should be checked for motion",
            (0..8).map { Triple(it.toString(), motionRegionLabel(it), if (it == currentState.motionReview.regionIndex) "Selected" else "") },
        ) { viewModel.chooseMotionSearchRegion(it.toInt()) }
    }

    private fun showMediaBrowser(surfaceKey: String, state: NativeBrowserUiState) {
        if (activeSurfaceKey == surfaceKey && activeBrowser != null) {
            activeBrowser?.update(state)
            return
        }
        clearActiveSurface()
        setContentInsets(fullScreen = false)
        activeSurfaceKey = surfaceKey
        val surface = NativeMediaBrowserSurface(
            activity = activity,
            initialState = state,
            onActivate = { key -> handlers[key]?.invoke() },
            onFocused = { key, view ->
                focusMemory[route.focusMemoryKey] = key
                root.rememberContentFocus(view)
            },
            onThumbnailRequested = ::loadThumbnail,
            onNavigateOutLeft = root::openNavigation,
            initialBookmark = browserBookmarks[surfaceKey],
        )
        activeBrowser = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showClips(state: Phase0UiState) {
        if (state.privacy.guestModeActive) {
            showGuestExit(state)
            return
        }
        if (
            state.privacy.pinConfigured &&
            PinScope.CLIPS_AND_INCIDENTS in state.privacy.protectedScopes &&
            PinScope.CLIPS_AND_INCIDENTS !in state.privacy.unlockedScopes
        ) {
            showProtectedContentGate(
                surfaceKey = "clips",
                title = "Clips are locked",
                description = "Enter the Opah PIN to open saved recordings and incidents",
            )
            return
        }
        viewModel.loadExports()
        if (
            clipsPage == NativeClipsPage.INCIDENTS &&
            state.snapshot?.capabilities?.supports(FrigateFeature.EXPORT_CASES) != true
        ) {
            clipsPage = NativeClipsPage.RECORDINGS
        }
        when (clipsPage) {
            NativeClipsPage.RECORDINGS -> showRecordings(state)
            NativeClipsPage.INCIDENTS -> showIncidents(state)
        }
    }

    private fun clipsTabs(state: Phase0UiState): List<NativeBrowserTab> {
        val incidentsAvailable = state.snapshot?.capabilities?.supports(FrigateFeature.EXPORT_CASES) == true
        val mutationsAvailable = state.snapshot?.capabilities?.supports(FrigateFeature.INCIDENT_MUTATION) == true
        handlers["clips:page:recordings"] = { clipsPage = NativeClipsPage.RECORDINGS; render(currentState) }
        handlers["clips:refresh"] = { viewModel.loadExports(force = true) }
        return buildList {
            add(NativeBrowserTab("clips:page:recordings", "Recordings", clipsPage == NativeClipsPage.RECORDINGS))
            if (state.exports.savingArchive) {
                handlers["clips:cancel-download"] = viewModel::cancelIncidentArchive
                add(NativeBrowserTab("clips:cancel-download", "Cancel download", selected = false))
            }
            if (incidentsAvailable) {
                handlers["clips:page:incidents"] = { clipsPage = NativeClipsPage.INCIDENTS; render(currentState) }
                add(NativeBrowserTab("clips:page:incidents", "Incidents", clipsPage == NativeClipsPage.INCIDENTS))
                if (mutationsAvailable) {
                    handlers["clips:create-incident"] = { showCreateIncidentDialog() }
                    add(
                        NativeBrowserTab(
                            "clips:create-incident",
                            "New incident",
                            selected = false,
                            enabled = !state.exports.operationBusy,
                        ),
                    )
                }
            }
            add(
                NativeBrowserTab(
                    "clips:refresh",
                    "Refresh",
                    selected = false,
                    enabled = !state.exports.loading && !state.exports.operationBusy,
                ),
            )
        }
    }

    private fun showRecordings(state: Phase0UiState) {
        val snapshot = requireNotNull(state.snapshot)
        val mutationsAvailable = snapshot.capabilities.supports(FrigateFeature.INCIDENT_MUTATION)
        val canDelete = mutationsAvailable && canDeleteSavedRecordings(snapshot.user.role)
        val rows = state.exports.items.map { clip ->
            action(
                "clips:item:${clip.id}",
                clip.name.replace('_', ' '),
                "${cameraDisplayName(clip.camera, state)} • ${formatDateTime(clip.createdAt)}",
                if (clip.inProgress) "Saving" else "Play",
                enabled = !clip.inProgress,
                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.CLIP, clip.id),
            ) { viewModel.playExport(clip) }
        }
        val details = state.exports.items.associate { clip ->
            val key = "clips:item:${clip.id}"
            val incident = state.exports.incidents.firstOrNull { it.id == clip.incidentId }
            key to NativeBrowserDetail(
                key = clip.id,
                title = clip.name.replace('_', ' '),
                subtitle = "${cameraDisplayName(clip.camera, state)} • ${formatDateTime(clip.createdAt)}",
                body = buildList {
                    add(if (clip.inProgress) "Frigate is still saving this recording" else "Saved in Frigate")
                    incident?.let { add("Incident: ${it.name}") }
                    state.exports.operationMessage?.let(::add)
                }.joinToString(" • "),
                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.CLIP, clip.id),
                actions = buildList {
                    add(action("$key:play", "Play recording", enabled = !clip.inProgress) { viewModel.playExport(clip) })
                    if (!clip.inProgress && offersDebugReplay(state)) {
                        add(action("$key:replay", "Debug this range") { showDebugReplay(ReplaySource.Clip(clip)) })
                    }
                    if (mutationsAvailable) {
                        add(action("$key:rename", "Rename", enabled = !state.exports.operationBusy) { showRenameClipDialog(clip) })
                        add(action(
                            "$key:incident",
                            if (incident == null) "Add to incident" else "Change incident",
                            enabled = !state.exports.operationBusy,
                        ) {
                            showAssignIncidentDialog(clip)
                        })
                    }
                    add(
                        action(
                            "$key:share",
                            "Share recording",
                            enabled = !clip.inProgress && !state.exports.operationBusy,
                        ) { actions.onShareClip(clip) },
                    )
                    if (canDelete) {
                        add(
                            action(
                                "$key:delete",
                                if (state.exports.deletingItemId == clip.id) "Deleting recording" else "Delete recording",
                                enabled = state.exports.deletingItemId == null && !state.exports.operationBusy,
                            ) { showDeleteClipDialog(clip) },
                        )
                    }
                },
            )
        }
        showMediaBrowser(
            "clips:recordings",
            NativeBrowserUiState(
                title = "Clips",
                subtitle = when {
                    state.exports.loading -> "Loading saved recordings"
                    state.exports.errorMessage != null -> state.exports.errorMessage
                    else -> "${state.exports.items.size} saved recordings"
                },
                tabs = clipsTabs(state),
                rows = rows,
                details = details,
                loading = state.exports.loading || (!state.exports.loadedOnce &&
                    (viewModel.state.value.exports.loading || viewModel.state.value.exports.loadedOnce)),
                emptyTitle = if (state.exports.loading) "Loading clips" else "No saved recordings",
                emptyBody = "Recordings saved from Activity or live video will appear here",
            ),
        )
    }

    private fun showIncidents(state: Phase0UiState) {
        val mutationsAvailable = state.snapshot?.capabilities?.supports(FrigateFeature.INCIDENT_MUTATION) == true
        val rows = state.exports.incidents.map { incident ->
            val clipCount = state.exports.items.count { it.incidentId == incident.id }
            action(
                "clips:incident:${incident.id}",
                incident.name,
                incident.description ?: "Group related saved recordings",
                "$clipCount ${if (clipCount == 1) "clip" else "clips"}",
            ) {
                activeBrowser?.focusDetailActions()
            }
        }
        val details = state.exports.incidents.associate { incident ->
            val key = "clips:incident:${incident.id}"
            val assigned = state.exports.items.filter { it.incidentId == incident.id }
            key to NativeBrowserDetail(
                key = incident.id,
                title = incident.name,
                subtitle = state.exports.incidentsErrorMessage
                    ?: "${assigned.size} ${if (assigned.size == 1) "recording" else "recordings"}",
                body = incident.description ?: "Group related recordings together",
                thumbnail = assigned.firstOrNull()?.let { NativeThumbnailRequest(NativeThumbnailKind.CLIP, it.id) },
                actions = buildList {
                    val ready = assigned.filterNot(RecordingExport::inProgress)
                    if (actions.onSaveIncident != null && !state.privacy.guestModeActive && ready.isNotEmpty()) {
                        add(action("$key:zip", "Save incident ZIP", "Choose where to save ${ready.size} recordings",
                            enabled = !state.exports.operationBusy) {
                            val summary = ready.take(4).joinToString(", ") { it.name.replace('_', ' ') } +
                                if (ready.size > 4) " and ${ready.size - 4} more" else ""
                            showChoiceDialog("Save incident ZIP", summary, listOf(
                                Triple("save", "Choose destination", ""),
                                Triple("cancel", "Cancel", ""),
                            )) { choice ->
                                if (choice == "save") viewModel.selectIncidentArchive(incident.id, ready)?.let(actions.onSaveIncident)
                            }
                        })
                    }
                    assigned.forEachIndexed { index, clip ->
                        add(
                            action(
                                "$key:play:$index:${clip.id}",
                                "Play ${clip.name.replace('_', ' ')}",
                                "${cameraDisplayName(clip.camera, state)} • ${formatDateTime(clip.createdAt)}",
                                enabled = !clip.inProgress,
                                thumbnail = NativeThumbnailRequest(NativeThumbnailKind.CLIP, clip.id),
                            ) { viewModel.playExport(clip) },
                        )
                    }
                    if (mutationsAvailable) {
                        add(
                            action(
                                "$key:edit",
                                "Edit incident",
                                "Change its name or description",
                                enabled = !state.exports.operationBusy,
                            ) { showEditIncidentDialog(incident) },
                        )
                        add(
                            action(
                                "$key:delete",
                                "Delete incident",
                                enabled = !state.exports.operationBusy,
                            ) { showDeleteIncidentDialog(incident, assigned.isNotEmpty()) },
                        )
                    }
                    if (isEmpty()) {
                        add(info("$key:empty", "No recordings in this incident", "Add a saved recording from the Recordings tab"))
                    }
                },
            )
        }
        showMediaBrowser(
            "clips:incidents",
            NativeBrowserUiState(
                title = "Clips",
                subtitle = state.exports.incidentsErrorMessage
                    ?: "${state.exports.incidents.size} ${if (state.exports.incidents.size == 1) "incident" else "incidents"} • organize related recordings",
                tabs = clipsTabs(state),
                rows = rows,
                details = details,
                loading = state.exports.loading || (!state.exports.loadedOnce &&
                    (viewModel.state.value.exports.loading || viewModel.state.value.exports.loadedOnce)),
                emptyTitle = "No incidents",
                emptyBody = "Create an incident to group related recordings",
            ),
        )
    }

    private fun showRenameClipDialog(clip: RecordingExport) {
        showTextEntryDialog("Rename recording", "Choose a short name", clip.name.replace('_', ' ')) { name ->
            if (name.isNotBlank()) {
                runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "renaming recordings") {
                    viewModel.renameExport(clip, name)
                }
            }
        }
    }

    private fun showAssignIncidentDialog(clip: RecordingExport) {
        val choices = listOf(Triple("__none__", "No incident", if (clip.incidentId == null) "Selected" else "")) +
            currentState.exports.incidents.map { incident ->
                Triple(incident.id, incident.name, if (clip.incidentId == incident.id) "Selected" else "")
            } + Triple("__new__", "Create a new incident", "")
        showChoiceDialog("Assign incident", clip.name.replace('_', ' '), choices) { choice ->
            when (choice) {
                "__none__" -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "moving recordings") {
                    viewModel.assignExportToIncident(clip, null)
                }
                "__new__" -> showCreateIncidentDialog()
                else -> runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "moving recordings") {
                    viewModel.assignExportToIncident(clip, choice)
                }
            }
        }
    }

    private fun showDeleteClipDialog(clip: RecordingExport) {
        showChoiceDialog(
            "Delete recording?",
            "${clip.name.replace('_', ' ')} will be removed from Frigate",
            listOf(Triple("cancel", "Keep recording", ""), Triple("delete", "Delete permanently", "This cannot be undone")),
        ) { choice ->
            if (choice == "delete") {
                runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "deleting recordings") {
                    viewModel.deleteExport(clip)
                }
            }
        }
    }

    private fun showCreateIncidentDialog() {
        showTextEntryDialog("New incident", "Name this group of related recordings", "") { name ->
            if (name.isNotBlank()) {
                showTextEntryDialog(
                    "Incident description",
                    "Optional: add a short note explaining what happened",
                    "",
                    multiline = true,
                ) { description ->
                    runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "creating Incidents") {
                        viewModel.createIncident(name, description.takeIf(String::isNotBlank))
                    }
                }
            }
        }
    }

    private fun showEditIncidentDialog(incident: app.opah.tv.data.model.ExportIncident) {
        showTextEntryDialog("Incident name", "Choose a short, recognizable name", incident.name) { name ->
            if (name.isNotBlank()) {
                showTextEntryDialog(
                    "Incident description",
                    "Optional: add a short note explaining what happened",
                    incident.description.orEmpty(),
                    multiline = true,
                ) { description ->
                    runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "updating Incidents") {
                        viewModel.updateIncident(incident, name, description.takeIf(String::isNotBlank))
                    }
                }
            }
        }
    }

    private fun showDeleteIncidentDialog(incident: app.opah.tv.data.model.ExportIncident, hasClips: Boolean) {
        val choices = buildList {
            add(Triple("cancel", "Keep incident", ""))
            add(Triple("incident", "Delete incident only", if (hasClips) "Recordings remain saved" else ""))
            if (hasClips) add(Triple("all", "Delete incident and recordings", "This cannot be undone"))
        }
        showChoiceDialog("Delete ${incident.name}?", "Choose what happens to its recordings", choices) { choice ->
            when (choice) {
                "incident" -> runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "deleting Incidents") {
                    viewModel.deleteIncident(incident, false)
                }
                "all" -> runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "deleting Incidents") {
                    viewModel.deleteIncident(incident, true)
                }
            }
        }
    }

    private fun showSettings(state: Phase0UiState) {
        if (state.privacy.guestModeActive) {
            showGuestExit(state)
            return
        }
        val page = route.settingsPage
        if (page != SettingsPage.NOTIFICATION_POPUPS) dismissNotificationPreview()
        if (activeHomeAssistantPage != page) {
            activeHomeAssistantSetup?.close()
            activeHomeAssistantSetup = null
            activeHomeAssistantPage = null
        }
        if (activeGuidedSetupPage != page) {
            activeGuidedSetup?.close()
            activeGuidedSetup = null
            activeGuidedSetupPage = null
        }
        val access = connectionsAccess(state.privacy)
        val connectionSettings = page.nativeCategory == SettingsPage.CONNECTION
        val notificationSettings = page.nativeCategory == SettingsPage.TV_ALERTS
        if ((connectionSettings || notificationSettings) && access == ConnectionsAccess.UNAVAILABLE) {
            showList("settings:unavailable", "Settings", "Connection and notification settings are protected",
                listOf(info("settings:waiting", "Settings are unavailable", "Wait for privacy settings to load, or reopen Opah")))
            return
        }
        val settingsLocked = state.privacy.pinConfigured &&
            PinScope.SETTINGS in state.privacy.protectedScopes &&
            PinScope.SETTINGS !in state.privacy.unlockedScopes
        if (settingsLocked || access == ConnectionsAccess.LOCKED) {
            val canRegister = (page == SettingsPage.MAIN || connectionSettings) &&
                access == ConnectionsAccess.LOCKED &&
                (activity.application as OpahApplication).container.canStartHomeAssistantSetup()
            if (canRegister && page == SettingsPage.CONNECTION_HOME_ASSISTANT) {
                showHomeAssistantSettings(page)
                return
            }
            val setup = if (canRegister) listOf(
                action("settings:ha-first-sign-in", "Set up Home Assistant", "Connect this TV for the first time") {
                    openSettingsPage(SettingsPage.CONNECTION_HOME_ASSISTANT)
                },
            ) else emptyList()
            showProtectedContentGate("settings", "Settings", "Enter the Opah PIN to open settings on this TV", setup)
            return
        }
        when (page) {
            SettingsPage.MAIN -> showSettingsHub(state)
            SettingsPage.ABOUT, SettingsPage.UPDATE -> showAboutUpdates(state)
            SettingsPage.APPEARANCE, SettingsPage.APPEARANCE_CUSTOM -> showAppearanceSettings(state)
            SettingsPage.PLAYBACK_TROUBLESHOOT -> showPlaybackTroubleshooting(state)
            SettingsPage.PLAYBACK, SettingsPage.STARTUP -> showPlaybackSettings(state)
            SettingsPage.PLAYBACK_TEST -> showPlaybackTest(state)
            SettingsPage.CAMERA_DIAGNOSTICS, SettingsPage.ADVANCED -> showCameraDiagnostics(state)
            SettingsPage.TV_ALERTS -> showNotifications(state)
            SettingsPage.NOTIFICATION_FRIGATE, SettingsPage.NOTIFICATION_FRIGATE_RULES -> showTvAlerts(state)
            SettingsPage.NOTIFICATION_POPUPS -> showNotificationPopups(state)
            SettingsPage.PRIVACY, SettingsPage.PRIVACY_PIN, SettingsPage.PRIVACY_AREAS,
            SettingsPage.PRIVACY_CAMERAS, SettingsPage.PRIVACY_GUEST -> showPrivacy(state)
            SettingsPage.CONNECTION -> showConnections(state)
            SettingsPage.CONNECTION_FRIGATE -> showSettingsList("connection:frigate", "Frigate", "Manage the connection to your cameras", connectionRows(state))
            SettingsPage.CONNECTION_FRIGATE_ADVANCED -> showFrigateLiveRoute(state)
            SettingsPage.CONNECTION_HOME_ASSISTANT, SettingsPage.NOTIFICATION_HOME_ASSISTANT -> showHomeAssistantSettings(page)
            SettingsPage.CONNECTION_SETUP, SettingsPage.CONNECTION_CHECK -> showGuidedSetup(page)
            SettingsPage.SYSTEM -> showServer(state)
            SettingsPage.ABOUT_PROJECT -> showAboutProject(state)
        }
    }

    private fun showProtectedContentGate(
        surfaceKey: String,
        title: String,
        description: String,
        extraRows: List<NativeRowModel> = emptyList(),
    ) {
        val rows = listOf(
            info("protected:$surfaceKey:info", title, description),
            action("protected:$surfaceKey:unlock", "Unlock", "Use the PIN configured on this TV", "Enter PIN") {
                showPinDialog("Unlock $surfaceKey") { pin -> viewModel.unlockPrivacy(pin) }
            },
        )
        showList("protected:$surfaceKey", title, description, rows + extraRows)
    }

    private fun showTvAlertPrivacyGate(state: Phase0UiState) {
        setNavigationVisible(true)
        updateNavigationSelection()
        updateNavigationAppearance(root.navigationOpen)
        val privacy = state.privacy
        val rows = buildList {
            add(
                info(
                    "alert:privacy-gate:explanation",
                    "This alert is protected",
                    "Enter the Opah PIN before activity from a protected camera can appear on this TV",
                ),
            )
            privacy.errorMessage?.let { message ->
                add(info("alert:privacy-gate:error", "The PIN did not work", message))
            }
            if (privacy.pinConfigured) {
                add(
                    action(
                        "alert:privacy-gate:unlock",
                        if (privacy.busy) "Checking PIN" else "Enter PIN",
                        "Use the PIN configured on this TV",
                        if (privacy.busy) "Please wait" else "Open keypad",
                        enabled = !privacy.busy,
                    ) {
                        showPinDialog("Open protected alert") { pin -> viewModel.unlockTvAlert(pin) }
                    },
                )
            } else {
                add(
                    info(
                        "alert:privacy-gate:no-pin",
                        "No PIN is configured",
                        "Return to Opah and review the Privacy settings before opening this alert",
                    ),
                )
            }
            add(
                action(
                    "alert:privacy-gate:cancel",
                    "Return to Opah",
                    "Leave the protected alert closed",
                    "Cancel",
                    enabled = !privacy.busy,
                ) { viewModel.cancelTvAlertPrivacyGate() },
            )
        }
        showList(
            surfaceKey = "alert:privacy-gate",
            title = "PIN required",
            subtitle = "Protected camera activity stays hidden until it is unlocked",
            rows = rows,
        )
    }

    private fun showSettingsHub(state: Phase0UiState) {
        val rows = buildList {
            if (state.appUpdate.updateAvailable) {
                add(action("settings:overview:update", "Opah update ready", "A newer version is ready to download", "Open") {
                    openSettingsPage(SettingsPage.ABOUT)
                })
            }
        }
        showSettingsPane("Settings", "Choose a setting on the left", rows, state)
    }

    private fun showAboutUpdates(state: Phase0UiState) {
        val update = state.appUpdate
        val rows = buildList {
            add(
                info(
                    "update:version",
                    "Installed version",
                    displayedVersionName(),
                    when {
                        update.updateAvailable -> "Update ready"
                        update.checkedOnce && update.errorMessage == null && !update.checking -> "Up to date"
                        else -> ""
                    },
                ),
            )
            add(
                action(
                    "update:check",
                    if (update.checking) "Checking for updates" else "Check for updates",
                    enabled = !update.checking,
                ) { viewModel.checkForUpdates(forceRefresh = true) },
            )
            update.statusMessage?.let { message ->
                add(
                    info(
                        "update:status",
                        if (update.checking) "Checking now" else "Update check finished",
                        message,
                    ),
                )
            }
            add(toggle("update:auto", "Check automatically", state.settings.automaticUpdateChecksEnabled) {
                viewModel.updateAutomaticUpdateChecks(!state.settings.automaticUpdateChecksEnabled)
            })
            update.errorMessage?.let { add(info("update:error", "Update check", it)) }
            if (update.updateAvailable) {
                add(info("update:available", "Version ${update.latestVersion ?: "available"}", update.releaseNotes))
                when {
                    update.preparedApkPath != null -> add(
                        action("update:install", "Install update", value = "Open installer") {
                            actions.onInstallUpdate(update.preparedApkPath)
                        },
                    )
                    update.downloading -> add(info("update:downloading", "Preparing update", "Download in progress"))
                    else -> add(action("update:download", "Download update", value = "Download") {
                        viewModel.downloadUpdate()
                    })
                }
            }
        }
        showSettingsList("about-updates", "About & updates", "", rows +
            action("about:project", "Project information", "Privacy, credits, and legal information") {
                openSettingsPage(SettingsPage.ABOUT_PROJECT)
            })
    }

    private fun showAppearanceSettings(state: Phase0UiState) {
        val customize = route.settingsPage == SettingsPage.APPEARANCE_CUSTOM
        val uiState = NativeAppearanceUiState(
            mode = state.settings.appearanceMode,
            colors = ThemeColorPolicy.sanitize(state.settings.customThemeColors),
            reducedMotion = state.settings.reducedMotion,
            highContrast = state.settings.highContrast,
            reducedTransparency = state.settings.reducedTransparency,
        )
        val surface = activeAppearance?.takeIf { it.customEditor == customize } ?: NativeAppearanceSurface(
            activity = activity,
            initialState = uiState,
            onMode = viewModel::updateAppearance,
            onColors = viewModel::updateCustomTheme,
            onReducedMotion = viewModel::updateReducedMotion,
            onHighContrast = viewModel::updateHighContrast,
            customEditor = customize,
            onCustomize = { openSettingsPage(SettingsPage.APPEARANCE_CUSTOM) },
            onReducedTransparency = viewModel::updateReducedTransparency,
            onFocused = { key, view ->
                focusMemory[route.focusMemoryKey] = key
                root.rememberContentFocus(view)
            },
        )
        surface.update(uiState)
        showSettingsPane(
            title = if (customize) "Customize theme" else "Appearance",
            subtitle = "",
            rows = emptyList(),
            state = state,
            detailContent = surface,
        )
        activeAppearance = surface
        appearancePosition?.let { position -> surface.restorePosition(position); appearancePosition = null }
    }

    private fun showPlaybackSettings(state: Phase0UiState) {
        val qualityOptions = mapOf(
            StreamPreference.AUTOMATIC to "Automatic",
            StreamPreference.MAIN to "Best quality",
            StreamPreference.LOW_BANDWIDTH to "Low bandwidth",
        )
        val rows = listOf(
            action("playback:startup", "Open Opah to", value = startupDestinations(state)[state.settings.startupTarget] ?: "Cameras") {
                val choices = startupDestinations(currentState)
                val selected = currentState.settings.startupTarget
                showChoiceDialog("Open Opah to", "Choose what opens when you start Opah",
                    choices.entries.mapIndexed { index, (target, title) ->
                        Triple(index.toString(), title, if (target == selected) "Selected" else "")
                    }) { selection ->
                    val target = choices.keys.elementAt(selection.toInt())
                    if (target in startupDestinations(currentState)) viewModel.updateStartupTarget(target)
                }
            },
            toggle("playback:muted", "Start live video muted", state.settings.startLiveMuted) {
                viewModel.updateStartLiveMuted(!state.settings.startLiveMuted)
            },
            action("playback:quality", "Default live quality", value = qualityOptions.getValue(state.settings.streamPreference)) {
                showChoiceDialog("Default live quality", "Automatic works best for most people",
                    qualityOptions.map { (preference, title) ->
                        Triple(preference.name, title, if (preference == currentState.settings.streamPreference) "Selected" else "")
                    }) { choice -> viewModel.updateStreamPreference(StreamPreference.valueOf(choice)) }
            },
            action("playback:troubleshoot", "Troubleshoot playback", "Check cameras and adjust playback connections") {
                openSettingsPage(SettingsPage.PLAYBACK_TROUBLESHOOT)
            },
        )
        showSettingsList("playback", "Cameras & playback", "", rows)
    }

    private fun showPlaybackTroubleshooting(state: Phase0UiState) {
        val rows = buildList {
            add(action("playback:test", "Check camera compatibility", "Find a reliable way to play a camera on this TV") {
                openSettingsPage(SettingsPage.PLAYBACK_TEST)
            })
            if (state.savedProfile != null && state.savedProfile == state.activeProfile &&
                app.opah.tv.data.automaticLiveRecoveryBinding(state.savedProfile) != null &&
                state.snapshot?.frigateVersion?.let { app.opah.tv.playback.supportsAuthorizedHttpsLive(it) } == true
            ) {
                add(toggle("playback:automatic-connection", "Try another connection automatically",
                    state.automaticLiveRecovery.enabledFor(state.savedProfile),
                    description = "For this server · Try another connection before using a smaller stream") {
                    viewModel.updateAutomaticLiveRecovery(!state.automaticLiveRecovery.enabledFor(state.savedProfile))
                })
            }
            add(toggle("playback:tcp", "Prefer a reliable connection", state.settings.preferRtpTcp) {
                viewModel.updatePreferRtpTcp(!state.settings.preferRtpTcp)
            })
            add(action("playback:diagnostics", "Playback diagnostics", "See technical details for cameras and this TV") {
                openSettingsPage(SettingsPage.CAMERA_DIAGNOSTICS)
            })
        }
        showSettingsList("playback:troubleshooting", "Troubleshoot playback", "", rows)
    }

    private fun showPlaybackTest(state: Phase0UiState) {
        ensurePlaybackCompatibilityChoicesLoaded(state)
        val cameras = state.snapshot?.cameras.orEmpty()
        val rows = buildList {
            add(
                info(
                    "playback-test:explanation",
                    "What the check does",
                    "Opah opens the camera, tries safe transport, audio, and decoder choices without needing your input, then saves the verified choice for that camera",
                ),
            )
            state.playbackCompatibilityMessage?.let { add(info("playback-test:status", "Last check", it)) }
            if (cameras.isEmpty()) {
                add(info("playback-test:empty", "No cameras available", "This account does not currently have access to a camera Opah can check"))
            }
            cameras.forEach { camera ->
                val saved = state.playbackCompatibilityChoices[camera.name]
                val resetKey = "playback-test:reset:${camera.name}"
                if (saved != null) {
                    handlers[resetKey] = { viewModel.resetCameraPlaybackCompatibility(camera.name) }
                } else {
                    handlers.remove(resetKey)
                }
                add(
                    action(
                        "playback-test:camera:${camera.name}",
                        camera.displayName,
                        saved?.let { "Saved choice: $it" } ?: "No saved choice yet",
                        "Check",
                    ) { showCompatibilityModeDialog(camera) }.copy(
                        secondaryActionKey = resetKey.takeIf { saved != null },
                        secondaryActionLabel = if (saved != null) "Reset" else "",
                    ),
                )
            }
        }
        showSettingsList(
            "playback-test",
            "Check camera compatibility",
            "Choose a camera to inspect or change the playback choice used everywhere in Opah",
            rows,
        )
    }

    private fun showCameraDiagnostics(state: Phase0UiState) {
        ensurePlaybackCompatibilityChoicesLoaded(state)
        val rows = buildList {
            add(
                info(
                    "camera-diagnostics:notice",
                    "Technical support data",
                    "This page shows what the server and this TV reported. It does not change camera settings",
                ),
            )
            state.snapshot?.cameras.orEmpty().forEach { camera ->
                val report = cameraTechnicalReport(
                    camera = camera,
                    metadataByStream = state.snapshot?.streamMetadata.orEmpty(),
                    device = state.device,
                    settings = state.settings,
                    savedPlaybackChoice = state.playbackCompatibilityChoices[camera.name],
                )
                add(section("camera-diagnostics:${camera.name}", camera.displayName, "Camera ID: ${report.cameraId}"))
                add(
                    info(
                        "camera-diagnostics:${camera.name}:defaults",
                        "Playback configuration",
                        "${report.configuredStreamCount} configured streams • ${report.defaultStreamPreference} • ${report.defaultConnection}",
                        "Saved choice: ${report.savedPlaybackChoice}",
                    ),
                )
                if (report.streams.isEmpty()) {
                    add(info("camera-diagnostics:${camera.name}:none", "Live streams", "None reported"))
                }
                report.streams.forEachIndexed { index, stream ->
                    add(
                        info(
                            "camera-diagnostics:${camera.name}:stream:$index",
                            stream.optionLabel,
                            buildList {
                                add("Stream ID: ${stream.streamId}")
                                add("Frigate: ${stream.frigateStatus}")
                                add("Video: ${stream.videoFormat}")
                                add("Resolution: ${stream.resolution}")
                                add(stream.videoDecoderSupport)
                                add("Audio: ${stream.audioFormat}")
                                add(stream.audioDecoderSupport)
                            }.joinToString(" • "),
                            "Video decoders: ${stream.videoDecoderNames}\nAudio decoders: ${stream.audioDecoderNames}",
                        ),
                    )
                }
                val failures = playbackDiagnostics[camera.name].orEmpty()
                    .filter { failure -> camera.streams.any { it.streamName == failure.streamName } }
                if (failures.isNotEmpty()) {
                    add(section("camera-diagnostics:${camera.name}:failures",
                        activity.getString(R.string.playback_diagnostic_recent_failures)))
                    failures.asReversed().forEachIndexed { index, failure ->
                        add(info(
                            "camera-diagnostics:${camera.name}:failure:$index",
                            activity.getString(
                                R.string.playback_diagnostic_attempt,
                                failure.attempt,
                                safeTechnicalIdentifier(failure.streamName),
                            ),
                            activity.getString(failure.reason),
                        ))
                    }
                }
            }
            state.device?.let { device ->
                add(section("camera-diagnostics:device", "This TV",
                    "${device.manufacturer} ${device.model} · Android ${device.androidRelease} · API ${device.apiLevel}"))
                device.codecs.forEachIndexed { index, codec ->
                    add(
                        info(
                            "camera-diagnostics:codec:$index",
                            codec.label,
                            "${codec.mimeType} · ${codec.decoders.size} decoder choices${if (codec.hasHardwareDecoder) " • hardware available" else ""}",
                            codec.decoders.joinToString("\n") { decoder ->
                                buildList {
                                    add(decoder.name)
                                    when {
                                        decoder.hardwareAccelerated == true -> add("hardware")
                                        decoder.softwareOnly == true -> add("software")
                                    }
                                    if (decoder.vendor == true) add("vendor")
                                    if (decoder.adaptivePlayback) add("adaptive")
                                    decoder.maxSupportedInstances?.let { add("up to $it instances") }
                                }.joinToString(" • ")
                            }.ifBlank { "No decoder names advertised" },
                        ),
                    )
                }
            }
            state.snapshot?.warnings.orEmpty().forEachIndexed { index, warning ->
                add(info("camera-diagnostics:warning:$index", "Server warning", warning))
            }
            add(action("camera-diagnostics:refresh", if (state.loading) "Refreshing" else "Refresh diagnostics",
                enabled = !state.loading) { viewModel.refresh() })
        }
        showSettingsList("camera-diagnostics", "Playback diagnostics", "Camera, stream, and TV playback details", rows)
    }

    private fun showNotifications(state: Phase0UiState) {
        val pause = state.notificationPause
        val rows = buildList {
            add(action("notifications:pause", "Pause all notifications", notificationPauseLabel(pause),
                enabled = pause.available && !state.notificationPauseBusy) {
                showChoiceDialog("Pause all notifications", "Temporarily pause Frigate and Home Assistant on this TV",
                    listOf(Triple("15", "15 minutes", ""), Triple("60", "1 hour", ""))) { minutes ->
                    viewModel.changeSharedNotificationPause(minutes.toInt())
                }
            })
            if (pause.paused || !pause.available) {
                add(action("notifications:resume", "Resume notifications", enabled = !state.notificationPauseBusy) {
                    viewModel.changeSharedNotificationPause(null)
                })
            }
            state.notificationPauseError?.let { add(info("notifications:pause-error", "Pause needs attention", it)) }
            if (state.savedProfile != null || state.activeProfile != null || state.tvAlerts.enabled) {
                add(action("notifications:frigate", "Frigate alerts", value = if (state.tvAlerts.enabled) "On" else "Off") {
                    openSettingsPage(SettingsPage.NOTIFICATION_FRIGATE)
                })
            }
            if (homeAssistant.hasSession()) {
                add(action("notifications:home-assistant", "Home Assistant messages",
                    value = if (homeAssistant.state.value.enabled) "On" else "Off") {
                    openSettingsPage(SettingsPage.NOTIFICATION_HOME_ASSISTANT)
                })
            }
            add(action("notifications:pop-ups", "TV pop-ups",
                value = tvAlertOverlayDisplayDurationLabel(state.tvAlerts.overlaySettings.displayDurationSeconds)) {
                openSettingsPage(SettingsPage.NOTIFICATION_POPUPS)
            })
        }
        showSettingsList("notifications", "Notifications", "Choose what appears on this TV", rows)
    }

    private fun showNotificationPopups(state: Phase0UiState) {
        val alerts = state.tvAlerts
        val displaySeconds = alerts.overlaySettings.displayDurationSeconds
        val rows = buildList {
            add(adjustment(
                key = "alerts:duration",
                title = "Display time",
                description = if (displaySeconds == 0) {
                    "Off still allows Android notifications"
                } else {
                    "Applies to both Frigate and Home Assistant"
                },
                value = tvAlertOverlayDisplayDurationLabel(displaySeconds),
                adjustmentRange = NativeAdjustmentRange(
                    app.opah.tv.notifications.android.TV_ALERT_OVERLAY_MIN_DISPLAY_SECONDS.toFloat(),
                    app.opah.tv.notifications.android.TV_ALERT_OVERLAY_MAX_DISPLAY_SECONDS.toFloat(),
                    displaySeconds.toFloat(),
                ),
                decrease = {
                    viewModel.setTvAlertOverlayDisplayDurationSeconds(
                        adjustTvAlertOverlayDisplayDuration(displaySeconds, -1),
                    )
                },
                increase = {
                    viewModel.setTvAlertOverlayDisplayDurationSeconds(
                        adjustTvAlertOverlayDisplayDuration(displaySeconds, 1),
                    )
                },
            ))
            val positions = TvAlertOverlayVerticalPosition.entries.flatMap { vertical ->
                TvAlertOverlayHorizontalPosition.entries.map { horizontal -> vertical to horizontal }
            }
            val current = alerts.overlaySettings.verticalPosition to alerts.overlaySettings.horizontalPosition
            val currentIndex = positions.indexOf(current)
            fun label(position: Pair<TvAlertOverlayVerticalPosition, TvAlertOverlayHorizontalPosition>) =
                "${position.first.name.humanize()} ${position.second.name.lowercase()}"
            add(action("alerts:position", "Position", value = label(current)) {
                showChoiceDialog("Pop-up position", "Choose where pop-ups appear",
                    positions.mapIndexed { index, position ->
                        Triple(index.toString(), label(position), if (index == currentIndex) "Selected" else "")
                    }) { selected ->
                    val (vertical, horizontal) = positions[selected.toInt()]
                    viewModel.setTvAlertOverlayPosition(vertical, horizontal)
                }
            })
            add(
                action(
                    "alerts:image",
                    "Photo size",
                    "Choose how much screen space the camera photo uses",
                    alerts.overlaySettings.imageSize.name.humanize(),
                ) {
                    showChoiceDialog(
                        "Photo size",
                        "Current: ${alerts.overlaySettings.imageSize.name.humanize()}",
                        TvAlertOverlayImageSize.entries.map { size ->
                            Triple(
                                size.name,
                                size.name.humanize(),
                                if (size == alerts.overlaySettings.imageSize) "Selected" else "",
                            )
                        },
                    ) { selected ->
                        viewModel.setTvAlertOverlayImageSize(TvAlertOverlayImageSize.valueOf(selected))
                    }
                },
            )
            if (displaySeconds > 0) {
                add(action("alerts:overlay", "Allow TV pop-ups", value = if (alerts.overlayPermissionGranted) "Allowed" else "Open") {
                    actions.onOpenOverlaySettings()
                })
                if (alerts.overlayPermissionGranted && !state.notificationPause.paused) {
                    add(action("alerts:test", "Preview a TV pop-up", "Show a sample from Opah") { showNotificationPreview() })
                }
            }
            add(action("alerts:android", "Android notification settings") { actions.onOpenNotificationSettings() })
            if (alerts.enabled && alerts.deliveryStatus != TvAlertDeliveryStatus.AVAILABLE) {
                val deliveryMessage = when (alerts.deliveryStatus) {
                    TvAlertDeliveryStatus.NOTIFICATION_PERMISSION_REQUIRED -> "Android notification permission is required"
                    TvAlertDeliveryStatus.PARTIALLY_BLOCKED -> "One Frigate notification channel is blocked"
                    TvAlertDeliveryStatus.BLOCKED -> "Frigate notifications are blocked in Android settings"
                    TvAlertDeliveryStatus.AVAILABLE -> "Available"
                }
                add(info("alerts:delivery", "Frigate notification delivery", deliveryMessage))
                add(action("alerts:delivery:refresh", "Check notification permission again") {
                    viewModel.refreshTvAlertDeliveryStatus()
                })
            }
        }
        showSettingsList("notifications:pop-ups", "TV pop-ups", "Shared by Frigate and Home Assistant", rows)
    }

    private fun showNotificationPreview() {
        val container = (activity.application as OpahApplication).container
        dismissNotificationPreview()
        val preview = AndroidNotificationIdentity("opah_popup_preview_${java.util.UUID.randomUUID()}", 3)
        notificationPreview = preview
        container.showSetupPreview(preview, currentState.settings, active = {
            notificationPreview == preview && route.settingsPage == SettingsPage.NOTIFICATION_POPUPS &&
                activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }, shown = {})
    }

    private fun dismissNotificationPreview() {
        val preview = notificationPreview ?: return
        notificationPreview = null
        (activity.application as OpahApplication).container.dismissSetupPreview(preview)
    }

    private fun showTvAlerts(state: Phase0UiState) {
        val alerts = state.tvAlerts
        if (alerts.loading) {
            showSettingsList(
                "tv-alerts",
                "TV alerts",
                "See camera activity while another TV app is open",
                listOf(info("alerts:loading", "Loading TV alert settings", "This should take only a moment")),
            )
            return
        }
        if (!alerts.available) {
            showSettingsList(
                "tv-alerts",
                "TV alerts",
                "See camera activity while another TV app is open",
                listOf(
                    info("alerts:unavailable", "TV alerts are unavailable", alerts.errorMessage ?: "Opah could not load alert settings"),
                    action("alerts:retry", "Try again", value = "Retry") { viewModel.refresh() },
                ),
            )
            return
        }
        if (!state.modes.loadedOnce && !state.modes.loading) viewModel.loadModes()
        val recentItems = (state.review.items + state.snapshot?.recentReviewItems.orEmpty()).distinctBy(ReviewItem::id)
        val labelOptions = recentItems.flatMap(ReviewItem::objects).distinct().sorted().take(20)
        val zoneOptions = recentItems.flatMap(ReviewItem::zones).distinct().sorted().take(20)
        val identityOptions = recentItems.flatMap(ReviewItem::subLabels).distinct().sorted().take(20)
        val plateOptions = recentItems.flatMap { item ->
            item.linkedEvents.mapNotNull { it.recognizedLicensePlate }
        }.distinct().sorted().take(20)
        val rows = buildList {
            if (alerts.busy) {
                add(info("alerts:saving", "Saving TV alert settings", "Controls will be ready again in a moment"))
            }
            alerts.statusMessage?.let { add(info("alerts:status", "TV alerts", it)) }
            alerts.errorMessage?.let { add(info("alerts:error", "TV alerts need attention", it)) }
            add(
                toggle(
                    "alerts:enabled",
                    "TV alerts",
                    alerts.enabled,
                    "Show important activity while another TV app is open",
                ) {
                    if (alerts.enabled) viewModel.disableTvAlerts() else actions.onEnableTvAlerts()
                },
            )
            add(section("alerts:which", "Which activity", "Choose how much activity should appear"))
            listOf(
                AlertMode.IMPORTANT_ACTIVITY to "Important activity",
                AlertMode.ALL_DETECTED_ACTIVITY to "All detected activity",
                AlertMode.CUSTOM to "Custom",
            ).forEach { (mode, label) ->
                add(
                    choice(
                        "alerts:mode:${mode.name}",
                        label,
                        selected = alerts.mode == mode,
                    ) { viewModel.setTvAlertMode(mode) },
                )
            }
            if (alerts.mode == AlertMode.ALL_DETECTED_ACTIVITY || alerts.mode == AlertMode.CUSTOM) {
                add(section("alerts:motion", "Significant motion", "Off by default because ordinary motion can be frequent"))
                add(toggle("alerts:motion:enabled", "Include significant motion", alerts.significantMotionEnabled) {
                    viewModel.setTvAlertSignificantMotion(!alerts.significantMotionEnabled)
                })
            }
            if (alerts.mode == AlertMode.CUSTOM) {
                add(section("alerts:severity", "Custom activity", "Choose the activity you want to see"))
                add(toggle(
                    "alerts:severity:alert",
                    "Important alerts",
                    AwarenessReviewSeverity.ALERT in alerts.customSeverities,
                ) {
                    viewModel.setTvAlertCustomSeverity(
                        AwarenessReviewSeverity.ALERT,
                        AwarenessReviewSeverity.ALERT !in alerts.customSeverities,
                    )
                })
                add(toggle(
                    "alerts:severity:detection",
                    "Detections",
                    AwarenessReviewSeverity.DETECTION in alerts.customSeverities,
                ) {
                    viewModel.setTvAlertCustomSeverity(
                        AwarenessReviewSeverity.DETECTION,
                        AwarenessReviewSeverity.DETECTION !in alerts.customSeverities,
                    )
                })
                state.snapshot?.cameras.orEmpty().takeIf(List<Camera>::isNotEmpty)?.let { cameras ->
                    add(section("alerts:cameras", "Cameras", "All cameras are included until you choose specific ones"))
                    add(choice("alerts:camera:any", "All cameras", selected = alerts.cameraIds.isEmpty()) {
                        viewModel.setTvAlertAllCameras()
                    })
                    cameras.forEach { camera ->
                        add(toggle("alerts:camera:${camera.name}", camera.displayName, camera.name in alerts.cameraIds) {
                            viewModel.setTvAlertCamera(camera.name, camera.name !in alerts.cameraIds)
                        })
                    }
                }
                if (labelOptions.isNotEmpty()) {
                    add(section("alerts:labels", "Object labels", "Uses labels already seen by this TV"))
                    add(choice("alerts:label:any", "Any object", selected = alerts.labels.isEmpty()) {
                        viewModel.clearTvAlertLabels()
                    })
                    labelOptions.forEach { label ->
                        add(toggle("alerts:label:$label", label.humanize(), label in alerts.labels) {
                            viewModel.setTvAlertLabel(label, label !in alerts.labels)
                        })
                    }
                }
                if (zoneOptions.isNotEmpty()) {
                    add(section("alerts:zones", "Zones", "Uses zones already seen by this TV"))
                    add(choice("alerts:zone:any", "Any zone", selected = alerts.zones.isEmpty()) {
                        viewModel.clearTvAlertZones()
                    })
                    zoneOptions.forEach { zone ->
                        add(toggle("alerts:zone:$zone", zone.humanize(), zone in alerts.zones) {
                            viewModel.setTvAlertZone(zone, zone !in alerts.zones)
                        })
                    }
                }
                if (identityOptions.isNotEmpty()) {
                    add(section("alerts:identities", "Recognized identities", "Uses identities already seen by this TV"))
                    add(choice("alerts:identity:any", "Any identity", selected = alerts.subLabels.isEmpty()) {
                        viewModel.clearTvAlertIdentities()
                    })
                    identityOptions.forEach { identity ->
                        add(toggle("alerts:identity:$identity", identity, identity in alerts.subLabels) {
                            viewModel.setTvAlertIdentity(identity, identity !in alerts.subLabels)
                        })
                    }
                }
                if (plateOptions.isNotEmpty()) {
                    add(section("alerts:plates", "Recognized license plates", "Uses plates already seen by this TV"))
                    add(choice("alerts:plate:any", "Any plate", selected = alerts.plateLabels.isEmpty()) {
                        viewModel.clearTvAlertPlates()
                    })
                    plateOptions.forEach { plate ->
                        add(toggle("alerts:plate:$plate", plate, plate in alerts.plateLabels) {
                            viewModel.setTvAlertPlate(plate, plate !in alerts.plateLabels)
                        })
                    }
                }
                if (state.modes.modes.isNotEmpty()) {
                    add(section("alerts:modes", "Frigate Mode", "Only notify in the Modes you choose"))
                    add(choice("alerts:mode-filter:any", "Any Mode", selected = alerts.frigateModes.isEmpty()) {
                        viewModel.clearTvAlertModes()
                    })
                    state.modes.modes.forEach { mode ->
                        add(toggle("alerts:mode-filter:${mode.name}", mode.displayName, mode.name in alerts.frigateModes) {
                            viewModel.setTvAlertModeFilter(mode.name, mode.name !in alerts.frigateModes)
                        })
                    }
                }
                add(section("alerts:threat", "AI threat level", "Requires Frigate AI review summaries"))
                listOf(
                    null to "Any threat level",
                    1 to "Suspicious or critical",
                    2 to "Critical only",
                ).forEach { (level, label) ->
                    add(choice(
                        "alerts:threat:${level ?: 0}",
                        label,
                        selected = alerts.minimumThreatLevel == level,
                    ) { viewModel.setTvAlertMinimumThreatLevel(level) })
                }
            }
            add(section("alerts:privacy", "Alert preview", "Choose how much an alert can show"))
            NotificationPrivacy.entries.filterNot { it == NotificationPrivacy.NEVER_NOTIFY }.forEach { privacy ->
                val label = when (privacy) {
                    NotificationPrivacy.FULL_PREVIEW -> "Photo and details"
                    NotificationPrivacy.BLURRED_PREVIEW -> "Blurred photo"
                    NotificationPrivacy.TEXT_ONLY -> "Text only"
                    NotificationPrivacy.NEVER_NOTIFY -> "Never notify"
                }
                add(
                    choice(
                        "alerts:privacy:${privacy.name}",
                        label,
                        selected = alerts.notificationPrivacy == privacy,
                    ) { viewModel.setTvAlertPrivacy(privacy) },
                )
            }
            add(section("alerts:when", "When", "Always, or a precise daily start and end time"))
            add(
                choice(
                    "alerts:schedule:always",
                    "Always",
                    selected = alerts.schedulePreset == TvAlertSchedulePreset.ALWAYS,
                ) { viewModel.setTvAlertSchedulePreset(TvAlertSchedulePreset.ALWAYS) },
            )
            add(
                choice(
                    "alerts:schedule:custom",
                    "Custom daily time",
                    selected = alerts.schedulePreset == TvAlertSchedulePreset.CUSTOM,
                    description = if (alerts.schedulePreset == TvAlertSchedulePreset.CUSTOM) {
                        "${minuteLabel(alerts.scheduleStartMinute)} to ${minuteLabel(alerts.scheduleEndMinute)}"
                    } else {
                        "Choose exact start and end times"
                    },
                ) { showScheduleDialog(alerts.scheduleStartMinute, alerts.scheduleEndMinute) },
            )
            add(section("alerts:snooze", "Snooze", "Temporarily pause alerts"))
            listOf(
                "alerts:snooze:15" to ("15 minutes" to { viewModel.snoozeTvAlerts(15) }),
                "alerts:snooze:60" to ("1 hour" to { viewModel.snoozeTvAlerts(60) }),
                "alerts:snooze:tomorrow" to ("Until tomorrow" to { viewModel.snoozeTvAlertsUntilTomorrow() }),
                "alerts:snooze:mode" to ("Until mode changes" to { viewModel.snoozeTvAlertsUntilModeChanges() }),
            ).forEach { (key, pair) ->
                val selected = when (key) {
                    "alerts:snooze:15" -> alerts.snoozeChoice == TvAlertSnoozeChoice.FIFTEEN_MINUTES
                    "alerts:snooze:60" -> alerts.snoozeChoice == TvAlertSnoozeChoice.ONE_HOUR
                    "alerts:snooze:tomorrow" -> alerts.snoozeChoice == TvAlertSnoozeChoice.UNTIL_TOMORROW
                    else -> alerts.snoozeChoice == TvAlertSnoozeChoice.UNTIL_MODE_CHANGES
                }
                val modeAvailable = key != "alerts:snooze:mode" || state.modes.activeMode != null
                add(
                    choice(
                        key,
                        pair.first,
                        selected = selected,
                        description = if (modeAvailable) "" else "Choose a Frigate Mode before using this snooze",
                        enabled = modeAvailable,
                        action = pair.second,
                    ),
                )
            }
            if (alerts.snoozeChoice != TvAlertSnoozeChoice.NONE) {
                add(action("alerts:snooze:clear", "Clear snooze", value = "Resume") { viewModel.clearTvAlertSnoozes() })
            }
            add(section("alerts:display", "On-screen alert", "Controls the compact alert shown over other TV apps"))
            if (alerts.enabled) {
                add(action("alerts:test:frigate", "Test Frigate notifications", "Show a fictional camera alert") {
                    showChoiceDialog("Test Frigate notifications", "Opah will briefly go to the background", listOf(
                        Triple("text", "Text sample", ""), Triple("photo", "Photo sample", ""),
                    )) { selected -> actions.onTestTvAlert(selected == "photo") }
                })
            }
            add(toggle("alerts:interactive", "Interactive Frigate alerts", alerts.overlaySettings.interactiveFrigateAlerts,
                "Use the remote to act on alerts; remote control moves temporarily from your current app") {
                if (alerts.overlaySettings.interactiveFrigateAlerts) viewModel.setInteractiveFrigateAlerts(false)
                else showChoiceDialog("Interactive Frigate alerts", "Remote control moves temporarily from your current app to the alert",
                    listOf(Triple("passive", "Keep passive alerts", "Your current app keeps remote control"),
                        Triple("interactive", "Enable interactive alerts", "Choose an action, or press Back to close"))) { selected ->
                    if (selected == "interactive") viewModel.setInteractiveFrigateAlerts(true)
                }
            })
            if (alerts.overlaySettings.interactiveFrigateAlerts) add(toggle("alerts:inline-recording", "Recording previews in alerts",
                alerts.overlaySettings.inlineRecordingPreviews, "Choose Preview recording to watch here; previews start muted") {
                viewModel.setInlineRecordingPreviews(!alerts.overlaySettings.inlineRecordingPreviews)
            })
            }
        if (route.settingsPage == SettingsPage.NOTIFICATION_FRIGATE) {
            val summaryRows = rows.filter { alertSectionForKey(it.key) == null ||
                it.key == "alerts:which" || it.key.startsWith("alerts:mode:") }
            showSettingsList("tv-alerts", "Frigate alerts", "Choose when camera activity appears", summaryRows +
                action("alerts:customize", "Customize Frigate alerts", "Cameras, quiet times, and previews") {
                    openSettingsPage(SettingsPage.NOTIFICATION_FRIGATE_RULES)
                })
            return
        }
        val tabs = NativeAlertSection.entries.map { section ->
            val key = "alerts:section:${section.name}"
            handlers[key] = { alertSection = section; render(currentState) }
            NativeBrowserTab(key, section.label, alertSection == section)
        }
        showSettingsList(
            "tv-alerts:customize", "Customize Frigate alerts", "Choose cameras, quiet times, and previews",
            rows.filter { (alertSectionForKey(it.key) == alertSection || it.key in setOf("alerts:saving", "alerts:status", "alerts:error")) &&
                it.key != "alerts:which" && !it.key.startsWith("alerts:mode:") },
            tabs,
        )
    }

    private fun showPrivacy(state: Phase0UiState) {
        val privacy = state.privacy
        if (privacy.loading) {
            showSettingsList(
                "privacy",
                "Privacy",
                "Protect selected cameras and app areas with a PIN",
                listOf(info("privacy:loading", "Loading privacy settings", "This should take only a moment")),
            )
            return
        }
        if (!privacy.available) {
            showSettingsList(
                "privacy",
                "Privacy",
                "Protect selected cameras and app areas with a PIN",
                listOf(
                    info("privacy:unavailable", "Privacy settings are unavailable", privacy.errorMessage ?: "Opah could not load privacy settings"),
                    action("privacy:retry", "Try again", value = "Retry") { viewModel.refresh() },
                ),
            )
            return
        }
        val page = route.settingsPage
        val rows = buildList {
            if (page != SettingsPage.PRIVACY_GUEST) privacy.statusMessage?.let { add(info("privacy:status", "Privacy", it)) }
            privacy.errorMessage?.let { add(info("privacy:error", "Privacy needs attention", it)) }
            if (!privacy.pinConfigured) {
                add(action("privacy:create", "Create PIN", "Choose a 4 to 8 digit PIN for this TV", enabled = !privacy.busy) {
                    showCreatePinFlow()
                })
                return@buildList
            }
            when (page) {
                SettingsPage.PRIVACY_PIN -> {
                    if (privacy.pinSelectionsUnlocked) {
                        add(action("privacy:selection-lock", "Lock now", "Lock the app areas you chose", enabled = !privacy.busy) {
                            viewModel.lockPrivacyNow()
                        })
                    } else add(unlockPrivacySelections(privacy))
                    add(action("privacy:remove-pin", "Remove PIN", "Remove all Opah PIN locks from this TV", enabled = !privacy.busy) {
                        showPinDialog("Confirm PIN to remove it") { pin -> viewModel.removeLocalPin(pin) }
                    })
                }
                SettingsPage.PRIVACY_AREAS -> {
                    if (!privacy.pinSelectionsUnlocked) add(unlockPrivacySelections(privacy))
                    listOf(
                        PinScope.SETTINGS to "Settings",
                        PinScope.ADMINISTRATIVE_ACTIONS to "Administrative changes",
                        PinScope.DESTRUCTIVE_ACTIONS to "Delete and destructive actions",
                        PinScope.CLIPS_AND_INCIDENTS to "Clips and incidents",
                        PinScope.ACTIVITY_HISTORY_SEARCH to "Activity, history, and search",
                        PinScope.PRIVATE_CAMERAS to "Private cameras",
                        PinScope.HOME_ASSISTANT_ACTIONS to "Require PIN for Home Assistant buttons",
                    ).forEach { (scope, label) ->
                        add(toggle(
                            "privacy:scope:${scope.name}",
                            label,
                            scope in privacy.protectedScopes,
                            description = when (scope) {
                                PinScope.SETTINGS -> "Also protects saved connections"
                                PinScope.HOME_ASSISTANT_ACTIONS -> "When off, Home Assistant can still require a PIN for individual buttons"
                                else -> ""
                            },
                            enabled = privacy.pinSelectionsUnlocked && !privacy.busy,
                        ) { viewModel.setPinScope(scope, scope !in privacy.protectedScopes) })
                    }
                }
                SettingsPage.PRIVACY_GUEST -> {
                    if (!privacy.pinSelectionsUnlocked) {
                        add(unlockPrivacySelections(privacy))
                        return@buildList
                    }
                    val selected = state.guestSelection()
                    val auto = privacy.startInGuestMode && privacy.guestAccount == state.guestAccountKey()
                    val cameras = state.snapshot?.cameras.orEmpty().filterNot { it.name in privacy.privateCameraIds }
                    val ready = selected.isNotEmpty() && !privacy.busy
                    add(action("guest:preview", "Preview guest view", enabled = ready) {
                        showChoiceDialog("Guest cameras", "Private cameras and recordings in Clips stay hidden",
                            cameras.filter { it.name in selected }.map { Triple(it.name, it.displayName, "") }) {}
                    })
                    add(action("guest:start", "Start Guest Mode", "Until the PIN locks, anyone can leave in Settings", enabled = ready) {
                        viewModel.configureGuest(selected, auto, start = true)
                    })
                    // Keep the focused row attached during a policy write. The view model rejects repeat input.
                    add(toggle("guest:startup", "Start in Guest Mode", auto, enabled = selected.isNotEmpty() || auto) {
                        viewModel.configureGuest(selected, !auto)
                    })
                    if (cameras.isEmpty()) add(info("guest:none", "No cameras available for guests"))
                    cameras.forEach { camera ->
                        val checked = camera.name in selected
                        add(toggle("guest:camera:${camera.name}", camera.displayName, checked, enabled = true) {
                            val next = if (checked) selected - camera.name else selected + camera.name
                            viewModel.configureGuest(next, auto && next.isNotEmpty())
                        })
                    }
                }
                SettingsPage.PRIVACY_CAMERAS -> {
                    if (!privacy.pinSelectionsUnlocked) add(unlockPrivacySelections(privacy))
                    val cameras = state.snapshot?.cameras.orEmpty()
                    if (privacy.pinSelectionsUnlocked && cameras.isEmpty()) {
                        add(info("privacy:cameras:none", "No cameras available"))
                    }
                    cameras.forEach { camera ->
                        add(toggle(
                            "privacy:camera:${camera.name}",
                            camera.displayName,
                            camera.name in privacy.privateCameraIds,
                            enabled = privacy.pinSelectionsUnlocked && !privacy.busy,
                        ) { viewModel.setCameraPrivate(camera.name, camera.name !in privacy.privateCameraIds) })
                    }
                }
                else -> {
                    add(action("privacy:manage-pin", "Manage PIN", "Lock protected areas or remove the PIN") {
                        openSettingsPage(SettingsPage.PRIVACY_PIN)
                    })
                    add(action("privacy:protected-areas", "Protected areas", "Choose when Opah asks for a PIN") {
                        openSettingsPage(SettingsPage.PRIVACY_AREAS)
                    })
                    add(action("privacy:private-cameras", "Private cameras", "Choose which cameras to hide when locked") {
                        openSettingsPage(SettingsPage.PRIVACY_CAMERAS)
                    })
                    if (state.snapshot != null) add(action("privacy:guest", "Guest Mode", "Choose cameras for visitors") {
                        openSettingsPage(SettingsPage.PRIVACY_GUEST)
                    })
                }
            }
        }
        val description = when (page) {
            SettingsPage.PRIVACY_GUEST -> "Choose cameras for visitors • New cameras stay hidden"
            SettingsPage.PRIVACY_CAMERAS -> "Hidden while the Private cameras lock is active"
            SettingsPage.PRIVACY_AREAS -> "Choose what requires the Opah PIN"
            else -> ""
        }
        showSettingsList("privacy", page.label, description, rows)
    }

    private fun showGuestExit(state: Phase0UiState) {
        val privacy = state.privacy
        showList("guest", "Guest Mode", "Only the cameras chosen by the owner are available", buildList {
            privacy.errorMessage?.let { add(info("guest:error", "Guest Mode", it)) }
            if (privacy.pinConfigured && viewModel.canLeaveGuest()) {
                add(action("guest:lock", "Lock now", "Require the owner PIN to leave", enabled = !privacy.busy) {
                    viewModel.lockPrivacyNow()
                })
            }
            add(action("guest:leave", "Leave Guest Mode", enabled = !privacy.busy && privacy.available) {
                if (viewModel.canLeaveGuest()) viewModel.leaveGuest()
                else showPinDialog("Owner PIN") { viewModel.leaveGuest(it) }
            })
        })
    }

    private fun unlockPrivacySelections(privacy: app.opah.tv.ui.PrivacyUiState) =
        action("privacy:selection-lock", "Unlock to edit", enabled = !privacy.busy) {
            showPinDialog("Unlock privacy settings") { pin -> viewModel.unlockPrivacy(pin) }
        }

    private fun startupDestinations(state: Phase0UiState): Map<StartupTarget, String> = buildMap {
        put(StartupTarget(StartupTargetKind.HOME), "Cameras")
        put(StartupTarget(StartupTargetKind.LAST_VIEWED), "Last viewed")
        state.snapshot?.cameras.orEmpty().forEach { camera ->
            put(StartupTarget(StartupTargetKind.CAMERA, camera.name), camera.displayName)
        }
        state.settings.savedCameraViews.forEach { view ->
            put(StartupTarget(StartupTargetKind.SAVED_VIEW, view.id), view.name)
        }
        state.snapshot?.cameraGroups.orEmpty().forEach { group ->
            put(StartupTarget(StartupTargetKind.CAMERA_GROUP, group.name), group.displayName)
        }
        if (state.snapshot?.birdseye?.playable == true) {
            put(StartupTarget(StartupTargetKind.BIRDSEYE), "Birdseye")
        }
    }

    private fun showConnections(state: Phase0UiState) {
        val homeAssistantStatus = when (homeAssistant.state.value.phase) {
            HomeAssistantConnectionPhase.SIGN_IN_REQUIRED -> "Sign in again"
            HomeAssistantConnectionPhase.ERROR -> "Needs attention"
            HomeAssistantConnectionPhase.DISCONNECTED -> "Not connected"
            HomeAssistantConnectionPhase.CONNECTED, HomeAssistantConnectionPhase.READY -> "Connected"
            else -> "Connecting"
        }
        val frigateStatus = when {
            state.activeProfile != null && state.snapshot != null -> "Connected"
            state.savedProfile != null -> "Needs attention"
            else -> "Not connected"
        }
        val rows = buildList {
            add(action("connection:frigate", "Frigate", frigateStatus,
                if (state.savedProfile != null || state.activeProfile != null) "Manage" else "Connect") {
                openSettingsPage(SettingsPage.CONNECTION_FRIGATE)
            })
            add(action("connection:home-assistant", "Home Assistant", homeAssistantStatus,
                if (homeAssistant.hasSession()) "Manage" else "Connect") {
                openSettingsPage(SettingsPage.CONNECTION_HOME_ASSISTANT)
            })
            val progress = app.opah.tv.setup.GuidedSetupStore(activity).read()
            if (state.savedProfile == null || !homeAssistant.hasSession() ||
                (progress.services != null && !progress.completed)
            ) {
                add(action("connection:setup", if (progress.services != null && !progress.completed) "Resume setup" else "Guided setup") {
                    openSettingsPage(SettingsPage.CONNECTION_SETUP)
                })
            }
            if (state.savedProfile != null || state.activeProfile != null || homeAssistant.hasSession()) {
                add(action("connection:check", "Check setup", "Check your saved connections") {
                    openSettingsPage(SettingsPage.CONNECTION_CHECK)
                })
            }
        }
        showSettingsList("connections", "Connections", "Connect this TV to your home", rows)
    }

    private fun showHomeAssistantSettings(page: SettingsPage) {
        val managesNotifications = page == SettingsPage.NOTIFICATION_HOME_ASSISTANT
        val locked = connectionsAccess(currentState.privacy) == ConnectionsAccess.LOCKED
        if (activeHomeAssistantSetup != null && (activeSurfaceKey == "settings:ha-first-sign-in") != locked) {
            activeHomeAssistantSetup?.close()
            activeHomeAssistantSetup = null
        }
        val container = (activity.application as OpahApplication).container
        val setup = activeHomeAssistantSetup ?: NativeHomeAssistantSetup(
            activity = activity,
            canManage = { connectionsAccess(currentState.privacy) == ConnectionsAccess.ALLOWED },
            canSignIn = {
                connectionsAccess(currentState.privacy) != ConnectionsAccess.UNAVAILABLE &&
                    container.canStartHomeAssistantSetup()
            },
            part = if (managesNotifications) HomeAssistantSettingsPart.NOTIFICATIONS else HomeAssistantSettingsPart.CONNECTION,
            openNotifications = { openSettingsPage(SettingsPage.NOTIFICATION_HOME_ASSISTANT) },
            openPopupSettings = { openSettingsPage(SettingsPage.NOTIFICATION_POPUPS) },
            confirmDisconnect = { disconnect ->
                showChoiceDialog("Disconnect Home Assistant?", "Messages will stop on this TV", listOf(
                    Triple("keep", "Keep connection", ""), Triple("disconnect", "Disconnect", "Remove the saved Home Assistant sign-in"),
                )) { choice ->
                    if (choice == "disconnect") runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "disconnecting Home Assistant", disconnect)
                }
            },
        ).also { it.createContent() }
        // First sign-in can open with Settings locked. Use a separate surface without
        // the Settings category list or any editable settings from the saved connection.
        if (locked) {
            showLockedHomeAssistantSetup(setup)
        } else {
            showSettingsPane(page.label, page.description, emptyList(), currentState, detailContent = setup.view)
        }
        activeHomeAssistantSetup = setup
        activeHomeAssistantPage = page
    }

    private fun showLockedHomeAssistantSetup(setup: NativeHomeAssistantSetup) {
        if (activeSurfaceKey == "settings:ha-first-sign-in") return
        clearActiveSurface()
        setContentInsets(fullScreen = false)
        activeSurfaceKey = "settings:ha-first-sign-in"
        contentHost.removeAllViews()
        contentHost.addView(setup.view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setup.view.post { if (!root.navigationOpen && setup.view.isShown) setup.view.requestFocus(View.FOCUS_DOWN) }
    }

    private fun showGuidedSetup(page: SettingsPage) {
        val checkOnly = page == SettingsPage.CONNECTION_CHECK
        val setup = activeGuidedSetup ?: NativeGuidedSetup(
            activity,
            LiveGuidedSetupActions(activity, viewModel,
                pin = {
                    showPinDialog("Create a PIN for settings") { first ->
                        showPinDialog("Enter the PIN again", onCancelled = { first.fill('\u0000') }) { second ->
                            viewModel.setupLocalPin(first, second, setOf(PinScope.SETTINGS))
                        }
                    }
                },
                privacy = { openSettingsPage(SettingsPage.PRIVACY) },
                finished = { progress, completed ->
                    configuredStartupApplied = true
                    if (!checkOnly && completed && progress.services?.frigate == true &&
                        currentState.activeProfile != null && currentState.snapshot != null
                    ) navigate(NativeDestination.HOME)
                    else openSettingsPage(SettingsPage.CONNECTION)
                }),
            checkOnly = checkOnly,
            resumeOnOpen = !checkOnly,
            repairConnection = { service ->
                openSettingsPage(if (service == app.opah.tv.setup.SetupServices.FRIGATE) SettingsPage.CONNECTION_FRIGATE
                    else SettingsPage.CONNECTION_HOME_ASSISTANT)
            },
        )
        showSettingsPane(page.label, page.description, emptyList(), currentState, detailContent = setup.view)
        activeGuidedSetup = setup
        activeGuidedSetupPage = page
    }

    private fun connectionRows(state: Phase0UiState): List<NativeRowModel> {
        val profile = state.activeProfile ?: state.savedProfile
        return buildList {
            if (profile == null) {
                add(info("connection:welcome", "Connect Frigate", "Watch cameras and recordings from your Frigate server"))
                state.errorMessage?.let { add(info("connection:error", "Connection needs attention", it)) }
                add(action("connection:connect", "Connect Frigate", value = "Sign in") {
                    showConnectionDialog("", "", "", "8554")
                })
                return@buildList
            }
            add(section("connection:heading", "Frigate connection"))
            add(info("connection:server", "Server", profile.apiBaseUrl))
            add(
                info(
                    "connection:user",
                    "Access",
                    when {
                        profile.proxyId != null -> "Proxy sign-in"
                        profile.withoutSignIn -> "Without Frigate sign-in"
                        else -> profile.username
                    },
                ),
            )
            if (state.savedSessionRecoveryAvailable) {
                add(info("connection:unavailable", "Frigate is unavailable", state.errorMessage ?: "Try the saved connection again"))
                add(action("connection:retry", "Try again", value = "Reconnect") { viewModel.retrySavedSession() })
            }
            add(action("connection:edit", "Change connection", "Change the server or sign-in options", "Open") {
                showConnectionDialog(
                    profile.apiBaseUrl,
                    profile.username,
                    profile.rtspHostOverride.orEmpty(),
                    profile.rtspPort.toString(),
                    profile.withoutSignIn,
                    profile.proxyId != null,
                )
            })
            if (profile.proxyId == null) add(action("connection:rtsp:advanced", "Advanced", "Change the live video route") {
                openSettingsPage(SettingsPage.CONNECTION_FRIGATE_ADVANCED)
            })
            if (state.activeProfile != null) {
                add(action("connection:server-info", "Server info", "See performance and recording space") {
                    openSettingsPage(SettingsPage.SYSTEM)
                })
                val administration = buildList {
                    if (viewModel.offersExportPresets(state)) {
                        add(Triple("presets", "Export presets", "Save video settings for History exports"))
                    }
                    if (state.snapshot?.capabilities?.supports(FrigateFeature.LOCAL_ACCOUNTS) == true) {
                        add(Triple("accounts", "Local accounts", "Review the people and roles saved in Frigate"))
                        if (state.snapshot.capabilities.supports(FrigateFeature.SERVER_CONFIGURATION)) {
                            add(Triple("roles","Camera access roles","Choose which cameras an account can use"))
                        }
                    }
                    if (state.snapshot?.capabilities?.supports(FrigateFeature.SERVER_CONFIGURATION) == true) {
                        add(Triple("config", "Server configuration", "Review detection and recording settings"))
                        add(Triple("cameras", "Manage cameras", "Browse camera inputs or add a camera to Frigate"))
                        add(Triple("detectors", "Object detectors", "Review the server hardware that checks camera pictures"))
                        add(Triple("inputs", "Camera inputs", "Choose the source for recording, detection and audio"))
                        add(Triple("motionMasks", "Motion masks", "Draw the parts of a camera picture where motion is ignored"))
                        add(Triple("objectMasks", "Object masks", "Choose where Frigate should ignore detected objects"))
                        add(Triple("zones", "Zones", "Choose which parts of a camera picture count as a named area"))
                        add(Triple("renditions", "TV-compatible streams", "Create or remove a converted camera stream"))
                        if (state.snapshot.capabilities.supports(FrigateFeature.PROFILE_MODES)) add(Triple("modeDefinitions","Manage Modes","Edit camera settings for a Mode"))
                    }
                    if (state.snapshot?.capabilities?.supports(FrigateFeature.SEMANTIC_TRIGGERS) == true &&
                        state.privacy.ownerRecognitionDisclosure == app.opah.tv.privacy.RecognitionDisclosure.SHOW_ALL) {
                        add(Triple("triggers", "Activity triggers", "Manage what happens when future activity matches"))
                    }
                    if (viewModel.offersTrainingLibrary(FrigateFeature.CLASSIFIER_TRAINING)) {
                        add(Triple("classifiers", "Train a model", "Label examples and follow Frigate’s training progress"))
                    }
                    if (viewModel.offersFaceLibrary()) {
                        add(Triple("faces", "Face library", "Review examples and correct their names"))
                    }
                    if (state.snapshot?.capabilities?.supports(FrigateFeature.MEDIA_MAINTENANCE) == true) {
                        add(Triple("media", "Check media files", "Find stored files no longer linked to recordings or activity"))
                    }
                }
                if (!profile.withoutSignIn && !state.privacy.guestModeActive && administration.isNotEmpty()) {
                    add(action("connection:administration", "Administration", "Manage Frigate on this server") {
                        runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "server administration") {
                            showChoiceDialog("Administration", "Tools for this Frigate server", administration) {
                                when (it) {
                                    "media" -> showMediaMaintenance()
                                    "accounts" -> showLocalAccounts()
                                    "config" -> showServerConfiguration()
                                    "detectors" -> showServerDetectors()
                                    "inputs" -> showCameraInputs()
                                    "cameras" -> showCameraEnrollment()
                                    "motionMasks" -> showCameraMasks(app.opah.tv.data.CameraMaskTarget.Motion)
                                    "objectMasks" -> showCameraMasks(app.opah.tv.data.CameraMaskTarget.Objects())
                                    "zones" -> showCameraZones()
                                    "faces" -> showFaceLibrary()
                                    "classifiers" -> showClassifierTraining()
                                    "renditions" -> showManagedRenditions()
                                    "triggers" -> showSemanticTriggers()
                                    "roles" -> showCameraRoles()
                                    "modeDefinitions" -> showModeDefinitions()
                                    "presets" -> showExportPresets()
                                }
                            }
                        }
                    })
                }
            }
            if (state.activeProfile != null) add(action("connection:signout", "Sign out", "Keep the server address on this TV", "Sign out") {
                viewModel.logout(forgetServer = false)
            })
            add(action("connection:forget", "Forget this server", "Remove the saved server and sign-in", "Forget") {
                runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "forgetting this server") {
                    viewModel.logout(forgetServer = true)
                }
            })
        }
    }

    private fun showExportPresets(message: String = "", select: ((app.opah.tv.data.NamedExportPreset) -> Unit)? = null) {
        val account = currentState.guestAccountKey() ?: return
        val epoch = currentState.privacy.epoch
        val location = currentLocation()
        val playback = currentState.playback
        fun active() = currentLocation() == location && currentState.playback === playback &&
            currentState.guestAccountKey() == account && currentState.privacy.epoch == epoch && viewModel.offersExportPresets()
        activity.lifecycleScope.launch {
            val list = try { viewModel.exportPresets(account) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (active()) showReadingDialog("Export presets", "", "Could not verify this account's saved presets")
                    return@launch
                }
            if (!active()) return@launch
            val choices = buildList {
                if (select == null) add(Triple("new", "Create preset", "Choose a speed, format and size"))
                list.forEachIndexed { i, item -> add(Triple(i.toString(), item.name, item.description)) }
            }
            if (choices.isEmpty()) {
                showReadingDialog("Saved presets", "", "Create a preset in Settings → Connections → Frigate → Administration")
                return@launch
            }
            showPagedChoices("Export presets", message.ifBlank { "Saved for this Frigate account on this TV" }, choices) { key ->
                if (!active()) return@showPagedChoices
                val original = key.toIntOrNull()?.let(list::getOrNull)
                if (select != null) {
                    original?.let(select)
                } else showExportPresetEditor(original,
                    choose = { title, detail, rows, done -> if (active()) showChoiceDialog(title, detail, rows, onComplete = done) },
                    enterName = { initial, done -> if (active()) showTextEntryDialog("Preset name", "Use up to 40 characters", initial, onComplete = done) },
                ) { replacement ->
                    if (active()) activity.lifecycleScope.launch {
                        val note = try {
                            viewModel.editExportPreset(account, original, replacement)
                            if (replacement == null) "Preset removed" else "Preset saved"
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { "Could not save • Check for a changed preset or a name already in use" }
                        if (active()) showExportPresets(note)
                    }
                }
            }
        }
    }

    private fun cameraAdminDialogAccess(): () -> Boolean {
        val start = viewModel.state.value
        val location = currentLocation()
        return { stateJob?.isActive == true && currentLocation() == location &&
            viewModel.state.value.activeProfile == start.activeProfile && viewModel.state.value.snapshot?.user == start.snapshot?.user &&
            viewModel.state.value.privacy.epoch == start.privacy.epoch && !viewModel.state.value.privacy.guestModeActive }
    }

    private fun showCameraEnrollment() {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Manage cameras", "", message) }
        val rows = listOf(Triple("browse", "Browse cameras", "Review the inputs for a camera"),
            Triple("add", "Add camera", "Start or check a saved addition"),
            Triple("refresh", "Refresh camera list", "Discover cameras after Frigate restarts"),
            Triple("remove", "Remove camera", "Review what Frigate will delete"))
        showPagedChoices("Manage cameras", "", rows) { action ->
            if (!active()) return@showPagedChoices
            when (action) {
                "browse" -> showCameraInputs()
                "refresh" -> viewModel.retrySavedSession()
                "remove" -> showCameraRemoval()
                "add" -> activity.lifecycleScope.launch {
                    val service = try { viewModel.openCameraEnrollment() }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) { note("Refresh the camera list and unlock the cameras to add a source"); return@launch }
                    if (active()) NativeCameraEnrollment(service, activity.lifecycleScope, active,
                        choose = { title, hint, choices, next -> if (active()) showPagedChoices(title, hint, choices, next) },
                        enter = { title, hint, secret, next ->
                            if (active()) showTextEntryDialog(title, hint, "", secret = secret, onComplete = next)
                        }, note = ::note).open()
                }
            }
        }
    }

    private fun showCameraRemoval(confirmed: app.opah.tv.data.CameraRemovalReview? = null) {
        val active = cameraAdminDialogAccess()
        val start = viewModel.state.value
        val owner = start.snapshot?.user ?: return
        val location = currentLocation()
        fun note(message: String) { if (active()) showReadingDialog("Remove camera", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openCameraRemoval() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Refresh the camera list and unlock the cameras to review removal"); return@launch }
            if (!active()) return@launch
            NativeCameraRemoval(service, activity.lifecycleScope, active,
                choose = { title, hint, choices, next -> if (active()) showPagedChoices(title, hint, choices, next) },
                protect = { review -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "removing a camera and its recordings") {
                    showCameraRemoval(review)
                } }, reopen = { camera ->
                    val expected = owner.copy(allowedCameras = owner.allowedCameras - camera)
                    fun sameOwner(now: Phase0UiState) = stateJob?.isActive == true && currentLocation() == location &&
                        now.activeProfile == start.activeProfile && !now.privacy.guestModeActive &&
                        now.privacy.epoch == start.privacy.epoch && now.snapshot?.user == expected
                    activity.lifecycleScope.launch {
                        val now = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                            viewModel.state.first { !sameOwner(it) ||
                                it.snapshot?.capabilities?.supports(FrigateFeature.SERVER_CONFIGURATION) == true }
                        }
                        if (now != null && sameOwner(viewModel.state.value)) showCameraRemoval()
                    }
                }, cameraName = { cameraDisplayName(it, currentState) }, note = ::note)
                .open(start.snapshot.cameras.map { it.name }.filter { app.opah.tv.data.editableConfigCamera(it) }, confirmed)
        }
    }

    private fun showCameraInputs() {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Camera inputs", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openCameraInputs() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock the cameras to review inputs"); return@launch }
            if (!active()) return@launch
            val editor = NativeCameraInputs(service, activity.lifecycleScope, active, name = { cameraDisplayName(it, currentState) },
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) }, note = ::note)
            val cameras = currentState.snapshot?.cameras.orEmpty().filter {
                app.opah.tv.data.editableConfigCamera(it.name) && it.name.toIntOrNull() == null
            }
            if (cameras.isEmpty()) note("No camera inputs are available")
            else showPagedChoices("Camera inputs", "Choose a camera", cameras.mapIndexed { i, cam ->
                Triple("camera$i", cam.displayName, "")
            }) { key -> if (active()) editor.open(cameras[key.removePrefix("camera").toInt()].name) }
        }
    }

    private fun showServerDetectors() {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Object detectors", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openServerDetectors() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock the cameras to review detectors"); return@launch }
            if (active()) NativeServerDetectors(service, activity.lifecycleScope, active,
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) },
                enter = { title, hint, value, next -> if (active()) showTextEntryDialog(title, hint, value, onComplete = next) },
                note = ::note, name = { cameraDisplayName(it, currentState) }).open()
        }
    }

    private fun showClassifierTraining() {
        val sameScreen = cameraAdminDialogAccess()
        val active = { sameScreen() && viewModel.offersTrainingLibrary(FrigateFeature.CLASSIFIER_TRAINING) }
        fun note(text: String) { if (active()) showReadingDialog("Train a model", "", text) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openClassifierTraining() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock the cameras to review models"); return@launch }
            if (!active()) return@launch
            NativeClassifierTraining(service, activity.lifecycleScope, active,
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) },
                picture = { title, bitmap, rows, next ->
                    if (active()) showChoiceDialog(title, "", rows, preview = { bitmap.takeIf { active() } },
                        verifyPreview = { service.confirmAccess(); active() }, onComplete = next)
                },
                enter = { title, hint, next -> if (active()) showTextEntryDialog(title, hint, "", onComplete = next) },
                drawRegion = { camera, original, next ->
                    activity.lifecycleScope.launch {
                        if (!active()) return@launch
                        val frame = viewModel.refreshCameraImage(camera, 720).getOrNull()?.bitmap
                        if (!active()) return@launch
                        if (frame == null) note("Could not load this camera picture")
                        else classifierRegionEditor(activity, createDialog(), frame, original) { crop ->
                            if (active()) next(crop)
                        }.show()
                    }
                },
                follow = { first, read -> if (active()) followClassifierTraining(first, active, read) },
                note = ::note, cameraName = { cameraDisplayName(it, currentState) }).open()
        }
    }

    private fun followClassifierTraining(first: app.opah.tv.data.ClassifierProgress, active: () -> Boolean,
        read: suspend () -> app.opah.tv.data.ClassifierProgress) {
        var job: Job? = null
        val dialog = createDialog { job?.cancel() }
        val panel = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
        }
        panel.addView(TextView(activity).apply { text = first.examples.model.name; textSize = 22f; setTextColor(NativeTheme.palette.text) })
        val status = TextView(activity).apply {
            text = first.message; textSize = 16f; setTextColor(NativeTheme.palette.text)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.addView(status)
        val close = android.widget.Button(activity).apply {
            text = context.getString(R.string.tv_close); isAllCaps = false; tag = "training:close"; setOnClickListener { dialog.dismiss() }
        }
        panel.addView(close)
        dialog.setContentView(panel); dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.show(); dialog.window?.setLayout(activity.dp(560), ViewGroup.LayoutParams.WRAP_CONTENT); close.requestFocus()
        job = activity.lifecycleScope.launch {
            var current = first
            while (dialog.isShowing && active() && !current.completed && !current.failed && (current.training || current.request != null)) {
                delay(4000)
                if (!dialog.isShowing || !active()) break
                try { current = read() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (dialog.isShowing && active()) status.text = status.context.getString(R.string.tv_connection_interrupted_checking_for_the_same_training_run)
                    continue
                }
                if (active() && dialog.isShowing) status.text = current.message
            }
            if (dialog.isShowing && !active()) dialog.dismiss()
        }
    }

    private fun showFaceLibrary(removal: app.opah.tv.data.ReviewedFace? = null) {
        val sameScreen = cameraAdminDialogAccess()
        val active = { sameScreen() && viewModel.offersFaceLibrary() }
        val account = currentState.guestAccountKey()
        val profile = currentState.activeProfile
        activity.lifecycleScope.launch {
            val library = try { viewModel.openFaceLibrary() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) {
                if (active()) showReadingDialog("Face library", "", "Could not open the library • Check your access in Frigate")
                return@launch
            }
            if (!active()) return@launch
            val screen = NativeFaceLibrary(library, activity.lifecycleScope, active,
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) },
                picture = { title, hint, bitmap, rows, next ->
                    if (active()) showChoiceDialog(title, hint, rows, preview = { bitmap.takeIf { active() } },
                        verifyPreview = { library.confirmPreviewAccess(); active() }, onComplete = next)
                },
                enter = { next -> if (active()) showTextEntryDialog("Name this example", "Name", "", onComplete = next) },
                note = { message -> if (active()) showReadingDialog("Face library", "", message) },
                protect = { reviewed ->
                    if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "removing a face example") {
                        if (currentState.guestAccountKey() == account && currentState.activeProfile == profile && viewModel.offersFaceLibrary()) {
                            showFaceLibrary(reviewed)
                        }
                    }
                })
            if (removal == null) screen.open() else screen.confirmRemoval(removal)
        }
    }

    private fun showSemanticTriggers() {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Activity triggers", "", message) }
        val cameras = viewModel.triggerCameras()
        if (cameras.isEmpty()) { note("No cameras are available for this action"); return }
        showPagedChoices("Activity triggers", "Choose a camera", cameras.map { Triple(it.name,it.displayName,"") }) { camera ->
            activity.lifecycleScope.launch {
                val service = try { viewModel.openSemanticTriggers(camera) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { note("Could not open this camera’s triggers"); return@launch }
                if (active()) NativeSemanticTriggers(service,cameraDisplayName(camera,currentState),activity.lifecycleScope,active,
                    choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                    enter = { title,hint,value,next -> if (active()) showTextEntryDialog(title,hint,value,onComplete = next) },
                    note = ::note, pending = { showTriggerAuthoring(camera,null) }, remove = { item ->
                        runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "removing an activity trigger") { showTriggerRemoval(camera,item) }
                    }, matching = { showTriggerMatching(camera,it,null) }).open()
            }
        }
    }

    private fun showTriggerAuthoring(camera: String, draft: app.opah.tv.data.TriggerDraft?) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Activity trigger", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openTriggerAuthoring(camera) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Could not open this camera’s triggers"); return@launch }
            if (active()) NativeTriggerAuthoring(service,cameraDisplayName(camera,currentState),activity.lifecycleScope,active,
                choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                enter = { title,hint,value,next -> if (active()) showTextEntryDialog(title,hint,value,onComplete = next) },
                note = ::note, formatTime = { formatDateTime(it) },useExisting = { showTriggerMatching(camera,null,it) }).open(draft)
        }
    }

    private fun showTriggerMatching(camera: String, item: app.opah.tv.data.SemanticTriggerEntry?, replacement: app.opah.tv.data.TriggerDraft?) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Matching settings", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openTriggerMatching(camera) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Could not check this camera’s triggers"); return@launch }
            if (active()) NativeTriggerMatching(service,cameraDisplayName(camera,currentState),activity.lifecycleScope,active,
                choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                enter = { title,hint,value,next -> if (active()) showTextEntryDialog(title,hint,value,onComplete = next) },
                note = ::note, formatTime = { formatDateTime(it) }).open(item,replacement)
        }
    }

    private fun showTriggerRemoval(camera: String, item: app.opah.tv.data.SemanticTriggerEntry?) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Remove trigger", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openTriggerRemovals(camera) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Could not check this camera’s triggers"); return@launch }
            if (active()) NativeTriggerRemoval(service,cameraDisplayName(camera,currentState),activity.lifecycleScope,active,
                choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                note = ::note).open(item)
        }
    }

    private fun showManagedRenditions() {
        val start = viewModel.state.value
        val location = currentLocation()
        fun active() = stateJob?.isActive == true && currentLocation() == location &&
            viewModel.state.value.activeProfile == start.activeProfile && viewModel.state.value.snapshot?.user == start.snapshot?.user &&
            viewModel.state.value.privacy.epoch == start.privacy.epoch && !viewModel.state.value.privacy.guestModeActive
        fun note(message: String) { if (active()) showReadingDialog("TV-compatible streams", "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openManagedRenditions() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { note("Sign in as an administrator and unlock all cameras"); return@launch }
            if (active()) NativeManagedRenditions(activity.lifecycleScope,service,::active,{ cameraDisplayName(it,currentState) },
                choose = { title,hint,rows,next -> if (active()) showPagedChoices(title,hint,rows,next) },
                note = ::note,
                protect = { remove -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "removing a TV stream", remove) },
                play = { camera,alias -> if (!viewModel.playManagedRendition(camera,alias,::active)) note("Could not open this stream • Check Frigate and try again") }
            ).open()
        }
    }

    private fun showServerConfiguration() {
        val start = currentState
        val location = currentLocation()
        fun active() = stateJob?.isActive == true && currentLocation() == location &&
            currentState.activeProfile == start.activeProfile && currentState.snapshot?.user == start.snapshot?.user &&
            currentState.privacy.epoch == start.privacy.epoch && !currentState.privacy.guestModeActive
        activity.lifecycleScope.launch {
            val service = try { viewModel.openServerConfiguration() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (active()) showReadingDialog("Server configuration", "", "Sign in as an administrator and unlock all cameras")
                    return@launch
                }
            if (active()) NativeServerConfiguration(activity.lifecycleScope, service, ::active, { cameraDisplayName(it, currentState) },
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) },
                number = { title, hint, initial, next -> if (active()) showTextEntryDialog(title, hint, initial, onComplete = next) },
                reading = { title, hint -> if (active()) showReadingDialog(title, "", hint) },
                protect = { save -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "changing recording retention", save) }).open()
        }
    }

    private fun showCameraMasks(target: app.opah.tv.data.CameraMaskTarget, removal: Pair<app.opah.tv.data.CameraMaskList, String>? = null) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog(target.title, "", message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openCameraMasks() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock the cameras to edit masks"); return@launch }
            if (!active()) return@launch
            val editor = NativeCameraMasks(service, activity.lifecycleScope, active,
                choose = { title, hint, rows, next -> if (active()) showPagedChoices(title, hint, rows, next) },
                enter = { title, hint, initial, next -> if (active()) showTextEntryDialog(title, hint, initial, onComplete = next) },
                draw = { camera, points, next -> drawCameraArea(camera,points,active,::note,next) },
                protectRemoval = { row, id -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "removing a " + row.target.noun) {
                    showCameraMasks(row.target,row to id)
                } },
                cameraName = { cameraDisplayName(it,currentState) }, note = ::note)
            if (removal != null) editor.removal(removal.first, removal.second)
            else {
                val cameras = currentState.snapshot?.cameras.orEmpty().filter { app.opah.tv.data.editableConfigCamera(it.name) }
                showPagedChoices(target.title, "Choose a camera", cameras.map { Triple(it.name,it.displayName,"") }) {
                    if (active()) {
                        if (target is app.opah.tv.data.CameraMaskTarget.Objects) editor.chooseObjects(it) else editor.open(it,target)
                    }
                }
            }
        }
    }

    private fun drawCameraArea(camera: String, points: List<app.opah.tv.data.model.MotionSearchPoint>,
        active: () -> Boolean, note: (String) -> Unit, next: (List<app.opah.tv.data.model.MotionSearchPoint>) -> Unit) {
        activity.lifecycleScope.launch {
            if (!active()) return@launch
            val bitmap = viewModel.refreshCameraImage(camera,720).getOrNull()?.bitmap
            if (!active()) return@launch
            if (bitmap == null) note("Could not load this camera picture • Check the camera and try again")
            else motionPolygonEditor(activity,bitmap,points,createDialog()) { result -> if (active()) next(result) }.show()
        }
    }

    private fun showCameraZones(removal: Pair<app.opah.tv.data.ZoneList,String>? = null) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Zones","",message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openCameraZones() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock the cameras to edit zones"); return@launch }
            if (!active()) return@launch
            val editor = NativeCameraZones(service,activity.lifecycleScope,active,
                choose = { title,hint,rows,next -> if (active()) showPagedChoices(title,hint,rows,next) },
                enter = { title,hint,value,next -> if (active()) showTextEntryDialog(title,hint,value,onComplete=next) },
                draw = { camera,points,next -> drawCameraArea(camera,points,active,::note,next) },
                protect = { data,id -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS,"removing a zone") {
                    showCameraZones(data to id)
                } },
                name = { cameraDisplayName(it,currentState) }, note = ::note)
            if (removal != null) editor.removal(removal.first,removal.second)
            else {
                val cameras = currentState.snapshot?.cameras.orEmpty().filter { app.opah.tv.data.editableConfigCamera(it.name) }
                showPagedChoices("Zones","Choose a camera",cameras.map { Triple(it.name,it.displayName,"") }) { if (active()) editor.open(it) }
            }
        }
    }

    private fun showModeDefinitions(removal: app.opah.tv.data.ModeReading? = null) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Manage Modes","",message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openModeDefinitions() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock all cameras to edit Modes"); return@launch }
            if (!active()) return@launch
            val editor = NativeModeDefinitions(service,activity.lifecycleScope,active,
                choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                enter = { title,hint,initial,next -> if (active()) showTextEntryDialog(title,hint,initial,onComplete=next) },
                protectRemoval = { row -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS,"removing a Mode") { showModeDefinitions(row) } },
                cameraName = { cameraDisplayName(it,currentState) },refreshModes = { viewModel.loadModes(force=true) },note = ::note)
            if (removal == null) editor.open() else editor.removal(removal)
        }
    }

    private fun showCameraRoles(reviewed: app.opah.tv.data.CameraRoleReview? = null, remove: Boolean = false) {
        val active = cameraAdminDialogAccess()
        fun note(message: String) { if (active()) showReadingDialog("Camera access roles","",message) }
        activity.lifecycleScope.launch {
            val service = try { viewModel.openCameraRoles() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { note("Sign in as an administrator and unlock all cameras to manage roles"); return@launch }
            if (!active()) return@launch
            val roles = NativeCameraRoles(service,activity.lifecycleScope,active,
                choose = { title,detail,rows,next -> if (active()) showPagedChoices(title,detail,rows,next) },
                enter = { title,hint,initial,next -> if (active()) showTextEntryDialog(title,hint,initial,onComplete=next) },
                protect = { role,deleting -> if (active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS,"changing camera access") {
                    showCameraRoles(role,deleting)
                } }, name = { cameraDisplayName(it,currentState) },note = ::note)
            if (reviewed == null) roles.open() else roles.edit(reviewed,remove)
        }
    }

    private fun showLocalAccounts(message: String = "") {
        val starting = currentState
        val origin = route
        fun active() = currentState.activeProfile == starting.activeProfile && !currentState.privacy.guestModeActive &&
            currentState.snapshot?.user == starting.snapshot?.user && route == origin
        activity.lifecycleScope.launch {
            val list = try { viewModel.openLocalAccounts().load() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (active()) showReadingDialog("Local accounts", "Could not open local accounts", "Check the Frigate connection and unlock all cameras")
                    return@launch
                }
            if (!active()) return@launch
            if (!list.enabled) {
                showReadingDialog("Local accounts", "Frigate local sign-in is off", "Manage access on the server or with its sign-in provider")
                return@launch
            }
            fun change(self: Boolean = false, write: suspend (app.opah.tv.data.LocalAccounts) -> String) {
                if (!active()) return
                activity.lifecycleScope.launch {
                    val note = try { write(viewModel.openLocalAccounts()) }
                        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { "Could not confirm the change • Review the account in Frigate" }
                    if (self) {
                        if (active()) android.widget.Toast.makeText(activity, note, android.widget.Toast.LENGTH_LONG).show()
                        viewModel.signOutAfterAccountChange(starting.activeProfile, starting.snapshot?.user?.username)
                    } else if (active()) showLocalAccounts(note)
                }
            }
            fun password(name: String, accepted: (String) -> Unit) {
                showTextEntryDialog("New password", "Enter at least 12 characters for $name", "", secret = true) { value ->
                    if (active() && value.codePointCount(0, value.length) >= 12) accepted(value)
                    else if (active()) showLocalAccounts("Use at least 12 characters for the password")
                }
            }
            val rows = list.accounts.mapIndexed { index, user -> Triple("user:$index", user.name, user.role) } +
                Triple("create", "Add local account", "")
            showPagedChoices("Local accounts", message.ifEmpty { "Manage accounts stored by Frigate" }, rows) { key ->
                if (key == "create") {
                    showTextEntryDialog("Account name", "Use letters, numbers, dots or underscores", "") { name ->
                        if (!active()) return@showTextEntryDialog
                        if (!app.opah.tv.data.validLocalUsername(name) || list.accounts.any { it.name == name }) {
                            showLocalAccounts("Choose a valid, unused account name")
                            return@showTextEntryDialog
                        }
                        val roles = list.roles.sortedBy { it != "viewer" }
                        showPagedChoices("New account role", name, roles.mapIndexed { i, role -> Triple(i.toString(), role, "") }) { key ->
                            val role = roles[key.toInt()]
                            showChoiceDialog("Add local account?", "$name • $role", listOf(
                                Triple("back", "Go back", ""), Triple("add", "Set password and add", ""))) {
                                if (it == "add" && active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "adding an account") {
                                    password(name) { value -> change { it.create(name, role, value) } }
                                }
                            }
                        }
                    }
                    return@showPagedChoices
                }
                val account = list.accounts[key.substringAfter(':').toInt()]
                val roles = (if (account.name == "admin") emptyList() else list.roles.mapIndexed { index, role ->
                    Triple("role:$index", role, if (role == account.role) "Current role" else "")
                }) + listOfNotNull(Triple("password", "Reset password", ""), Triple("remove", "Remove account", "").takeIf { account.name != "admin" })
                showPagedChoices("Manage ${account.name}", "Current role • ${account.role}", roles) choose@{ choice ->
                    if (choice == "password" || choice == "remove") {
                        val self = account.name == starting.snapshot?.user?.username
                        val remove = choice == "remove"
                        val detail = if (remove) "This removes ${account.name} from Frigate" else "This replaces the password for ${account.name}"
                        showChoiceDialog(if (remove) "Remove account?" else "Reset password?", detail + if (self) " • This is your account" else "",
                            listOf(Triple("back", "Go back", ""), Triple("confirm", if (remove) "Remove account" else "Set new password", ""))) {
                            if (it == "confirm" && active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "changing an account") {
                                if (remove) change(self) { it.remove(account) }
                                else password(account.name) { value -> change { it.changePassword(account, value) } }
                            }
                        }
                        return@choose
                    }
                    val role = list.roles[choice.substringAfter(':').toInt()]
                    if (role == account.role) {
                        showLocalAccounts()
                    } else {
                        val self = account.name == starting.snapshot?.user?.username
                        val detail = "${account.name} • ${account.role} → $role" + if (self) " • You will sign in again to use your new permissions" else ""
                        showChoiceDialog("Change Frigate role?", detail, listOf(
                            Triple("keep", "Keep current role", ""), Triple("change", "Change role", ""),
                        )) { confirm ->
                            if (confirm == "change" && active()) runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "changing a role") {
                                change(self) { it.changeRole(account, role) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun showPagedChoices(title: String, description: String, rows: List<Triple<String, String, String>>, selected: (String) -> Unit) {
        val pages = rows.chunked(12)
        fun show(page: Int) {
            val choices = buildList {
                if (page > 0) add(Triple("previous", "Previous page", ""))
                addAll(pages[page])
                if (page + 1 < pages.size) add(Triple("next", "Next page", ""))
            }
            val hint = if (pages.size > 1) "$description • Page ${page + 1} of ${pages.size}" else description
            showChoiceDialog(title, hint, choices) { key ->
                when (key) { "previous" -> show(page - 1); "next" -> show(page + 1); else -> selected(key) }
            }
        }
        show(0)
    }

    private fun showMediaMaintenance() {
        val origin = currentState.activeProfile
        val startingRoute = route
        activity.lifecycleScope.launch {
            val access = try { viewModel.openMediaMaintenance() }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) {
                    if (currentState.activeProfile == origin && !currentState.privacy.guestModeActive) {
                        android.widget.Toast.makeText(activity, "Unlock all cameras and sign in as an administrator", android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
            if (currentState.activeProfile != origin || currentState.privacy.guestModeActive || route != startingRoute) return@launch
            var poll: Job? = null
            val dialog = createDialog { poll?.cancel() }
            showMediaMaintenanceDialog(activity, dialog, access, track = { poll = it }) { summary, confirm ->
                runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "cleaning up media files") {
                    showChoiceDialog("Remove unlinked files?", summary, listOf(
                        Triple("keep", "Keep files", ""), Triple("clean", "Remove unlinked files", "Applies to the selected media types on this server"),
                    )) { if (it == "clean" && dialog.isShowing) confirm() }
                }
            }
        }
    }

    private fun offersDebugReplay(state: Phase0UiState): Boolean = !state.privacy.guestModeActive &&
        state.activeProfile?.withoutSignIn == false && state.snapshot?.capabilities?.supports(FrigateFeature.DEBUG_REPLAY) == true &&
        state.privacy.ownerRecognitionDisclosure == app.opah.tv.privacy.RecognitionDisclosure.SHOW_ALL

    private fun showDebugReplay(source: ReplaySource) {
        val origin = currentLocation()
        val profile = currentState.activeProfile
        runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "opening detector replay") {
            val epoch = currentState.privacy.epoch
            fun active() = currentLocation() == origin && currentState.activeProfile == profile &&
                currentState.privacy.epoch == epoch && offersDebugReplay(currentState)
            activity.lifecycleScope.launch {
                val session = try { viewModel.openDebugReplay(source) }
                    catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        if (currentLocation() == origin && currentState.activeProfile == profile && offersDebugReplay(currentState)) {
                            android.widget.Toast.makeText(activity, "Unlock camera, History and Clips access to view a shared replay", android.widget.Toast.LENGTH_LONG).show()
                        }
                        return@launch
                    }
                if (!active()) return@launch
                var poll: Job? = null
                val dialog = createDialog { poll?.cancel() }
                showDebugReplayDialog(activity, dialog, session, source, { cameraDisplayName(it, currentState) },
                    chooseOverlays = { selected, toggle ->
                        showChoiceDialog("Detector overlays", "Choose a layer to show or hide", ReplayOverlay.entries.map {
                            Triple(it.name, it.label, if (it in selected) "Shown" else "Hidden")
                        }) { if (active() && dialog.isShowing) toggle(ReplayOverlay.valueOf(it)) }
                    },
                    confirmStop = { range, confirmed ->
                        runProtectedAction(PinScope.DESTRUCTIVE_ACTIONS, "stopping the shared replay") {
                            showChoiceDialog("Stop the replay for everyone?", range, listOf(
                                Triple("keep", "Leave running", ""), Triple("stop", "Stop shared replay", "Ends the current replay on this server"),
                            )) { if (it == "stop" && dialog.isShowing) confirmed() }
                        }
                    }, track = { poll = it })
            }
        }
    }

    private fun showFrigateLiveRoute(state: Phase0UiState) {
        val profile = state.activeProfile ?: state.savedProfile
        val rows = if (profile == null) emptyList() else listOf(
            info("connection:rtsp", "Current route", "${profile.rtspHostOverride ?: "Server address"}:${profile.rtspPort}"),
            action("connection:rtsp:edit", "Change live video route", "Keep the current Frigate sign-in") {
                showRtspRouteDialog(profile.rtspHostOverride.orEmpty(), profile.rtspPort.toString())
            },
        )
        showSettingsList("connection:advanced", "Live video route", "Change where this TV gets live video", rows)
    }

    private fun showServer(state: Phase0UiState) {
        if (serverPage == NativeServerPage.CONNECTION) {
            openSettingsPage(SettingsPage.CONNECTION_FRIGATE)
            return
        }
        if (!state.information.loadedOnce && !state.information.loading) {
            viewModel.loadInformation()
        }
        val summary = state.information.summary
        val tabs = NativeServerPage.entries.filter { it != NativeServerPage.CONNECTION }.map { page ->
            val key = "server:tab:${page.name}"
            handlers[key] = {
                if (page == NativeServerPage.CONNECTION) openSettingsPage(SettingsPage.CONNECTION_FRIGATE)
                else {
                    serverPage = page
                    render(currentState)
                }
            }
            NativeBrowserTab(
                key = key,
                label = page.name.lowercase().replaceFirstChar(Char::uppercase),
                selected = serverPage == page,
            )
        }
        val rows = buildList {
            if (serverPage != NativeServerPage.CONNECTION) {
                state.information.errorMessage?.let { add(info("server:error", "Server information", it)) }
            }
            when (serverPage) {
                NativeServerPage.CONNECTION -> addAll(connectionRows(state))
                NativeServerPage.PERFORMANCE -> {
                    add(section("server:performance", "Performance", "Current server and camera workload"))
                    summary?.performance?.let { performance ->
                        val detectorSpeeds = performance.detectors.mapNotNull { it.inferenceSpeedMs }
                        val inferenceValue = when (detectorSpeeds.size) {
                            0 -> "—"
                            1 -> "${String.format(Locale.US, "%.1f", detectorSpeeds.single())} ms"
                            else -> "${String.format(Locale.US, "%.1f", detectorSpeeds.min())}–${String.format(Locale.US, "%.1f", detectorSpeeds.max())} ms"
                        }
                        add(
                            dashboard(
                                "server:performance:overview",
                                NativeDashboardMetric("Uptime", performance.uptimeSeconds?.let(::durationLabel) ?: "—", NativeTheme.palette.focus),
                                NativeDashboardMetric("System CPU", performance.systemCpuPercent.metric("%"), 0xFFFFB454.toInt()),
                                NativeDashboardMetric("Memory", performance.frigateMemoryPercent.metric("%"), 0xFFD29BFF.toInt()),
                                NativeDashboardMetric("Detection", performance.detectionFps.metric("fps"), 0xFF65D68A.toInt()),
                                NativeDashboardMetric("Inference", inferenceValue, NativeTheme.palette.activityBadge),
                            ),
                        )
                        add(
                            info(
                                "server:fps",
                                "Frame rates",
                                "Camera ${performance.cameraFps.metric("fps")} • Process ${performance.processFps.metric("fps")} • Detection ${performance.detectionFps.metric("fps")}",
                                "Skipped ${performance.skippedFps.metric("fps")}",
                            ),
                        )
                        add(
                            visual(
                                key = "server:cpu",
                                title = "CPU use",
                                description = "System ${performance.systemCpuPercent.metric("%")} • Frigate ${performance.frigateCpuPercent.metric("%")}",
                                value = "A full bar represents 100%",
                                segments = listOf(
                                    NativeMeterSegment(performance.frigateCpuPercent ?: 0.0, NativeTheme.palette.focus),
                                    NativeMeterSegment((100.0 - (performance.frigateCpuPercent ?: 0.0)).coerceAtLeast(0.0), NativeTheme.palette.panelSelected),
                                ),
                            ),
                        )
                        if (performance.detectors.isNotEmpty()) {
                            add(section("server:detectors", "Detectors", "Lower inference time is faster"))
                        }
                        performance.detectors.forEach { detector ->
                            add(
                                info(
                                    "server:detector:${detector.name}",
                                    "Detector ${detector.name}",
                                    detector.inferenceSpeedMs?.let { "${String.format(Locale.US, "%.1f", it)} ms inference" }
                                        ?: "Inference speed not reported",
                                ),
                            )
                        }
                        performance.accelerators.forEach { accelerator ->
                            add(
                                info(
                                    "server:accelerator:${accelerator.name}",
                                    accelerator.name,
                                    accelerator.kind,
                                    "Usage ${accelerator.usagePercent.metric("%")} • Memory ${accelerator.memoryPercent.metric("%")}",
                                ),
                            )
                        }
                        performance.temperatures.forEach { temperature ->
                            add(info("server:temperature:${temperature.name}", temperature.name, "${String.format(Locale.US, "%.1f", temperature.celsius)} °C"))
                        }
                        if (performance.cameras.isNotEmpty()) {
                            add(section("server:camera-performance", "Cameras", "Per-camera processing rates"))
                        }
                        performance.cameras.forEach { camera ->
                            add(
                                info(
                                    "server:camera:${camera.cameraName}",
                                    camera.displayName,
                                    "Camera ${camera.cameraFps.metric("fps")} • Process ${camera.processFps.metric("fps")} • Detection ${camera.detectionFps.metric("fps")}",
                                    "Skipped ${camera.skippedFps.metric("fps")}",
                                ),
                            )
                        }
                    } ?: add(info("server:performance:loading", "Performance data", if (state.information.loading) "Loading" else "Not reported by this server"))
                }
                NativeServerPage.STORAGE -> {
                    add(section("server:storage", "Storage", "Recording space reported by Frigate"))
                    summary?.storage?.let { storage ->
                        val visibleCameraUsage = storage.cameras.sumOf { it.usageMiB }
                        val otherUsed = (storage.volume.usedMiB - visibleCameraUsage).coerceAtLeast(0.0)
                        add(
                            dashboard(
                                "server:storage:overview",
                                NativeDashboardMetric("Used", storage.volume.usedMiB.storageAmount(), NativeTheme.palette.focus),
                                NativeDashboardMetric("Available", storage.volume.freeMiB.storageAmount(), 0xFF65D68A.toInt()),
                                NativeDashboardMetric("Total", storage.volume.totalMiB.storageAmount(), 0xFF53B7FF.toInt()),
                                NativeDashboardMetric("Cameras", visibleCameraUsage.storageAmount(), 0xFFFFB454.toInt()),
                            ),
                        )
                        add(
                            visual(
                                key = "server:storage:used",
                                title = "Recording storage",
                                description = "${storage.volume.usedMiB.storageAmount()} used • ${storage.volume.freeMiB.storageAmount()} available",
                                value = "Cameras ${visibleCameraUsage.storageAmount()}   Other ${otherUsed.storageAmount()}   Total ${storage.volume.totalMiB.storageAmount()}",
                                segments = storage.cameras.mapIndexed { index, camera ->
                                    NativeMeterSegment(camera.usageMiB, storageColor(index))
                                } + listOf(
                                    NativeMeterSegment(otherUsed, NativeTheme.palette.secondaryText),
                                    NativeMeterSegment(storage.unusedMiB, NativeTheme.palette.panelSelected),
                                ),
                            ),
                        )
                        add(section("server:storage:cameras", "Cameras", "Color matches each camera's share of the storage bar"))
                        storage.cameras.forEachIndexed { index, camera ->
                            add(
                                info(
                                    "server:storage:${camera.cameraName}",
                                    camera.displayName,
                                    "${camera.usageMiB.storageAmount()} • ${String.format(Locale.US, "%.1f", camera.percentageOfTotal)}% of camera storage",
                                    "Recording rate ${camera.bandwidthMiBPerHour.storageAmount()}/hour",
                                    indicatorColor = storageColor(index),
                                ),
                            )
                        }
                    } ?: add(info("server:storage:loading", "Storage data", if (state.information.loading) "Loading" else "Not reported by this server"))
                }
            }
            if (serverPage != NativeServerPage.CONNECTION) {
                add(action("server:refresh", "Refresh server data", value = "Refresh") { viewModel.loadInformation(force = true) })
            }
        }
        showSettingsList("server", "Server", "Connection, performance, and recording space", rows, tabs)
    }

    private fun showAboutProject(state: Phase0UiState) {
        val aboutText = aboutOpahText(displayedVersionName(), state.snapshot?.frigateVersion)
        val versionLabel = "Version ${displayedVersionName()}"
        val surface = activeAbout ?: NativeAboutSurface(
            activity, aboutText, versionLabel,
            onOpenProject = {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, OPAH_REPOSITORY_URL.toUri()))
                }.onFailure {
                    showReadingDialog("Project address", "Open this address in a browser", OPAH_REPOSITORY_URL)
                }
            },
            onNavigateOutLeft = { activeSettings?.focusSelectedCategory("settings:category:ABOUT") },
        )
        surface.update(aboutText, versionLabel)
        showSettingsPane("Project information", "", emptyList(), state, detailContent = surface)
        activeAbout = surface
    }

    private fun showLoading(state: Phase0UiState) {
        setNavigationVisible(false)
        showWelcome(
            "system:loading",
            "Opah",
            state.statusMessage,
            listOf(info("system:loading:status", "Getting things ready", state.errorMessage ?: state.statusMessage)),
            loading = true,
        )
    }

    private fun showRecovery(state: Phase0UiState) {
        route = NativeRoute(NativeDestination.SETTINGS, SettingsPage.CONNECTION_FRIGATE)
        configuredStartupApplied = true
        setNavigationVisible(true)
        updateNavigationSelection()
        updateNavigationAppearance(root.navigationOpen)
        showSettings(state)
    }

    private fun showConnectionSetup(state: Phase0UiState) {
        route = NativeRoute(NativeDestination.SETTINGS, when {
            homeAssistant.hasSession() -> SettingsPage.CONNECTION
            state.savedProfile != null -> SettingsPage.CONNECTION_FRIGATE
            else -> SettingsPage.CONNECTION_SETUP
        })
        configuredStartupApplied = true
        setNavigationVisible(true)
        updateNavigationSelection()
        updateNavigationAppearance(root.navigationOpen)
        showSettings(state)
    }

    private fun showWelcome(
        surfaceKey: String,
        title: String,
        subtitle: String,
        rows: List<NativeRowModel>,
        loading: Boolean = false,
    ) {
        if (activeSurfaceKey == surfaceKey && activeWelcome != null) {
            activeWelcome?.update(title, subtitle, rows, loading)
            return
        }
        clearActiveSurface()
        setContentInsets(fullScreen = true)
        activeSurfaceKey = surfaceKey
        val surface = NativeWelcomeSurface(
            activity, title, subtitle, rows,
            onActivate = { key -> handlers[key]?.invoke() },
            onFocused = { key, view ->
                focusMemory[route.focusMemoryKey] = key
                root.rememberContentFocus(view)
            },
            loading = loading,
        )
        activeWelcome = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        surface.post { if (!root.navigationOpen) surface.focusPrimaryAction() }
    }

    private fun showCameraGroup(state: Phase0UiState) {
        val group = requireNotNull(state.cameraGroupView)
        val surfaceKey = "surface:group:${group.title}:${group.alternate}:${group.streams.joinToString { it.camera.name }}"
        if (activeSurfaceKey == surfaceKey && activeCameraGroup?.state === group) return
        clearActiveSurface()
        setNavigationVisible(false)
        setContentInsets(fullScreen = true)
        activeSurfaceKey = surfaceKey
        val surface = NativeCameraGroupSurface(
            activity = activity,
            state = group,
            imageLoadedAtMillis = { cameraName -> viewModel.cachedCameraImage(cameraName)?.loadedAtMillis },
            preferRtpTcp = state.settings.preferRtpTcp,
            stretchedCameraNames = state.settings.stretchedCameraNames,
            cachedBitmap = { cameraName -> viewModel.cachedCameraImage(cameraName)?.bitmap },
            refreshBitmap = { cameraName, height ->
                viewModel.refreshCameraImage(cameraName, height).getOrNull()?.bitmap
            },
            pictureInPictureAvailable = actions.pictureInPictureAvailable,
            onEnterPictureInPicture = actions.onEnterPictureInPicture,
            onStartMonitor = viewModel::startMonitorMode,
            onBack = viewModel::closeCameraGroup,
            onChangeConnection = { viewModel.changeGroupConnection(group) },
            device = state.device,
            prepareGroupLive = { stream -> viewModel.prepareGroupHttpLive(group, stream) },
        )
        activeCameraGroup = surface
        contentHost.removeAllViews()
        contentHost.addView(
            surface,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    private fun showMonitor(state: Phase0UiState) {
        val monitor = requireNotNull(state.monitorMode)
        val surfaceKey = "surface:monitor:${monitor.title}"
        if (activeSurfaceKey == surfaceKey && activeMonitor != null) {
            activeMonitor?.update(monitor, state.settings.stretchedCameraNames)
            return
        }
        clearActiveSurface()
        setNavigationVisible(false)
        setContentInsets(fullScreen = true)
        activeSurfaceKey = surfaceKey
        val surface = NativeMonitorSurface(
            activity = activity,
            initialState = monitor,
            initialStretchedCameraNames = state.settings.stretchedCameraNames,
            imageLoadedAtMillis = { cameraName -> viewModel.cachedCameraImage(cameraName)?.loadedAtMillis },
            cachedBitmap = { cameraName -> viewModel.cachedCameraImage(cameraName)?.bitmap },
            refreshBitmap = { cameraName, height ->
                viewModel.refreshCameraImage(cameraName, height).getOrNull()?.bitmap
            },
            onPreset = viewModel::setMonitorPreset,
            onManualCamera = viewModel::selectMonitorCamera,
            onPlaybackReady = viewModel::monitorPlaybackReady,
            onPlaybackFailed = viewModel::monitorPlaybackFailed,
            onKeepScreenAwake = viewModel::setMonitorKeepScreenAwake,
            onAudioEnabled = viewModel::setMonitorAudioEnabled,
            onExitMinutes = viewModel::setMonitorExitMinutes,
            onBack = viewModel::closeMonitorMode,
        )
        activeMonitor = surface
        contentHost.removeAllViews()
        contentHost.addView(
            surface,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
    }

    private fun showPlayback(state: Phase0UiState) {
        val request = requireNotNull(state.playback)
        val surfaceKey = app.opah.tv.playback.playbackSurfaceKey(request)
        val controls = playbackControls(state, request)
        // Birdseye does not own camera actions or review queues. Their background
        // feedback must not wake the controls while the composite is playing.
        val showActionFeedback = request.stretchPreferenceKey != BIRDSEYE_STRETCH_PREFERENCE_KEY
        val actionMessage = if (showActionFeedback) {
            state.review.actionErrorFor(request.activityItemId)?.message
                ?: state.review.playbackNavigationMessage
                ?: state.liveActions.errorMessage
                ?: state.liveActions.message
                ?: state.review.savedClipMessage.takeIf { state.review.savedClipItemId == request.activityItemId }
                ?: state.history.savedMessage.takeIf { request.recordingSaveKey != null }
        } else null
        // Keep an unresolved write error readable instead of auto-hiding its recovery action.
        val feedbackPending = showActionFeedback && (state.review.actionErrorFor(request.activityItemId) != null ||
            state.liveActions.recordingBusy || state.review.advancingPlayback ||
            (request.activityItemId != null && state.review.savingClipItemId == request.activityItemId) ||
            (request.recordingStartTime != null && state.history.savingSlotStartTime == request.recordingStartTime))
        if (activeSurfaceKey == surfaceKey && activePlayback != null) {
            activePlayback?.updateLiveRecoveryActions(liveRecoveryActions(state, request))
            activePlayback?.updateControls(controls, actionMessage, feedbackPending)
            return
        }
        clearActiveSurface()
        setNavigationVisible(false)
        setContentInsets(fullScreen = true)
        activeSurfaceKey = surfaceKey
        val queueIndex = request.activityItemId?.let { request.activityContextItemIds.indexOf(it) }
            ?.takeIf { it >= 0 }
        val displayRequest = if (queueIndex != null) {
            val total = request.activityContextItemIds.size
            val sequence = if (request.briefingHighlight) {
                "Highlight ${queueIndex + 1} of $total"
            } else {
                "Activity ${queueIndex + 1} of $total"
            }
            val whenRecorded = request.recordingStartTime?.let(::formatCompactDateTime)
            request.copy(
                title = listOfNotNull(sequence, whenRecorded).joinToString(" • "),
                detail = buildList {
                    add(request.title)
                    if (request.briefingHighlight) add("${total - queueIndex - 1} remaining")
                }.joinToString(" • "),
            )
        } else if (
            request.historyClock == null &&
            request.kind == app.opah.tv.playback.PlaybackKind.RECORDED &&
            request.recordingStartTime != null
        ) {
            request.copy(
                title = "${formatCompactDateTime(request.recordingStartTime)} • ${request.title}",
            )
        } else {
            request
        }
        val surface = NativePlaybackSurface(
            activity = activity,
            request = displayRequest,
            preferRtpTcp = state.settings.preferRtpTcp,
            startMuted = state.settings.startLiveMuted,
            initialControls = controls,
            initialActionMessage = actionMessage,
            initialFeedbackPending = feedbackPending,
            initialLiveRecoveryActions = liveRecoveryActions(state, request),
            prepareHttpLive = viewModel::prepareAuthenticatedHttpLive,
            onWebRtcFallback = { id -> viewModel.recoverHttpsPlayback(id, webRtcFailed = true) },
            recordedClient = {
                val container = (activity.application as app.opah.tv.OpahApplication).container
                state.activeProfile?.let(container.proxyConnections::client) ?: container.httpClient
            },
            pictureInPictureAvailable = actions.pictureInPictureAvailable && !request.compatibilityTest,
            onEnterPictureInPicture = actions.onEnterPictureInPicture,
            onCompatibilityTestStatus = viewModel::reportPlaybackCompatibilityStatus,
            onPlaybackDiagnostics = { failures ->
                val cameraName = request.cameraName
                val latest = viewModel.state.value
                if (cameraName != null && latest.playback === request &&
                    latest.activeProfile == state.activeProfile && latest.privacy.epoch == state.privacy.epoch &&
                    !latest.privacy.guestModeActive && latest.privacy.available &&
                    currentState.snapshot?.cameras?.any { it.name == cameraName } == true
                ) {
                    playbackDiagnostics.remove(cameraName)
                    if (failures.isNotEmpty()) {
                        playbackDiagnostics[cameraName] = failures
                        if (playbackDiagnostics.size > 12) {
                            playbackDiagnostics.remove(playbackDiagnostics.keys.first())
                        }
                    }
                }
            },
            onClose = {
                viewModel.closePlayback()
                if (request.compatibilityTest) viewModel.loadCameraPlaybackCompatibilityChoices()
            },
            onAutomaticReviewWatchThresholdReached = {
                val item = request.activityItemId?.let { id ->
                    playbackItems(viewModel.state.value).firstOrNull { it.id == id }
                }
                if (item != null) viewModel.onReviewPlaybackWatchThresholdReached(item)
            },
            onPlaybackEnded = {
                val latestState = viewModel.state.value
                val item = request.activityItemId?.let { id -> playbackItems(latestState).firstOrNull { it.id == id } }
                if (item != null) viewModel.onReviewPlaybackCompleted(item)
                request.returnToLiveCameraName?.let { cameraName ->
                    latestState.snapshot?.cameras?.firstOrNull { it.name == cameraName }?.let(viewModel::playAutomatic)
                }
            },
        )
        activePlayback = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun showPtz(state: Phase0UiState) {
        val cameraName = state.ptz.cameraName ?: return
        val camera = state.snapshot?.cameras?.firstOrNull { it.name == cameraName } ?: run {
            viewModel.closePtzControls()
            return
        }
        val info = state.snapshot.ptzCameras[cameraName] ?: run {
            viewModel.closePtzControls()
            return
        }
        val key = "ptz:$cameraName"
        if (activeSurfaceKey == key && activePtz != null) {
            activePtz?.update(state.ptz.connection, state.ptz.errorMessage)
            return
        }
        clearActiveSurface()
        setNavigationVisible(false)
        setContentInsets(fullScreen = true)
        activeSurfaceKey = key
        val surface = NativePtzSurface(
            activity = activity,
            cameraTitle = camera.displayName,
            cameraName = cameraName,
            info = info,
            initialConnection = state.ptz.connection,
            initialError = state.ptz.errorMessage,
            cachedBitmap = viewModel.cachedCameraImage(cameraName)?.bitmap,
            refreshBitmap = { viewModel.refreshCameraImage(cameraName, 500).getOrNull()?.bitmap },
            onCommand = { command ->
                runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "camera controls") {
                    viewModel.sendPtzCommand(command)
                }
            },
            onRetry = {
                runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "camera controls") {
                    viewModel.retryPtzControls()
                }
            },
            onClose = viewModel::closePtzControls,
        )
        activePtz = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun liveRecoveryActions(
        state: Phase0UiState,
        request: app.opah.tv.playback.PlaybackRequest,
    ): NativeLiveRecoveryActions {
        val requestId = request.httpsLiveRequestId ?: request.liveCompatibilityRequestId ?: return NativeLiveRecoveryActions()
        if (request.compatibilityTest) return NativeLiveRecoveryActions()
        val options = liveRecoveryOptions(state, request)
        val camera = state.snapshot?.cameras?.firstOrNull { it.name == request.cameraName }
        val https = request.httpsLiveRequestId != null
        return NativeLiveRecoveryActions(
            retry = if (options.any { it.streamName == request.liveStreamName }) {
                { if (https) viewModel.recoverHttpsPlayback(requestId) else viewModel.recoverLivePlayback(requestId) }
            } else null,
            tryHttps = if (!https && camera != null && request.liveStreamName != null &&
                viewModel.canPlayUsingHttps(camera, request.liveStreamName)) {
                { viewModel.recoverLiveUsingHttps(requestId) }
            } else null,
            chooseConnection = if (https && camera != null && state.activeProfile?.proxyId == null) {
                { showChoiceDialog("Choose a connection", "Use the standard connection for this camera",
                    listOf(Triple("standard", "Standard connection", ""))) { viewModel.recoverHttpsPlayback(requestId, standardConnection = true) } }
            } else null,
            chooseStream = if (options.any { it.streamName != request.liveStreamName }) {
                { showVideoStreams(request, recovering = true) }
            } else null,
        )
    }

    private fun liveRecoveryOptions(state: Phase0UiState, request: PlaybackRequest): List<LiveStreamOption> {
        val snapshot = state.snapshot ?: return emptyList()
        val camera = snapshot.cameras.firstOrNull {
            it.name == request.cameraName && it.name in snapshot.user.allowedCameras
        } ?: return emptyList()
        val streams = camera.streams.filter { it.metadata?.available != false }.distinctBy { it.streamName }
        if (request.httpsLiveRequestId == null) return streams
        val supportedMimes = state.device?.codecs.orEmpty().filter { it.supported }.map { it.mimeType }.toSet()
        return streams.filter { stream ->
            val mime = stream.metadata?.videoCodec?.mimeType
            (mime == null || mime in supportedMimes) &&
                app.opah.tv.playback.httpLiveUri(state.activeProfile?.apiBaseUrl.orEmpty(), stream.streamName) != null
        }
    }

    private fun showVideoStreams(request: PlaybackRequest, recovering: Boolean = false) {
        val state = viewModel.state.value.projectForPrivacy()
        if (state.playback !== request) return
        val streams = liveRecoveryOptions(state, request)
        if (streams.isEmpty() || !recovering && streams.size < 2) return
        val playing = if (BuildConfig.DOCUMENTATION_MODE) request.liveStreamName else activePlayback?.playingLiveStreamName
        val compatible = if (recovering && state.snapshot?.capabilities?.supports(FrigateFeature.COMPATIBLE_STREAM_SELECTION) == true) {
            app.opah.tv.playback.compatibleTvStreams(request.cameraName.orEmpty(), request.liveStreamName, streams)
        } else emptyList()
        val options = (compatible + streams).distinctBy { it.streamName }
        val menu = options.mapIndexed { index, stream ->
            val resolution = stream.metadata?.let { media ->
                val width = media.width ?: return@let null
                val height = media.height ?: return@let null
                "$width × $height"
            }
            val details = listOfNotNull(
                activity.getString(R.string.native_live_stream_playing).takeIf { stream.streamName == playing },
                resolution,
            ).joinToString(" • ")
            Triple(index.toString(), stream.label, details)
        }
        showPagedChoices(activity.getString(R.string.native_live_stream), activity.getString(R.string.native_live_stream_session), menu) { key ->
            val name = options[key.toInt()].streamName
            val latest = viewModel.state.value.projectForPrivacy()
            if (latest.playback !== request || name == activePlayback?.playingLiveStreamName) return@showPagedChoices
            val option = liveRecoveryOptions(latest, request).firstOrNull { it.streamName == name } ?: return@showPagedChoices
            when {
                request.httpsLiveRequestId != null -> viewModel.recoverHttpsPlayback(request.httpsLiveRequestId, name)
                request.liveCompatibilityRequestId != null -> viewModel.recoverLivePlayback(request.liveCompatibilityRequestId, name)
                BuildConfig.DOCUMENTATION_MODE -> latest.snapshot?.cameras?.firstOrNull { it.name == request.cameraName }
                    ?.let { viewModel.playStream(it, option) }
                else -> Unit
            }
        }
    }

    private fun playbackControls(state: Phase0UiState, request: app.opah.tv.playback.PlaybackRequest): List<NativePlaybackControl> {
        if (request.compatibilityTest) return emptyList()
        val snapshot = state.snapshot
        val cameras = snapshot?.cameras.orEmpty()
        val controls = mutableListOf<NativePlaybackControl>()
        if (request.kind == app.opah.tv.playback.PlaybackKind.LIVE) {
            val id = request.httpsLiveRequestId ?: request.liveCompatibilityRequestId
            if ((id != null || BuildConfig.DOCUMENTATION_MODE) &&
                snapshot?.capabilities?.supports(FrigateFeature.COMPATIBLE_STREAM_SELECTION) == true &&
                liveRecoveryOptions(state, request).size > 1
            ) {
                controls += NativePlaybackControl("video-stream", activity.getString(R.string.native_live_stream)) {
                    showVideoStreams(request)
                }
            }
            val (previous, next) = cameraNeighbors(cameras, request.cameraName ?: state.activeCameraName)
            val selectedCamera = cameras.firstOrNull { it.name == request.cameraName }
            if (!request.receiveOnlyWebRtc && selectedCamera != null && request.liveStreamName != null &&
                viewModel.canPlayUsingWebRtc(selectedCamera, request.liveStreamName)) {
                controls += NativePlaybackControl("low-delay", "Low-delay video") {
                    if (viewModel.state.value.playback === request) viewModel.playUsingHttps(selectedCamera, request.liveStreamName, webRtc = true)
                }
            }
            previous?.let { camera ->
                controls += NativePlaybackControl("previous", "Previous: ${camera.displayName}") {
                    viewModel.playAutomatic(camera)
                }
            }
            request.cameraName?.takeIf { cameraName -> cameras.any { it.name == cameraName } }?.let { cameraName ->
                controls += NativePlaybackControl("rewind", "30 seconds earlier") {
                    viewModel.playInstantRewind(cameraName)
                }
            }
            next?.let { camera ->
                controls += NativePlaybackControl("next", "Next: ${camera.displayName}") {
                    viewModel.playAutomatic(camera)
                }
            }
            request.cameraName
                ?.takeIf { snapshot?.capabilities?.supports(FrigateFeature.INSTANT_SNAPSHOT) == true }
                ?.let { cameraName ->
                    controls += NativePlaybackControl(
                        key = "snapshot",
                        label = if (state.liveActions.snapshotCapturing) "Taking snapshot" else "Share snapshot",
                        enabled = !state.liveActions.snapshotCapturing,
                    ) { viewModel.captureInstantSnapshot(cameraName, actions.onShareSnapshot) }
                }
            request.cameraName
                ?.takeIf { snapshot?.capabilities?.supports(FrigateFeature.ON_DEMAND_RECORDING) == true }
                ?.let { cameraName ->
                    val recording = state.liveActions.recordingEventId != null
                    controls += NativePlaybackControl(
                        key = "recording",
                        label = when {
                            state.liveActions.recordingBusy -> "Updating recording"
                            recording -> "Stop recording"
                            else -> "Start recording"
                        },
                        enabled = !state.liveActions.recordingBusy,
                        selected = recording,
                    ) {
                        runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "recording controls") {
                            if (viewModel.state.value.liveActions.recordingEventId == null) {
                                viewModel.startOnDemandRecording(cameraName)
                            } else {
                                viewModel.stopOnDemandRecording()
                            }
                        }
                    }
                }
        } else {
            request.returnToLiveCameraName?.let { cameraName ->
                cameras.firstOrNull { it.name == cameraName }?.let { camera ->
                    controls += NativePlaybackControl("return-live", "Return to live") {
                        viewModel.playAutomatic(camera)
                    }
                }
            }
            val activityItems = playbackItems(state)
            val activityItem = request.activityItemId?.let { id -> activityItems.firstOrNull { it.id == id } }
            activityItem?.let { item ->
                state.review.actionErrorFor(item.id)?.takeIf { it.canRetry }?.let { failure ->
                    controls += NativePlaybackControl("retry-activity", "Retry",
                        enabled = !state.review.hasPendingWrite()) {
                        retryReviewAction(item, failure)
                    }
                }
                controls += NativePlaybackControl(
                    key = "reviewed",
                    label = when {
                        state.review.markingReviewedItemId == item.id -> "Updating activity"
                        item.hasBeenReviewed -> "Mark unreviewed"
                        else -> "Mark reviewed"
                    },
                    enabled = !state.review.hasPendingWrite(),
                    selected = item.hasBeenReviewed,
                ) { viewModel.setReviewReviewed(item, !item.hasBeenReviewed) }
            }
            val historySaveKey = request.recordingSaveKey
            val canExportHistory = historySaveKey != null && !state.privacy.guestModeActive &&
                (BuildConfig.DOCUMENTATION_MODE || snapshot?.capabilities?.supports(FrigateFeature.RECORDING_EXPORT) == true)
            if (request.historyClock != null && !BuildConfig.DOCUMENTATION_MODE) {
                if (cameras.size > 1) {
                    controls += NativePlaybackControl("history-camera", "Switch camera at this time") {
                        activePlayback?.pauseHistory()?.let { showMomentCameras(request, it) }
                    }
                }
                if (viewModel.historyLink(request, request.historyClock.mediaStart) != null) {
                    controls += NativePlaybackControl("history-share", "Share time") {
                        activePlayback?.pauseHistory()?.let { showMomentShare(request, it) }
                    }
                }
                if (canExportHistory) {
                    controls += NativePlaybackControl("history-range", "Export range",
                        enabled = state.history.savingSlotStartTime == null) {
                        activePlayback?.pauseHistory()?.let { showMomentRange(request, it) }
                    }
                }
                if (offersDebugReplay(state)) {
                    controls += NativePlaybackControl("history-replay", "Debug this range") {
                        activePlayback?.pauseHistory()?.let { showMomentRange(request, it, forReplay = true) }
                    }
                }
                if (snapshot?.capabilities?.supports(FrigateFeature.HISTORY_TRACKING) == true) {
                    controls += NativePlaybackControl("history-tracking", "Show tracking") {
                        activePlayback?.pauseHistory()?.let { openHistoryTracking(request) }
                    }
                }
                if (!state.privacy.guestModeActive && state.activeProfile?.withoutSignIn == false &&
                    snapshot?.capabilities?.supports(FrigateFeature.PLUS_FRAME_SUBMISSION) == true &&
                    state.privacy.ownerRecognitionDisclosure == app.opah.tv.privacy.RecognitionDisclosure.SHOW_ALL) {
                    controls += NativePlaybackControl("history-plus", "Submit frame") {
                        val surface = activePlayback
                        surface?.pauseHistory()?.let {
                            runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "submitting a frame") {
                                activity.lifecycleScope.launch {
                                    val selected = surface.settledHistoryFrame()
                                    if (activePlayback !== surface || currentState.playback !== request || openDialogCount > 0) return@launch
                                    if (selected != null) openPlusFrame(surface, request, selected)
                                    else android.widget.Toast.makeText(activity, "Pause on a recorded frame first", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }
            }
            if (activityItem != null || canExportHistory) {
                val saving = if (activityItem != null) {
                    state.review.savingClipItemId == activityItem.id
                } else {
                    state.history.savingSlotStartTime != null
                }
                val saved = if (activityItem != null) {
                    activityItem.id in state.review.savedClipItemIds
                } else {
                    historySaveKey in state.history.savedSlotKeys
                }
                controls += NativePlaybackControl(
                    key = "save",
                    label = when {
                        saving -> "Saving recording"
                        saved -> "Recording saved"
                        else -> "Save recording"
                    },
                    enabled = !saving && !saved && (activityItem == null || !state.review.hasPendingWrite()),
                    selected = saved,
                ) {
                    runProtectedAction(PinScope.ADMINISTRATIVE_ACTIONS, "saving recordings") {
                        if (activityItem != null) {
                            viewModel.saveReviewClip(activityItem)
                        } else {
                            viewModel.saveHistoryClip(request)
                        }
                    }
                }
            }
            val nextItem = nextReviewPlaybackItem(
                currentItemId = request.activityItemId,
                contextItemIds = request.activityContextItemIds,
                availableItems = activityItems,
            )
            val nextState = nextActivityControlState(
                hasContext = request.activityContextItemIds.isNotEmpty(),
                hasNextActivity = nextItem != null,
                queueContext = request.activityQueueContext,
                loading = state.review.advancingPlayback,
            )
            nextState?.let { nextControl ->
                val index = request.activityContextItemIds.indexOf(request.activityItemId).coerceAtLeast(0)
                val remaining = (request.activityContextItemIds.size - index - 1).coerceAtLeast(0)
                val label = if (request.briefingHighlight && nextControl.label == "Next activity") {
                    "Next highlight ($remaining remaining)"
                } else {
                    nextControl.label
                }
                controls += NativePlaybackControl(
                    key = "next-activity",
                    label = label,
                    enabled = nextControl.enabled,
                ) { viewModel.playNextReviewActivity() }
            }
        }
        request.stretchPreferenceKey?.let { preferenceKey ->
            val stretched = preferenceKey in state.settings.stretchedCameraNames
            controls += NativePlaybackControl(
                key = "stretch",
                label = if (stretched) "Fit video to screen" else "Stretch video to screen",
                selected = stretched,
            ) { viewModel.updateCameraStretch(preferenceKey, !stretched) }
        }
        return if (state.privacy.guestModeActive) controls.filter {
            it.key in setOf("previous", "rewind", "next", "history-camera", "return-live", "next-activity")
        } else controls
    }

    private fun showList(
        surfaceKey: String,
        title: String,
        subtitle: String,
        rows: List<NativeRowModel>,
    ) {
        val recreate = activeSurfaceKey != surfaceKey || currentListAdapter == null
        if (recreate) {
            clearActiveSurface()
            setContentInsets(fullScreen = false)
            activeSurfaceKey = surfaceKey
            val page = LayoutInflater.from(activity).inflate(R.layout.native_content_list, contentHost, false)
            page.findViewById<TextView>(R.id.native_page_title).apply {
                text = title
                setTextColor(NativeTheme.palette.text)
            }
            page.findViewById<TextView>(R.id.native_page_subtitle).apply {
                text = subtitle
                setTextColor(NativeTheme.palette.secondaryText)
            }
            val recycler = page.findViewById<RecyclerView>(R.id.native_page_list)
            recycler.layoutManager = NativeLinearLayoutManager(activity)
            recycler.itemAnimator = null
            val adapter = NativeListAdapter(
                onActivate = { key -> handlers[key]?.invoke() },
                onFocused = { key, view ->
                    focusMemory[route.focusMemoryKey] = key
                    root.rememberContentFocus(view)
                },
                onThumbnailRequested = ::loadThumbnail,
            )
            recycler.addNativeFlatDividers()
            recycler.adapter = adapter
            currentRecyclerView = recycler
            currentListAdapter = adapter
            contentHost.removeAllViews()
            contentHost.addView(page)
        } else {
            val page = contentHost.getChildAt(0)
            page.findViewById<TextView>(R.id.native_page_title).text = title
            page.findViewById<TextView>(R.id.native_page_subtitle).text = subtitle
        }
        currentListAdapter?.submitList(rows) {
            if (recreate) {
                listScrollMemory[surfaceKey]?.let { currentRecyclerView?.layoutManager?.onRestoreInstanceState(it) }
                currentRecyclerView?.doOnPreDraw { requestRememberedOrFirstFocus(rows) }
            }
        }
    }

    private fun showSettingsList(
        key: String,
        title: String,
        subtitle: String,
        rows: List<NativeRowModel>,
        detailTabs: List<NativeBrowserTab> = emptyList(),
    ) {
        showSettingsPane(title, subtitle, rows, currentState, detailTabs)
    }

    private fun showSettingsPane(
        title: String,
        subtitle: String,
        rows: List<NativeRowModel>,
        state: Phase0UiState,
        detailTabs: List<NativeBrowserTab> = emptyList(),
        detailContent: View? = null,
    ) {
        activeAppearance?.takeIf { it !== detailContent }?.let {
            appearancePosition = it.capturePosition()
            activeAppearance = null
        }
        if (activeAbout !== detailContent) activeAbout = null
        val selectedPage = route.settingsPage.takeUnless { it == SettingsPage.MAIN }?.nativeCategory
        val categories = NATIVE_SETTINGS_PAGE_ORDER.map { page ->
            action(
                key = "settings:category:${page.name}",
                title = when (page) {
                    SettingsPage.CONNECTION -> "Connections"
                    SettingsPage.TV_ALERTS -> "Notifications"
                    SettingsPage.PLAYBACK -> "Cameras & playback"
                    SettingsPage.ABOUT -> "About & updates"
                    else -> page.label
                },
                description = settingsPageValue(page, state),
                value = "",
                selected = page == selectedPage,
            ) { openSettingsPage(page) }
        }
        val paneState = NativeSettingsUiState(
            title = title,
            subtitle = subtitle,
            categories = categories,
            detailRows = rows,
            selectedCategoryKey = selectedPage?.let { "settings:category:${it.name}" },
            detailTabs = detailTabs,
            preferredDetailFocusKey = focusMemory[route.focusMemoryKey],
            detailContent = detailContent,
            detailLocationKey = route.settingsPage.name,
        )
        if (activeSurfaceKey == "settings:pane" && activeSettings != null) {
            activeSettings?.update(paneState)
            return
        }
        clearActiveSurface()
        setContentInsets(fullScreen = false)
        activeSurfaceKey = "settings:pane"
        val surface = NativeSettingsSurface(
            activity = activity,
            initialState = paneState,
            onActivate = { key -> handlers[key]?.invoke() },
            onAdjust = { key, direction -> adjustmentHandlers[key]?.invoke(direction) },
            onFocused = { key, view ->
                focusMemory[route.focusMemoryKey] = key
                root.rememberContentFocus(view)
            },
            initialPosition = settingsPosition,
        )
        activeSettings = surface
        contentHost.removeAllViews()
        contentHost.addView(surface, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun requestRememberedOrFirstFocus(rows: List<NativeRowModel>) {
        val targetKey = focusMemory[route.focusMemoryKey]
            ?.takeIf { remembered -> rows.any { it.key == remembered && it.focusable } }
            ?: rows.firstOrNull { it.focusable }?.key
            ?: return
        currentRecyclerView?.post {
            if (root.navigationOpen) return@post
            val adapter = currentListAdapter ?: return@post
            val position = rows.indexOfFirst { it.key == targetKey }
            if (position >= 0) {
                val visible = currentRecyclerView?.findViewHolderForAdapterPosition(position)?.itemView
                if (visible?.requestFocus() == true) return@post
                currentRecyclerView?.scrollToPosition(position)
                currentRecyclerView?.doOnPreDraw {
                    if (root.navigationOpen) return@doOnPreDraw
                    currentRecyclerView?.findViewHolderForAdapterPosition(position)?.itemView?.requestFocus()
                        ?: adapter.viewIdForKey(targetKey)?.let { id -> contentHost.findViewById<View>(id)?.requestFocus() }
                }
            }
        }
    }

    private fun clearActiveSurface() {
        trackingLoad?.cancel()
        trackingLoad = null
        historySwitch?.cancel()
        historySwitch = null
        historyRange = null
        dismissNotificationPreview()
        activeGuidedSetup?.close()
        activeGuidedSetup = null
        captureSurfacePosition()
        activeHomeAssistantSetup?.close()
        activeHomeAssistantSetup = null
        activeHomeAssistantPage = null
        activeGuidedSetupPage = null
        activeHome?.close()
        activeHome = null
        activeSettings = null
        activeAppearance = null
        activeAbout = null
        activeWelcome = null
        activeBrowser = null
        activeMotionSearch?.close()
        activeMotionSearch = null
        activePtz?.close()
        activePtz = null
        activePlayback?.close()
        activePlayback = null
        activeCameraGroup?.close()
        activeCameraGroup = null
        activeMonitor?.close()
        activeMonitor = null
        currentListAdapter = null
        currentRecyclerView = null
        activeSurfaceKey = null
    }

    private fun captureSurfacePosition() {
        activeHome?.let { homeBookmark = it.captureBookmark() }
        activeSettings?.let { settingsPosition = it.capturePosition() }
        activeAppearance?.let { appearancePosition = it.capturePosition() }
        activeMotionSearch?.let { motionBookmark = it.captureBookmark() }
        activeSurfaceKey?.let { key ->
            activeBrowser?.let { browserBookmarks[key] = it.captureBookmark() }
            currentRecyclerView?.layoutManager?.onSaveInstanceState()?.let { listScrollMemory[key] = it }
        }
    }

    private fun setContentInsets(fullScreen: Boolean) {
        val params = contentHost.layoutParams as FrameLayout.LayoutParams
        params.marginStart = if (fullScreen) 0 else activity.dp(88)
        contentHost.layoutParams = params
        contentHost.setPadding(
            if (fullScreen) 0 else activity.dp(16),
            if (fullScreen) 0 else activity.dp(28),
            if (fullScreen) 0 else activity.dp(36),
            if (fullScreen) 0 else activity.dp(28),
        )
    }

    private fun buildNavigation() {
        NativeDestination.entries.forEach { destination ->
            val item = TextView(activity).apply {
                id = View.generateViewId()
                gravity = Gravity.CENTER
                textSize = 16f
                setTextColor(NativeTheme.palette.text)
                background = activity.nativeFlatFocusableBackground()
                isFocusable = true
                isClickable = true
                contentDescription = destination.label
                setCompoundDrawablesRelativeWithIntrinsicBounds(destination.iconRes, 0, 0, 0)
                compoundDrawablePadding = activity.dp(14)
                setPadding(activity.dp(11), activity.dp(8), activity.dp(11), activity.dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(50)).apply {
                    bottomMargin = activity.dp(6)
                }
                setOnClickListener {
                    root.closeNavigation(restoreContentFocus = true)
                    navigate(destination)
                }
            }
            navViews[destination] = item
            navigationItems.addView(item)
        }
        navViews.values.toList().forEachIndexed { index, view ->
            view.nextFocusUpId = navViews.values.elementAtOrNull(index - 1)?.id ?: view.id
            view.nextFocusDownId = navViews.values.elementAtOrNull(index + 1)?.id ?: view.id
            view.nextFocusRightId = view.id
        }
        val exit = TextView(activity).apply {
            id = View.generateViewId()
            gravity = Gravity.CENTER
            textSize = 16f
            setTextColor(NativeTheme.palette.text)
            background = activity.nativeFlatFocusableBackground()
            isFocusable = true
            isClickable = true
            contentDescription = "Exit Opah"
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_chevron_left, 0, 0, 0)
            compoundDrawablePadding = activity.dp(14)
            setPadding(activity.dp(11), activity.dp(8), activity.dp(11), activity.dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(50)).apply {
                bottomMargin = activity.dp(6)
            }
            setOnClickListener { actions.onExitRequested() }
        }
        val lastNavigation = navViews.values.last()
        lastNavigation.nextFocusDownId = exit.id
        exit.nextFocusUpId = lastNavigation.id
        exit.nextFocusDownId = exit.id
        exit.nextFocusRightId = exit.id
        exit.tag = "native:exit"
        navigationItems.addView(exit)
        navigationRail.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        updateNavigationSelection()
        updateNavigationAppearance(false)
    }

    private fun styleRoot() {
        root.background = activity.nativeCanvasBackground()
        navigationRail.background = activity.nativeGlassPanelBackground()
        navigationAppearanceKey = null
        navViews.values.forEach { view ->
            view.setTextColor(NativeTheme.palette.text)
            view.background = activity.nativeFlatFocusableBackground()
        }
        navigationItems.findViewWithTag<TextView>("native:exit")?.let { exit ->
            exit.setTextColor(NativeTheme.palette.text)
            exit.background = activity.nativeFlatFocusableBackground()
        }
    }

    private fun navigate(destination: NativeDestination) {
        destinationLocations[route.destination] = currentLocation()
        applyLocation(destinationLocations[destination] ?: NativeLocation(NativeRoute(destination)))
        if (destination == NativeDestination.ACTIVITY) viewModel.loadReview()
        if (destination == NativeDestination.CLIPS) viewModel.loadExports()
        if (currentState.tvAlertPrivacyGateOpen) {
            viewModel.cancelTvAlertPrivacyGate()
            return
        }
        render(currentState)
    }

    private fun openSettingsPage(page: SettingsPage) {
        if (page == SettingsPage.SYSTEM && serverPage == NativeServerPage.CONNECTION) serverPage = NativeServerPage.PERFORMANCE
        route = NativeRoute(NativeDestination.SETTINGS, page)
        render(currentState)
    }

    private fun handleBack() {
        when {
            root.navigationOpen -> root.closeNavigation()
            currentState.tvAlertPrivacyGateOpen -> viewModel.cancelTvAlertPrivacyGate()
            currentState.playback != null -> if (activePlayback?.dismissPlaybackOsd() != true) viewModel.closePlayback()
            currentState.monitorMode != null -> if (activeMonitor?.dismissPlaybackOsd() != true) viewModel.closeMonitorMode()
            currentState.cameraGroupView != null -> if (activeCameraGroup?.dismissPlaybackOsd() != true) viewModel.closeCameraGroup()
            currentState.ptz.cameraName != null -> viewModel.closePtzControls()
            activeHomeAssistantSetup?.handleBack() == true -> Unit
            activeGuidedSetup?.handleBack() == true -> Unit
            else -> {
                val previous = navigationHistory.back()
                if (previous != null) {
                    applyLocation(previous)
                    render(currentState)
                } else if (route != NativeRoute()) {
                    route = NativeRoute()
                    navigationHistory.reset(currentLocation())
                    render(currentState)
                } else {
                    actions.onExitRequested()
                }
            }
        }
    }

    private fun updateNavigationSelection() {
        navViews.forEach { (destination, view) -> view.isSelected = destination == route.destination }
        root.setSelectedNavigationView(navViews[route.destination])
    }

    private fun updateNavigationAppearance(open: Boolean) {
        val activityCount = currentState.review.counts.unreviewedAlerts
        val activityChecking = currentState.review.countsLoading && !currentState.review.loadedOnce
        val camerasReady = currentState.activeProfile != null && currentState.snapshot != null
        val appearanceKey = "$open:$camerasReady:$activityCount:$activityChecking:${currentState.appUpdate.updateAvailable}:${NativeTheme.palette.hashCode()}"
        if (navigationAppearanceKey == appearanceKey) return
        navigationAppearanceKey = appearanceKey
        val countLabel = when {
            activityChecking -> "…"
            activityCount > 99 -> "99+"
            activityCount > 0 -> activityCount.toString()
            else -> ""
        }
        navViews.forEach { (destination, view) ->
            view.isEnabled = camerasReady || destination == NativeDestination.SETTINGS
            view.alpha = if (view.isEnabled) 1f else 0.45f
            view.text = if (open) destination.label else ""
            view.gravity = if (open) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
            val icon = activity.nativeNavigationIcon(
                iconRes = destination.iconRes,
                badgeText = countLabel.takeIf { destination == NativeDestination.ACTIVITY }.orEmpty(),
                centerDot = destination == NativeDestination.SETTINGS && currentState.appUpdate.updateAvailable,
            )
            if (open) {
                view.foreground = null
                view.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null)
            } else {
                // Foreground positioning is independent of TextView font metrics, so
                // the icon sits in the exact center of its selection outline.
                view.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
                view.foregroundGravity = Gravity.CENTER
                view.foreground = icon
            }
            view.compoundDrawablePadding = activity.dp(if (open) 12 else 0)
            view.setPadding(
                activity.dp(if (open) 13 else 5),
                activity.dp(8),
                activity.dp(if (open) 13 else 5),
                activity.dp(8),
            )
            view.contentDescription = when {
                destination == NativeDestination.ACTIVITY && activityChecking -> "Activity, checking for new alerts"
                destination == NativeDestination.ACTIVITY && activityCount > 0 ->
                    "Activity, $activityCount new ${if (activityCount == 1) "alert" else "alerts"}"
                destination == NativeDestination.SETTINGS && currentState.appUpdate.updateAvailable ->
                    "Settings, update available"
                else -> destination.label
            }
        }
        navigationItems.findViewWithTag<TextView>("native:exit")?.let { exit ->
            exit.text = if (open) "Exit Opah" else ""
            exit.gravity = if (open) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER
            if (open) {
                exit.foreground = null
                exit.setCompoundDrawablesRelativeWithIntrinsicBounds(
                    activity.nativeNavigationIcon(R.drawable.ic_chevron_left),
                    null,
                    null,
                    null,
                )
            } else {
                exit.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
                exit.foregroundGravity = Gravity.CENTER
                exit.foreground = activity.nativeNavigationIcon(R.drawable.ic_chevron_left)
            }
            exit.compoundDrawablePadding = activity.dp(if (open) 12 else 0)
            exit.setPadding(
                activity.dp(if (open) 13 else 5),
                activity.dp(8),
                activity.dp(if (open) 13 else 5),
                activity.dp(8),
            )
        }
    }

    private fun setNavigationVisible(visible: Boolean) {
        navigationRail.visibility = if (visible) View.VISIBLE else View.GONE
        if (!visible && root.navigationOpen) root.closeNavigation(restoreContentFocus = false)
    }

    private fun reviewRow(
        prefix: String,
        item: ReviewItem,
        state: Phase0UiState,
        visibleItemIds: List<String>,
    ): NativeRowModel {
        val objectLabel = (item.objects + item.audio).distinct().take(3)
            .joinToString(", ") { it.replace('_', ' ').replaceFirstChar(Char::uppercase) }
            .ifBlank { "Camera activity" }
        val relative = DateUtils.getRelativeTimeSpanString(
            (item.startTime * 1_000.0).toLong(),
            System.currentTimeMillis(),
            DateUtils.MINUTE_IN_MILLIS,
        ).toString()
        return action(
            "$prefix:${item.id}",
            cameraDisplayName(item.camera, state),
            "$objectLabel • $relative${if (item.hasBeenReviewed) " • Reviewed" else ""}",
            if (item.recordingAvailable == false) "Details" else "Play",
            thumbnail = NativeThumbnailRequest(NativeThumbnailKind.REVIEW, item.id),
        ) {
            if (item.recordingAvailable == false) {
                viewModel.selectReviewItem(item)
            } else {
                viewModel.playReview(item, visibleActivityItemIds = visibleItemIds)
            }
        }
    }

    private fun cameraDisplayName(cameraName: String, state: Phase0UiState): String =
        state.snapshot?.authorizedCameraNames?.get(cameraName)
            ?: state.snapshot?.cameras?.firstOrNull { it.name == cameraName }?.displayName
            ?: cameraName.replace('_', ' ').replaceFirstChar(Char::uppercase)

    private fun settingsPageValue(page: SettingsPage, state: Phase0UiState): String = when (page) {
        SettingsPage.APPEARANCE -> state.settings.appearanceMode.name.humanize()
        SettingsPage.PLAYBACK -> state.settings.streamPreference.name.humanize()
        SettingsPage.TV_ALERTS -> if (state.notificationPause.paused && state.notificationPause.available) notificationPauseLabel(state.notificationPause) else ""
        SettingsPage.PRIVACY -> if (state.privacy.pinConfigured) "PIN set" else "No PIN"
        SettingsPage.ABOUT -> if (state.appUpdate.updateAvailable) "Update ready" else displayedVersionName()
        else -> ""
    }

    private fun displayedVersionName(): String =
        if (BuildConfig.DOCUMENTATION_MODE) BuildConfig.VERSION_NAME.removeSuffix("-documentation")
        else BuildConfig.VERSION_NAME

    private fun ensurePlaybackCompatibilityChoicesLoaded(state: Phase0UiState) {
        val profile = state.activeProfile ?: return
        val device = state.device ?: return
        val loadKey = "${profile.apiBaseUrl}|${profile.username}|${device.manufacturer}|${device.model}|${device.device}"
        if (playbackCompatibilityLoadKey == loadKey) return
        playbackCompatibilityLoadKey = loadKey
        viewModel.loadCameraPlaybackCompatibilityChoices()
    }

    private fun showCreatePinFlow() {
        showPinDialog("Create a PIN") { first ->
            showPinDialog("Enter the PIN again", onCancelled = { first.fill('\u0000') }) { confirmation ->
                viewModel.setupLocalPin(first, confirmation, emptySet())
            }
        }
    }

    private fun showPinDialog(
        title: String,
        onCancelled: () -> Unit = {},
        onComplete: (CharArray) -> Unit,
    ) {
        val pinContainer = (activity.application as app.opah.tv.OpahApplication).container
        var protecting = false
        val dialog = createDialog(onDismiss = {
            if (protecting) { protecting = false; pinContainer.onProtectedPinPromptStopped() }
        })
        val entered = StringBuilder()
        val value = TextView(activity).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(NativeTheme.palette.text)
            setPadding(0, activity.dp(6), 0, activity.dp(8))
        }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(20), activity.dp(16), activity.dp(20), activity.dp(16))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 21f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
                gravity = Gravity.CENTER
            })
            addView(TextView(activity).apply {
                setText(R.string.native_pin_length_help)
                textSize = 13f
                setTextColor(NativeTheme.palette.secondaryText)
                gravity = Gravity.CENTER
                setPadding(0, activity.dp(2), 0, 0)
            })
            addView(value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val grid = android.widget.GridLayout(activity).apply {
            columnCount = 3
            alignmentMode = android.widget.GridLayout.ALIGN_BOUNDS
        }
        var deleteButton: TextView? = null
        var doneButton: TextView? = null
        fun updateValue() {
            value.text = buildString {
                repeat(entered.length) { append("● ") }
                repeat((4 - entered.length).coerceAtLeast(0)) { append("○ ") }
            }.trim()
            deleteButton?.let { button ->
                button.isEnabled = entered.isNotEmpty()
                button.alpha = if (button.isEnabled) 1f else 0.42f
            }
            doneButton?.let { button ->
                button.isEnabled = entered.length in 4..8
                button.alpha = if (button.isEnabled) 1f else 0.42f
            }
        }
        (listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "Delete", "0", "Done")).forEach { label ->
            val button = dialogButton(label) {
                when (label) {
                    "Delete" -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.lastIndex)
                    "Done" -> if (entered.length in 4..8) {
                        val result = entered.toString().toCharArray()
                        entered.clear()
                        dialog.dismiss()
                        onComplete(result)
                    }
                    else -> if (entered.length < 8) entered.append(label)
                }
                updateValue()
            }
            if (label == "Delete") deleteButton = button
            if (label == "Done") doneButton = button
            grid.addView(button, android.widget.GridLayout.LayoutParams().apply {
                width = activity.dp(86)
                height = activity.dp(44)
                setMargins(activity.dp(2), activity.dp(2), activity.dp(2), activity.dp(2))
            })
        }
        updateValue()
        column.addView(grid)
        dialog.setContentView(column)
        dialog.window?.apply {
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnShowListener {
            dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            grid.getChildAt(0)?.requestFocus()
        }
        dialog.setOnCancelListener { onCancelled() }
        pinContainer.onProtectedPinPromptStarted()
        protecting = true
        dialog.show()
    }

    private fun showCompatibilityModeDialog(camera: Camera) {
        val options = listOf(
            PlaybackCompatibilityTestMode.AUTOMATIC to ("Automatic" to "Recommended • tries safe choices and saves the first verified result"),
            PlaybackCompatibilityTestMode.STANDARD_CONNECTION to ("Standard connection" to "UDP transport • video and sound • automatic decoder"),
            PlaybackCompatibilityTestMode.RELIABLE_CONNECTION to ("Reliable connection" to "TCP transport • video and sound • automatic decoder"),
            PlaybackCompatibilityTestMode.VIDEO_ONLY to ("Video only" to "No audio pipeline • current transport preference"),
            PlaybackCompatibilityTestMode.RELIABLE_VIDEO_ONLY to ("Reliable video only" to "TCP transport • no audio pipeline"),
        )
        showChoiceDialog(
            title = "Check ${camera.displayName}",
            explanation = "The player closes automatically after Opah verifies a choice. The saved choice is used whenever this camera opens",
            choices = options.map { (mode, pair) -> Triple(mode.name, pair.first, pair.second) },
        ) { value -> viewModel.testCameraPlayback(camera.name, PlaybackCompatibilityTestMode.valueOf(value)) }
    }

    private fun showScheduleDialog(start: Int, end: Int) {
        showTimeDialog("Alert start time", start) { selectedStart ->
            showTimeDialog("Alert end time", end) { selectedEnd ->
                if (selectedStart == selectedEnd) {
                    showChoiceDialog(
                        "Choose different times",
                        "The start and end time cannot be the same",
                        listOf(Triple("again", "Choose again", "Return to the time picker")),
                    ) { showScheduleDialog(selectedStart, selectedEnd) }
                } else {
                    viewModel.setTvAlertScheduleWindow(selectedStart, selectedEnd)
                }
            }
        }
    }

    private fun showTimeDialog(title: String, current: Int, onComplete: (Int) -> Unit) {
        val normalized = current.coerceIn(0, 1439)
        var hour = when (val hour24 = normalized / 60) {
            0, 12 -> 12
            else -> hour24 % 12
        }
        var minute = normalized % 60
        var afternoon = normalized / 60 >= 12
        val dialog = createDialog()
        val selectedTime = TextView(activity).apply {
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(NativeTheme.palette.text)
            setPadding(0, activity.dp(8), 0, activity.dp(10))
        }
        val adjustmentRows = mutableListOf<TextView>()
        fun refresh() {
            selectedTime.text = activity.getString(
                R.string.native_time_picker_selected_time,
                hour,
                minute,
                if (afternoon) "PM" else "AM",
            )
            adjustmentRows.getOrNull(0)?.text = activity.getString(R.string.native_time_picker_hour, hour)
            adjustmentRows.getOrNull(1)?.text = activity.getString(R.string.native_time_picker_minute, minute)
            adjustmentRows.getOrNull(2)?.text = activity.getString(
                R.string.native_time_picker_time_of_day,
                if (afternoon) "PM" else "AM",
            )
        }
        fun adjustmentRow(
            accessibilityLabel: String,
            decrease: () -> Unit,
            increase: () -> Unit,
        ): TextView = TextView(activity).apply {
            textSize = 15f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(NativeTheme.palette.text)
            background = activity.nativeFlatFocusableBackground()
            isFocusable = true
            isClickable = true
            setPadding(activity.dp(12), activity.dp(6), activity.dp(12), activity.dp(6))
            contentDescription = "$accessibilityLabel. Press left to decrease, right or Select to increase"
            setOnClickListener { increase(); refresh() }
            setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                        decrease()
                        refresh()
                        true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        increase()
                        refresh()
                        true
                    }
                    else -> false
                }
            }
        }
        adjustmentRows += adjustmentRow(
            accessibilityLabel = "Hour",
            decrease = { hour = if (hour == 1) 12 else hour - 1 },
            increase = { hour = if (hour == 12) 1 else hour + 1 },
        )
        adjustmentRows += adjustmentRow(
            accessibilityLabel = "Minute",
            decrease = { minute = if (minute == 0) 59 else minute - 1 },
            increase = { minute = if (minute == 59) 0 else minute + 1 },
        )
        adjustmentRows += adjustmentRow(
            accessibilityLabel = "AM or PM",
            decrease = { afternoon = !afternoon },
            increase = { afternoon = !afternoon },
        )
        refresh()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                setText(R.string.native_time_picker_help)
                textSize = 14f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(4), 0, 0)
            })
            addView(selectedTime, LinearLayout.LayoutParams(activity.dp(520), ViewGroup.LayoutParams.WRAP_CONTENT))
            adjustmentRows.forEach { row ->
                addView(
                    row,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(44)).apply {
                        topMargin = activity.dp(1)
                    },
                )
            }
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(dialogButton("Cancel") { dialog.dismiss() })
                    addView(dialogButton("Save time") {
                        val hour24 = when {
                            afternoon && hour != 12 -> hour + 12
                            !afternoon && hour == 12 -> 0
                            else -> hour
                        }
                        dialog.dismiss()
                        onComplete(hour24 * 60 + minute)
                    })
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(58)).apply {
                    topMargin = activity.dp(10)
                },
            )
        }
        dialog.setContentView(column)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.setOnShowListener {
            dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            adjustmentRows.first().requestFocus()
        }
        dialog.show()
    }

    private fun showChoiceDialog(
        title: String,
        explanation: String,
        choices: List<Triple<String, String, String>>,
        preview: (suspend (String) -> Bitmap?)? = null,
        verifyPreview: (suspend () -> Boolean)? = null,
        onComplete: (String) -> Unit,
    ) {
        var previewJob: Job? = null
        var accessJob: Job? = null
        val picture = preview?.let { ImageView(activity).apply { scaleType = ImageView.ScaleType.FIT_CENTER } }
        val dialog = createDialog {
            previewJob?.cancel()
            accessJob?.cancel()
            picture?.setImageDrawable(null)
        }
        if (verifyPreview != null) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                text = explanation
                textSize = 14f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(4), 0, activity.dp(10))
            })
        }
        val recycler = RecyclerView(activity).apply {
            layoutManager = NativeLinearLayoutManager(activity)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val choiceHandlers = choices.associate { choice -> "choice:${choice.first}" to {
            dialog.dismiss()
            onComplete(choice.first)
        } }
        val adapter = NativeListAdapter(
            onActivate = { key -> choiceHandlers[key]?.invoke() },
            onFocused = { key, _ ->
                if (picture != null) {
                    previewJob?.cancel()
                    picture.setImageDrawable(null)
                    previewJob = activity.lifecycleScope.launch {
                        delay(220)
                        val bitmap = runCatching { preview(key.removePrefix("choice:")) }.getOrNull()
                        if (dialog.isShowing && kotlinx.coroutines.currentCoroutineContext().isActive) {
                            picture.setImageBitmap(bitmap)
                        }
                    }
                }
            },
        )
        recycler.addNativeFlatDividers()
        recycler.adapter = adapter
        adapter.submitList(choices.map { choice -> actionModel("choice:${choice.first}", choice.second, choice.third) }) {
            recycler.post { recycler.findViewHolderForAdapterPosition(0)?.itemView?.requestFocus() }
        }
        val height = activity.dp(nativeDialogListHeightDp(choices.size))
        if (verifyPreview != null) accessJob = activity.lifecycleScope.launch {
            while (isActive) {
                delay(30_000)
                if (!dialog.isShowing) break
                if (!runCatching { verifyPreview() }.getOrDefault(false)) {
                    dialog.dismiss()
                    break
                }
            }
        }
        if (picture == null) {
            container.addView(recycler, activity.dp(650), height)
        } else {
            container.addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(recycler, activity.dp(390), height)
                addView(picture, activity.dp(256), activity.dp(144))
            })
        }
        dialog.setContentView(container)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showReadingDialog(title: String, description: String, value: String) {
        val dialog = createDialog()
        val body = buildList {
            value.takeIf(String::isNotBlank)?.let(::add)
            description.takeIf(String::isNotBlank)?.let(::add)
        }.joinToString("\n\n").ifBlank { title }
        val scroll = ScrollView(activity).apply {
            isFocusable = true
            isClickable = true
            isFillViewport = true
            background = activity.nativeFlatReadingBackground()
            setPadding(activity.dp(14), activity.dp(12), activity.dp(14), activity.dp(12))
            contentDescription = "$title. $body. Use up and down to read"
            addView(
                TextView(activity).apply {
                    text = body
                    textSize = 16f
                    setTextColor(NativeTheme.palette.text)
                    setLineSpacing(activity.dp(3).toFloat(), 1f)
                },
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            setOnKeyListener { _, keyCode, event ->
                if (event.action != android.view.KeyEvent.ACTION_DOWN) return@setOnKeyListener false
                val step = activity.dp(210)
                when (keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> if (canScrollVertically(1)) {
                        smoothScrollBy(0, step)
                        true
                    } else {
                        false
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> if (canScrollVertically(-1)) {
                        smoothScrollBy(0, -step)
                        true
                    } else {
                        false
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER,
                    -> {
                        if (canScrollVertically(1)) smoothScrollBy(0, step) else smoothScrollTo(0, 0)
                        true
                    }
                    else -> false
                }
            }
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                setText(R.string.native_reading_help)
                textSize = 13f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(4), 0, activity.dp(10))
            })
            addView(
                scroll,
                LinearLayout.LayoutParams(
                    activity.dp(720),
                    activity.dp(nativeReadingDialogHeightDp(body.length)),
                ),
            )
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(dialogButton("Close") { dialog.dismiss() })
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = activity.dp(12) },
            )
        }
        dialog.setContentView(container)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.setOnShowListener {
            dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            scroll.requestFocus()
        }
        dialog.show()
    }

    private fun showTextEntryDialog(
        title: String,
        explanation: String,
        initial: String,
        multiline: Boolean = false,
        secret: Boolean = false,
        onComplete: (String) -> Unit,
    ) {
        val dialog = createDialog()
        if (secret) dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val input = EditText(activity).apply {
            setText(initial)
            setSelection(text.length)
            hint = title
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or
                if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
            setTextColor(NativeTheme.palette.text)
            setHintTextColor(NativeTheme.palette.secondaryText)
            setSingleLine(!multiline)
            if (secret) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                isSaveEnabled = false
                if (android.os.Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            maxLines = if (multiline) 3 else 1
            gravity = if (multiline) Gravity.TOP or Gravity.START else Gravity.CENTER_VERTICAL
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            if (secret && android.os.Build.VERSION.SDK_INT >= 26) {
                imeOptions = imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            background = activity.nativeFlatFieldBackground()
            setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8))
        }
        val complete = {
            val value = if (secret) input.text.toString() else input.text.toString().trim()
            if (secret) input.text.clear()
            dialog.dismiss()
            onComplete(value)
        }
        input.setOnEditorActionListener { _, actionId, event ->
            val submitted = actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                (event?.keyCode == android.view.KeyEvent.KEYCODE_ENTER &&
                    event.action == android.view.KeyEvent.ACTION_UP)
            if (submitted) complete()
            submitted
        }
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                text = title
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                text = explanation
                textSize = 14f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(4), 0, activity.dp(12))
            })
            addView(
                input,
                LinearLayout.LayoutParams(
                    activity.dp(650),
                    activity.dp(if (multiline) 112 else 50),
                ),
            )
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(dialogButton("Cancel") { dialog.dismiss() })
                    addView(dialogButton("Continue") {
                        complete()
                    })
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = activity.dp(14) },
            )
        }
        dialog.setContentView(container)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        prepareDialogKeyboard(dialog, input)
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        requestDialogKeyboard(dialog, input)
    }

    private fun showConnectionDialog(
        initialUrl: String,
        initialUsername: String,
        initialRtspHost: String,
        initialRtspPort: String,
        initialWithoutSignIn: Boolean = false,
        initialProxy: Boolean = false,
    ) {
        var submission: ConnectionFormSubmission? = null
        var clearPassword: (() -> Unit)? = null
        val dialog = createDialog {
            submission?.close()
            clearPassword?.invoke()
        }
        var useNoSignIn = initialWithoutSignIn
        val initialAccountUsername = initialUsername.takeUnless { initialWithoutSignIn }.orEmpty()
        val fields = listOf(
            dialogTextField(
                "https://frigate.example:8971",
                initialUrl,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            ),
            dialogTextField("Your Frigate account", initialAccountUsername),
            dialogTextField(
                "Your Frigate password",
                "",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            ),
            dialogTextField(
                "video.example.local",
                initialRtspHost,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            ),
            dialogTextField("8554", initialRtspPort, InputType.TYPE_CLASS_NUMBER),
        )
        var updateProxyVisibility: () -> Unit = {}
        val proxy = NativeProxySignIn(activity, initialProxy, { updateProxyVisibility() }) { prepareDialogKeyboard(dialog, it) }
        clearPassword = { fields[2].text?.clear(); proxy.clearSecrets() }
        fields.forEachIndexed { index, field -> field.tag = "connection:field:$index" }
        fields.forEachIndexed { index, field ->
            field.imeOptions = if (index == 0 || index == 1 || index == 3) {
                android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            } else {
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            }
            field.setOnEditorActionListener { _, actionId, _ ->
                when {
                    actionId == android.view.inputmethod.EditorInfo.IME_ACTION_NEXT &&
                        (index == 0 || index == 1 || index == 3) -> {
                        requestDialogKeyboard(dialog, fields[index + 1])
                        true
                    }
                    else -> false
                }
            }
            prepareDialogKeyboard(dialog, field)
        }
        val noSignInNotice = TextView(activity).apply {
            setText(R.string.frigate_without_sign_in_warning)
            textSize = 12.5f
            setTextColor(NativeTheme.palette.secondaryText)
            setPadding(activity.dp(2), activity.dp(3), 0, activity.dp(5))
            visibility = View.GONE
        }
        fun isInternalPort() = ConnectionProfileFactory.targetsDefaultInternalPort(fields[0].text.toString())
        fun withoutSignIn() = !proxy.selected && (isInternalPort() || useNoSignIn)
        val credentials = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(labeledDialogField("Username", fields[1]))
            addView(labeledDialogField("Password", fields[2]))
        }
        lateinit var accessChoice: TextView
        fun updateCredentialFields() {
            val noSignIn = withoutSignIn()
            fields[0].imeOptions = if (noSignIn) {
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            } else {
                android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
            }
            if (noSignIn) fields[2].text?.clear()
            credentials.visibility = if (noSignIn) View.GONE else View.VISIBLE
            noSignInNotice.visibility = if (noSignIn) View.VISIBLE else View.GONE
            accessChoice.visibility = if (isInternalPort() || proxy.selected) View.GONE else View.VISIBLE
            fields[1].hint = if (proxy.selected) "Frigate username, if required" else "Your Frigate account"
            fields[2].hint = if (proxy.selected) "Frigate password, if required" else "Your Frigate password"
            accessChoice.setText(if (useNoSignIn) R.string.frigate_connect_without_sign_in_on
                else R.string.frigate_connect_without_sign_in_off)
        }
        accessChoice = dialogButton(activity.getString(R.string.frigate_connect_without_sign_in_off)) {
            useNoSignIn = !useNoSignIn
            updateCredentialFields()
        }.apply {
            tag = "connection:without-sign-in"
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        fields[0].addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                useNoSignIn = false
                updateCredentialFields()
            }
        })
        var differentLiveVideoAddress = initialRtspHost.isNotBlank() ||
            initialRtspPort.trim().let { it.isNotEmpty() && it != "8554" }
        val liveVideoFields = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                TextView(activity).apply {
                    setText(R.string.native_separate_live_video_help)
                    textSize = 12.5f
                    setTextColor(NativeTheme.palette.secondaryText)
                    setPadding(activity.dp(2), activity.dp(4), 0, activity.dp(2))
                },
            )
            addView(
                labeledDialogField(
                    "Live video host",
                    fields[3],
                    "Enter a host name or IP address, not a full web address",
                ),
            )
            addView(labeledDialogField("Live video port", fields[4]))
        }
        lateinit var liveVideoChoice: TextView
        fun updateLiveVideoAddressChoice(openKeyboard: Boolean = false) {
            liveVideoChoice.text = if (differentLiveVideoAddress) {
                "Live video address  •  Different address"
            } else {
                "Live video address  •  Same as Frigate (recommended)"
            }
            liveVideoChoice.isVisible = !proxy.selected
            liveVideoFields.visibility = if (differentLiveVideoAddress && !proxy.selected) View.VISIBLE else View.GONE
            liveVideoChoice.contentDescription = if (differentLiveVideoAddress) {
                "Live video uses a different address, select to use the Frigate address"
            } else {
                "Live video uses the Frigate address, select to enter a different address"
            }
            if (differentLiveVideoAddress && openKeyboard) requestDialogKeyboard(dialog, fields[3])
        }
        liveVideoChoice = dialogButton("") {
            differentLiveVideoAddress = !differentLiveVideoAddress
            if (!differentLiveVideoAddress) {
                fields[3].setText("")
                fields[4].setText(R.string.native_default_rtsp_port)
            }
            updateLiveVideoAddressChoice(openKeyboard = differentLiveVideoAddress)
        }.apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(44)).apply {
                topMargin = activity.dp(8)
            }
        }
        val form = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(
                labeledDialogField(
                    "Frigate address",
                    fields[0],
                    "Use the address you would open to view Frigate in a browser",
                ),
            )
            addView(accessChoice)
            addView(proxy.view)
            addView(noSignInNotice)
            addView(credentials)
            addView(liveVideoChoice)
            addView(liveVideoFields)
        }
        updateCredentialFields()
        updateLiveVideoAddressChoice()
        updateProxyVisibility = { updateCredentialFields(); updateLiveVideoAddressChoice() }
        val formScroll = ScrollView(activity).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(form, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val feedback = TextView(activity).apply {
            tag = "connection:feedback"
            textSize = 14f
            setTextColor(NativeTheme.palette.text)
            setPadding(0, activity.dp(4), 0, activity.dp(4))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        val cancel = dialogButton("Cancel") { dialog.dismiss() }
        lateinit var test: TextView
        lateinit var connect: TextView
        fun submit(testOnly: Boolean) {
            submission?.submit(testOnly) submitJob@ { result ->
                val arguments = fields.map { it.text.toString() }
                val proxyCredentials = runCatching(proxy::credentials).getOrElse { result(Result.failure(it)); return@submitJob null }
                if (proxyCredentials != null) {
                    viewModel.submitProxyConnection(arguments[0], arguments[1], arguments[2], proxyCredentials, testOnly, result)
                } else if (testOnly) {
                    viewModel.testConnection(arguments[0], arguments[1], arguments[2], arguments[3], arguments[4], withoutSignIn(), result)
                } else {
                    viewModel.connect(arguments[0], arguments[1], arguments[2], arguments[3], arguments[4], withoutSignIn(), result)
                }
            }
        }
        test = dialogButton("Test connection") { submit(testOnly = true) }.apply { tag = "connection:test" }
        connect = dialogButton("Connect") { submit(testOnly = false) }.apply { tag = "connection:connect" }
        var lastAction: View? = null
        submission = ConnectionFormSubmission(
            onStatus = { busy, message ->
                if (busy) lastAction = dialog.currentFocus
                proxy.setBusy(busy)
                fields.forEach { field -> field.isEnabled = !busy }
                listOf(accessChoice, liveVideoChoice, test, connect).forEach { control ->
                    control.isEnabled = !busy
                    control.isFocusable = !busy
                    control.alpha = if (busy) 0.5f else 1f
                }
                if (!busy) updateCredentialFields()
                feedback.text = message
                feedback.visibility = View.VISIBLE
                if (busy) cancel.requestFocus() else lastAction?.requestFocus()
            },
            onConnected = { dialog.dismiss() },
        )
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                setText(R.string.native_frigate_connection)
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                setText(R.string.native_connection_privacy_help)
                textSize = 13f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(3), 0, activity.dp(6))
            })
            addView(feedback, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(formScroll, LinearLayout.LayoutParams(activity.dp(640), 0, 1f))
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(cancel)
                    addView(test)
                    addView(connect)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(58)).apply { topMargin = activity.dp(12) },
            )
        }
        dialog.setContentView(column)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        dialog.show()
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            minOf(activity.dp(480), activity.resources.displayMetrics.heightPixels - activity.dp(48)),
        )
        requestDialogKeyboard(dialog, fields.first())
    }

    private fun showRtspRouteDialog(initialHost: String, initialPort: String) {
        val dialog = createDialog()
        val host = dialogTextField(
            "Optional",
            initialHost,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        val port = dialogTextField("8554", initialPort, InputType.TYPE_CLASS_NUMBER)
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(22), activity.dp(18), activity.dp(22), activity.dp(18))
            background = activity.nativeGlassPanelBackground(strong = true)
            addView(TextView(activity).apply {
                setText(R.string.native_live_video_route)
                textSize = 22f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(NativeTheme.palette.text)
            })
            addView(TextView(activity).apply {
                setText(R.string.native_live_video_route_help)
                textSize = 14f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(0, activity.dp(4), 0, activity.dp(10))
            })
            addView(
                labeledDialogField(
                    "Live video host",
                    host,
                    "Enter a host name or IP address, not a full web address",
                ),
                LinearLayout.LayoutParams(activity.dp(620), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(
                labeledDialogField("Live video port", port),
                LinearLayout.LayoutParams(activity.dp(620), ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            addView(
                LinearLayout(activity).apply {
                    gravity = Gravity.END
                    addView(dialogButton("Cancel") { dialog.dismiss() })
                    addView(dialogButton("Save address") {
                        dialog.dismiss()
                        viewModel.updateRtspRoute(host.text.toString(), port.text.toString())
                    })
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(58)).apply { topMargin = activity.dp(12) },
            )
        }
        dialog.setContentView(column)
        dialog.window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        prepareDialogKeyboard(dialog, host)
        prepareDialogKeyboard(dialog, port)
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        requestDialogKeyboard(dialog, host)
    }

    private fun dialogTextField(
        hint: String,
        initial: String,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
    ): EditText = EditText(activity).apply {
        this.hint = hint
        setText(initial)
        setSingleLine(true)
        this.inputType = inputType
        setTextColor(NativeTheme.palette.text)
        setHintTextColor(NativeTheme.palette.secondaryText)
        background = activity.nativeFlatFieldBackground()
        setPadding(activity.dp(12), activity.dp(7), activity.dp(12), activity.dp(7))
    }

    private fun labeledDialogField(
        label: String,
        field: EditText,
        help: String? = null,
    ): LinearLayout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(activity).apply {
            text = label
            textSize = 12.5f
            setTextColor(NativeTheme.palette.secondaryText)
            setPadding(activity.dp(2), activity.dp(6), 0, activity.dp(3))
        })
        help?.let { message ->
            addView(TextView(activity).apply {
                text = message
                textSize = 11.5f
                setTextColor(NativeTheme.palette.secondaryText)
                setPadding(activity.dp(2), 0, 0, activity.dp(3))
            })
        }
        addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(46)))
    }

    private fun prepareDialogKeyboard(dialog: Dialog, field: EditText) {
        field.setOnClickListener { requestDialogKeyboard(dialog, field) }
        field.showSoftInputOnFocus = true
    }

    private fun requestDialogKeyboard(dialog: Dialog, field: EditText) {
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
        )
        field.requestFocus()
        field.setSelection(field.text.length)
        field.post {
            if (!dialog.isShowing) return@post
            field.requestFocus()
            val keyboard = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
            field.postDelayed({
                if (dialog.isShowing && field.hasFocus()) {
                    keyboard.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                }
            }, 180L)
        }
    }

    private fun dialogButton(label: String, action: () -> Unit): TextView = TextView(activity).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(NativeTheme.palette.text)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        background = activity.nativeFlatFocusableBackground()
        isFocusable = true
        isClickable = true
        setPadding(activity.dp(12), activity.dp(5), activity.dp(12), activity.dp(5))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, activity.dp(40)).apply {
            marginStart = activity.dp(4)
        }
        setOnClickListener { action() }
    }

    private fun loadThumbnail(row: NativeRowModel, imageView: ImageView) {
        val request = row.thumbnail ?: return
        val cacheKey = request.cacheKey
        imageView.tag = cacheKey
        cachedThumbnail(request)?.let { bitmap ->
            imageView.setImageBitmap(bitmap)
            return
        }
        thumbnailTargets.getOrPut(cacheKey, ::mutableListOf).add(WeakReference(imageView))
        if (thumbnailJobs[cacheKey]?.isActive == true) return
        thumbnailJobs[cacheKey] = activity.lifecycleScope.launch {
            val bitmap = refreshThumbnail(request)
            val targets = thumbnailTargets.remove(cacheKey).orEmpty()
            if (bitmap != null) {
                targets.forEach { reference ->
                    reference.get()?.takeIf { it.tag == cacheKey }?.setImageBitmap(bitmap)
                }
            }
            thumbnailJobs.remove(cacheKey)
        }
    }

    private fun cachedThumbnail(request: NativeThumbnailRequest): Bitmap? = when (request.kind) {
        NativeThumbnailKind.CAMERA -> viewModel.cachedCameraImage(request.sourceId)?.bitmap
        NativeThumbnailKind.REVIEW -> playbackItems(currentState)
            .firstOrNull { it.id == request.sourceId }
            ?.let(viewModel::cachedReviewImage)
            ?.bitmap
        NativeThumbnailKind.CLIP -> currentState.exports.items
            .firstOrNull { it.id == request.sourceId }
            ?.let(viewModel::cachedExportImage)
            ?.bitmap
        NativeThumbnailKind.SEARCH -> currentState.activitySearch.results
            .firstOrNull { it.id == request.sourceId }
            ?.let(viewModel::cachedSearchImage)
            ?.bitmap
    }

    private suspend fun refreshThumbnail(request: NativeThumbnailRequest): Bitmap? = when (request.kind) {
        NativeThumbnailKind.CAMERA -> viewModel.refreshCameraImage(request.sourceId, THUMBNAIL_HEIGHT_PX)
            .getOrNull()
            ?.bitmap
        NativeThumbnailKind.REVIEW -> playbackItems(currentState)
            .firstOrNull { it.id == request.sourceId }
            ?.let { viewModel.refreshReviewImage(it, THUMBNAIL_HEIGHT_PX).getOrNull()?.bitmap }
        NativeThumbnailKind.CLIP -> currentState.exports.items
            .firstOrNull { it.id == request.sourceId }
            ?.let { viewModel.refreshExportImage(it, THUMBNAIL_HEIGHT_PX).getOrNull()?.bitmap }
        NativeThumbnailKind.SEARCH -> currentState.activitySearch.results
            .firstOrNull { it.id == request.sourceId }
            ?.let { viewModel.refreshSearchImage(it, THUMBNAIL_HEIGHT_PX).getOrNull()?.bitmap }
    }

    private fun action(
        key: String,
        title: String,
        description: String = "",
        value: String = "",
        enabled: Boolean = true,
        selected: Boolean = false,
        thumbnail: NativeThumbnailRequest? = null,
        action: () -> Unit,
    ): NativeRowModel {
        val effectiveEnabled = interactionEnabled(key, enabled)
        adjustmentHandlers.remove(key)
        handlers[key] = action
        return actionModel(key, title, description, value, effectiveEnabled, selected, thumbnail)
    }

    private fun actionModel(
        key: String,
        title: String,
        description: String = "",
        value: String = "",
        enabled: Boolean = true,
        selected: Boolean = false,
        thumbnail: NativeThumbnailRequest? = null,
    ) = NativeRowModel(
        key,
        title,
        description,
        value,
        NativeRowKind.ACTION,
        enabled,
        selected,
        thumbnail,
    )

    private fun toggle(
        key: String,
        title: String,
        checked: Boolean,
        description: String = "",
        enabled: Boolean = true,
        action: () -> Unit,
    ): NativeRowModel {
        val effectiveEnabled = interactionEnabled(key, enabled)
        adjustmentHandlers.remove(key)
        handlers[key] = action
        return NativeRowModel(
            key,
            title,
            description,
            if (checked) "On" else "Off",
            NativeRowKind.TOGGLE,
            effectiveEnabled,
            checked,
        )
    }

    private fun choice(
        key: String,
        title: String,
        selected: Boolean,
        description: String = "",
        value: String = "",
        enabled: Boolean = true,
        action: () -> Unit,
    ): NativeRowModel {
        val effectiveEnabled = interactionEnabled(key, enabled)
        adjustmentHandlers.remove(key)
        handlers[key] = action
        return NativeRowModel(
            key = key,
            title = title,
            description = description,
            value = value,
            kind = NativeRowKind.CHOICE,
            enabled = effectiveEnabled,
            selected = selected,
        )
    }

    private fun cycleRow(key: String, title: String, value: String, action: () -> Unit): NativeRowModel =
        action(key, title, "Press to choose the next option", value.humanize(), action = action)

    private fun adjustment(
        key: String,
        title: String,
        value: String,
        description: String = "Use left and right to change",
        indicatorColor: Int? = null,
        adjustmentRange: NativeAdjustmentRange? = null,
        decrease: () -> Unit,
        increase: () -> Unit,
    ): NativeRowModel {
        handlers[key] = increase
        adjustmentHandlers[key] = { direction -> if (direction < 0) decrease() else increase() }
        return NativeRowModel(
            key = key,
            title = title,
            description = description,
            value = value,
            kind = NativeRowKind.ADJUSTMENT,
            adjustmentRange = adjustmentRange,
            enabled = interactionEnabled(key, true),
            indicatorColor = indicatorColor,
        )
    }

    private fun interactionEnabled(key: String, requested: Boolean): Boolean = requested && when {
        key.startsWith("alerts:") -> !currentState.tvAlerts.busy
        key.startsWith("privacy:") -> !currentState.privacy.busy
        else -> true
    }

    private fun info(
        key: String,
        title: String,
        description: String = "",
        value: String = "",
        indicatorColor: Int? = null,
    ): NativeRowModel {
        handlers.remove(key)
        adjustmentHandlers.remove(key)
        return NativeRowModel(
            key = key,
            title = title,
            description = description,
            value = value,
            kind = NativeRowKind.INFORMATION,
            enabled = true,
            indicatorColor = indicatorColor,
        )
    }

    private fun visual(
        key: String,
        title: String,
        description: String,
        value: String,
        segments: List<NativeMeterSegment>,
    ): NativeRowModel {
        handlers.remove(key)
        adjustmentHandlers.remove(key)
        return NativeRowModel(
            key = key,
            title = title,
            description = description,
            value = value,
            kind = NativeRowKind.VISUAL,
            enabled = true,
            meterSegments = segments,
        )
    }

    private fun dashboard(key: String, vararg metrics: NativeDashboardMetric): NativeRowModel {
        handlers.remove(key)
        adjustmentHandlers.remove(key)
        return NativeRowModel(
            key = key,
            title = "Dashboard",
            kind = NativeRowKind.DASHBOARD,
            enabled = false,
            dashboardMetrics = metrics.toList(),
        )
    }

    private fun reading(key: String, title: String, description: String = "", value: String = ""): NativeRowModel {
        handlers[key] = { showReadingDialog(title, description, value) }
        return NativeRowModel(key, title, description, value, NativeRowKind.READING, enabled = true)
    }

    private fun section(key: String, title: String, description: String = "") =
        NativeRowModel(key, title, description, kind = NativeRowKind.SECTION, enabled = false)

    private fun initialRoute(destinationName: String?, settingsPageName: String?): NativeRoute {
        val destination = when (destinationName) {
            "REVIEW", "ACTIVITY" -> NativeDestination.ACTIVITY
            "SAVED", "CLIPS" -> NativeDestination.CLIPS
            "SETTINGS", "CONNECTIONS", "INFORMATION", "ABOUT" -> NativeDestination.SETTINGS
            else -> NativeDestination.HOME
        }
        val settingsPage = if (destination == NativeDestination.SETTINGS) {
            when (destinationName) {
                "CONNECTIONS" -> SettingsPage.CONNECTION
                "INFORMATION" -> SettingsPage.SYSTEM
                "ABOUT" -> SettingsPage.ABOUT
                else -> settingsPageName?.let { name ->
                    runCatching { SettingsPage.valueOf(name) }.getOrNull()
                } ?: SettingsPage.MAIN
            }
        } else {
            SettingsPage.MAIN
        }
        return NativeRoute(destination, settingsPage)
    }

    private fun orderedCameras(cameras: List<Camera>, favorites: List<String>): List<Camera> {
        val favoriteOrder = favorites.withIndex().associate { it.value to it.index }
        return cameras.sortedWith(compareBy<Camera>({ favoriteOrder[it.name] ?: Int.MAX_VALUE }, { it.order }))
    }

    private fun playbackItems(state: Phase0UiState): List<ReviewItem> = (
        listOfNotNull(state.review.playbackItem) +
            state.review.items +
            state.snapshot?.recentReviewItems.orEmpty() +
            state.briefing.summary?.entries.orEmpty().map { it.item }
        ).distinctBy(ReviewItem::id)

    private fun minuteLabel(minute: Int): String {
        val normalized = minute.coerceIn(0, 1439)
        val hour = normalized / 60
        val minutePart = normalized % 60
        val displayHour = when (hour % 12) { 0 -> 12 else -> hour % 12 }
        return String.format(Locale.US, "%d:%02d %s", displayHour, minutePart, if (hour < 12) "AM" else "PM")
    }

    private fun durationLabel(seconds: Double): String {
        val hours = (seconds / 3600).toLong()
        val days = hours / 24
        return if (days > 0) "$days days" else "$hours hours"
    }

    private fun ReviewFilters.summaryWithoutStatus(): String = buildList {
        camera?.let { add(cameraDisplayName(it, currentState)) }
        label?.let { add(it.humanize()) }
        zone?.let { add(it.humanize()) }
        timeRange.takeUnless { it == ReviewTimeRange.LAST_DAY }?.let { add(it.displayName) }
    }.joinToString(" • ").ifBlank { "All cameras" }

    private fun ActivitySearchFilters.activeFilterCount(): Int = listOfNotNull(
        scope.takeUnless { it == EventSearchScope.IMAGES },
        cameraName,
        label,
        subLabel,
        zone,
        recognizedLicensePlate,
        timeRange.takeUnless { it == ActivitySearchTimeRange.ALL },
    ).size

    private fun ActivitySearchFilters.summary(state: Phase0UiState): String = buildList {
        scope.takeUnless { it == EventSearchScope.IMAGES }?.let { add(it.label) }
        cameraName?.let { add(cameraDisplayName(it, state)) }
        label?.let { add(it.humanize()) }
        subLabel?.let { add(it.humanize()) }
        zone?.let { add(it.humanize()) }
        recognizedLicensePlate?.let(::add)
        timeRange.takeUnless { it == ActivitySearchTimeRange.ALL }?.let { add(it.displayName) }
    }.joinToString(" • ")

    private fun Double?.metric(unit: String): String = this?.let { value ->
        "${String.format(Locale.US, "%.1f", value)} $unit"
    } ?: "Not reported"

    private fun Double.storageAmount(): String = when {
        this >= 1024.0 -> "${String.format(Locale.US, "%.1f", this / 1024.0)} GiB"
        else -> "${String.format(Locale.US, "%.0f", this)} MiB"
    }

    private fun storageColor(index: Int): Int = STORAGE_COLORS[index.mod(STORAGE_COLORS.size)]

    private fun formatTime(epochSeconds: Double): String =
        DateFormat.getTimeInstance(DateFormat.SHORT).format(Date((epochSeconds * 1_000).toLong()))

    private fun formatDate(epochSeconds: Double): String =
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date((epochSeconds * 1_000).toLong()))

    private fun formatDateTime(epochSeconds: Double): String =
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date((epochSeconds * 1_000).toLong()))

    private fun formatCompactDateTime(epochSeconds: Double): String =
        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            .format(Date((epochSeconds * 1_000).toLong()))

    private fun String.humanize(): String = lowercase(Locale.US)
        .replace('_', ' ')
        .replaceFirstChar(Char::uppercase)

    private inline fun <reified T : Enum<T>> T.next(): T {
        val values = enumValues<T>()
        return values[(ordinal + 1) % values.size]
    }

    private companion object {
        const val THUMBNAIL_HEIGHT_PX = 180
        const val LIVE_ACTION_MESSAGE_DISPLAY_MILLIS = 6_000L
        val STORAGE_COLORS = intArrayOf(
            0xFFFF7048.toInt(),
            0xFF53B7FF.toInt(),
            0xFF65D68A.toInt(),
            0xFFD29BFF.toInt(),
            0xFFFFB454.toInt(),
            0xFF7DD8D2.toInt(),
            0xFFFF7FA8.toInt(),
            0xFF8FA8FF.toInt(),
        )
    }
}

internal class NativeLinearLayoutManager(context: android.content.Context) : LinearLayoutManager(context) {
    override fun onFocusSearchFailed(
        focused: View,
        focusDirection: Int,
        recycler: RecyclerView.Recycler,
        state: RecyclerView.State,
    ): View? {
        val candidate = super.onFocusSearchFailed(focused, focusDirection, recycler, state)
        return candidate ?: focused
    }
}
