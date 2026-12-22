package app.opah.tv.ui.views

import app.opah.tv.playback.HistoryClock
import app.opah.tv.playback.HttpsLiveFailure
import app.opah.tv.playback.PlaybackAwakeState
import app.opah.tv.playback.ReceiveOnlyWebRtcPlayer
import app.opah.tv.playback.WebRtcReception

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.SystemClock
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isEmpty
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.opah.tv.OpahApplication
import app.opah.tv.PictureInPictureRequest
import app.opah.tv.R
import app.opah.tv.BuildConfig
import app.opah.tv.pipAspectRatio
import app.opah.tv.playback.LivePlaybackOptions
import app.opah.tv.playback.LivePlayer
import app.opah.tv.playback.LivePlayerFactory
import app.opah.tv.playback.PlaybackKind
import app.opah.tv.playback.PlaybackRequest
import app.opah.tv.playback.RecordedPlayerFactory
import app.opah.tv.playback.compatibility.AudioMode
import app.opah.tv.playback.compatibility.AfterRelease
import app.opah.tv.playback.compatibility.DecoderMode
import app.opah.tv.playback.compatibility.PlaybackAttempt
import app.opah.tv.playback.compatibility.PlaybackCandidate
import app.opah.tv.playback.compatibility.PlaybackAttemptId
import app.opah.tv.playback.compatibility.PlaybackCompatibilitySessionSnapshot
import app.opah.tv.playback.compatibility.PlaybackCompatibilityState
import app.opah.tv.playback.compatibility.PlaybackResult
import app.opah.tv.playback.compatibility.PlaybackTerminalCause
import app.opah.tv.playback.compatibility.PlaybackSnapshotPresentationOutcome
import app.opah.tv.playback.compatibility.FailureCategory
import app.opah.tv.playback.compatibility.PlaybackDiagnosticCode
import app.opah.tv.playback.compatibility.isMissingRtspSetup
import app.opah.tv.playback.media3.DefaultMedia3PlaybackFailureClassifier
import app.opah.tv.playback.media3.classify
import app.opah.tv.playback.compatibility.TransportMode
import app.opah.tv.playback.media3.PlayerViewMedia3VideoOutputTarget
import app.opah.tv.ui.DOCUMENTATION_URI_PREFIX
import app.opah.tv.ui.DocumentationSupport
import app.opah.tv.ui.PlaybackDiagnosticRow
import app.opah.tv.ui.boundedSeekPosition
import app.opah.tv.ui.playbackDiagnosticReason
import app.opah.tv.playback.media3.SingleLivePlaybackRequestId
import app.opah.tv.playback.media3.SingleLivePlaybackSession
import app.opah.tv.playback.media3.SingleLiveDowngradeNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class NativePlaybackControl(
    val key: String,
    val label: String,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit,
)

internal data class NativeLiveRecoveryActions(
    val retry: (() -> Unit)? = null,
    val chooseStream: (() -> Unit)? = null,
    val tryHttps: (() -> Unit)? = null,
    val chooseConnection: (() -> Unit)? = null,
)

internal enum class NativePlaybackControlPlacement { CONTEXT, MORE }

internal fun nativePlaybackControlPlacement(@Suppress("UNUSED_PARAMETER") key: String): NativePlaybackControlPlacement =
    NativePlaybackControlPlacement.CONTEXT

internal fun nativePlaybackResizeMode(stretched: Boolean): Int = if (stretched) {
    AspectRatioFrameLayout.RESIZE_MODE_FILL
} else {
    AspectRatioFrameLayout.RESIZE_MODE_FIT
}

internal const val AUTOMATIC_REVIEW_WATCH_MILLIS = 8_000L

private val playbackMediaKeys = setOf(
    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
    KeyEvent.KEYCODE_MEDIA_PLAY,
    KeyEvent.KEYCODE_MEDIA_PAUSE,
    KeyEvent.KEYCODE_MEDIA_REWIND,
    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
)

internal fun automaticReviewWatchThresholdMillis(durationMillis: Long?): Long =
    durationMillis?.takeIf { it > 0L }?.coerceAtMost(AUTOMATIC_REVIEW_WATCH_MILLIS)
        ?: AUTOMATIC_REVIEW_WATCH_MILLIS

internal fun watchedEnoughForAutomaticReview(watchedMillis: Long, durationMillis: Long?): Boolean =
    watchedMillis >= automaticReviewWatchThresholdMillis(durationMillis)

internal data class NativeTimelineRange(val positionMillis: Long = 0L, val durationMillis: Long? = null, val seekable: Boolean = false)

internal class NativeTimelineAccessibility(
    private val range: () -> NativeTimelineRange,
    private val seekBy: (Long) -> Unit,
) : View.AccessibilityDelegate() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = "android.widget.SeekBar"
        val state = range()
        val duration = state.durationMillis?.takeIf { it > 0L } ?: return
        val position = state.positionMillis.coerceIn(0L, duration)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
            AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0f, duration / 1_000f, position / 1_000f,
        )
        if (host.isEnabled && state.seekable) {
            if (position < duration) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
            if (position > 0L) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        }
    }

    override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
        val offset = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 10_000L
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -10_000L
            else -> return super.performAccessibilityAction(host, action, args)
        }
        val state = range()
        val duration = state.durationMillis?.takeIf { it > 0L } ?: return false
        if (!host.isEnabled || !state.seekable || (offset > 0L && state.positionMillis >= duration) ||
            (offset < 0L && state.positionMillis <= 0L)) return false
        seekBy(offset)
        return true
    }
}

/** Content-sized live chrome remains bounded by the TV safe area. */
private class NativePlaybackOverlayColumn @JvmOverloads constructor(
    context: Context,
    minimumDp: Int = 0,
    private val maximumDp: Int? = null,
) : LinearLayout(context) {
    init { minimumWidth = context.dp(minimumDp) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maximum = maximumDp?.let(context::dp)
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val boundedWidth = if (maximum != null && mode != MeasureSpec.EXACTLY) {
            val available = if (mode == MeasureSpec.UNSPECIFIED) maximum else MeasureSpec.getSize(widthMeasureSpec)
            MeasureSpec.makeMeasureSpec(minOf(available, maximum), MeasureSpec.AT_MOST)
        } else widthMeasureSpec
        super.onMeasure(boundedWidth, heightMeasureSpec)
    }
}

@UnstableApi
@SuppressLint("ViewConstructor")
internal class NativePlaybackSurface(
    private val activity: ComponentActivity,
    val request: PlaybackRequest,
    private val preferRtpTcp: Boolean,
    startMuted: Boolean,
    initialControls: List<NativePlaybackControl> = emptyList(),
    initialActionMessage: String? = null,
    pictureInPictureAvailable: Boolean = false,
    private val onEnterPictureInPicture: (PictureInPictureRequest) -> Boolean = { false },
    private val onCompatibilityTestStatus: (String) -> Unit = {},
    private val onClose: () -> Unit,
    private val onAutomaticReviewWatchThresholdReached: () -> Unit = {},
    private val onPlaybackEnded: () -> Unit = {},
    initialFeedbackPending: Boolean = false,
    initialLiveRecoveryActions: NativeLiveRecoveryActions = NativeLiveRecoveryActions(),
    private val prepareHttpLive: suspend (PlaybackRequest) -> app.opah.tv.playback.AuthenticatedHttpLive? = { null },
    private val httpsPlayerFactory: (app.opah.tv.playback.AuthenticatedHttpLive, app.opah.tv.playback.media3.ExclusiveVideoOutputLease) -> app.opah.tv.playback.HttpsLivePlayer =
        { live, lease ->
            val client = live.clientFor((activity.application as OpahApplication).container.httpClient)
            app.opah.tv.playback.HttpsLivePlayer(activity, client, lease, live.isAuthorized, localTransport = live.localTransport)
        },
    private val livePlayerFactory: LivePlayerFactory = (activity.application as OpahApplication).container.livePlayerFactory,
    private val openLiveSession: suspend (SingleLivePlaybackRequestId, PlayerViewMedia3VideoOutputTarget, Boolean) -> SingleLivePlaybackSession =
        { id, output, videoOnly -> (activity.application as OpahApplication).container.singleLivePlaybackCoordinator.open(id, output, videoOnly) },
    private val recordedPlayerFactory: (Context, okhttp3.OkHttpClient, Boolean) -> ExoPlayer = RecordedPlayerFactory::create,
    private val recordedClient: () -> okhttp3.OkHttpClient = { (activity.application as OpahApplication).container.httpClient },
    private val onWebRtcFallback: (String) -> Unit = {},
    private val talkbackRoute: () -> app.opah.tv.playback.TalkbackRoute? = { app.opah.tv.playback.tvTalkbackRoute(activity) },
    private val onPlaybackDiagnostics: (List<PlaybackDiagnosticRow>) -> Unit = {},
) : FrameLayout(activity) {
    private val application = activity.application as OpahApplication
    private val documentationPlayback = BuildConfig.DOCUMENTATION_MODE &&
        request.uri.startsWith(DOCUMENTATION_URI_PREFIX)
    private val birdseye = request.stretchPreferenceKey == app.opah.tv.playback.BIRDSEYE_STRETCH_PREFERENCE_KEY
    private val screenAwake = NativePlaybackScreenAwake(activity, this, enabled = !documentationPlayback && !request.compatibilityTest)
    private val awakeStream = screenAwake.openStream()
    private var awakeSessionActive = false
    private val playerView = PlayerView(activity).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        isFocusable = false
        setBackgroundColor(Color.BLACK)
    }
    private val liveStartupCover = if (request.kind == PlaybackKind.LIVE &&
        request.liveCompatibilityRequestId != null && !request.compatibilityTest && !documentationPlayback
    ) {
        // Keep the SurfaceView attached so the player can verify frames behind this cover.
        View(activity).apply {
            setBackgroundColor(Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    } else null
    private val documentationImage = if (documentationPlayback) {
        ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            val cameraName = request.cameraName
                ?: request.uri.removePrefix(DOCUMENTATION_URI_PREFIX).substringBefore('?')
            setImageBitmap(DocumentationSupport.images(activity).camera(cameraName)?.bitmap)
            contentDescription = "Fictional documentation camera scene"
        }
    } else {
        null
    }
    private val title = TextView(activity).apply {
        setTextColor(Color.WHITE)
        textSize = 20f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setShadowLayer(5f, 0f, 2f, Color.BLACK)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        text = request.title
    }
    private val status = TextView(activity).apply {
        setTextColor(0xFFD7E1EE.toInt())
        textSize = 13f
        maxLines = 2
        text = if (liveStartupCover != null) activity.getString(R.string.native_playback_loading)
            else request.detail ?: if (request.kind == PlaybackKind.LIVE) "Live" else "Recording"
        setShadowLayer(5f, 0f, 2f, Color.BLACK)
    }
    private val progress = TextView(activity).apply {
        setTextColor(0xFFD7E1EE.toInt())
        textSize = 12f
        setShadowLayer(5f, 0f, 2f, Color.BLACK)
        visibility = if (request.kind == PlaybackKind.RECORDED) View.VISIBLE else View.GONE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val primaryControls = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        clipChildren = false
    }
    private val contextControls = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        clipChildren = false
        visibility = View.GONE
    }
    private val mainControlRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        clipChildren = false
    }
    private val mainControlScroller = HorizontalScrollView(activity).apply {
        isFocusable = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        setPadding(0, activity.dp(3), 0, activity.dp(3))
        addView(mainControlRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val moreControls = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    private val moreScroller = HorizontalScrollView(activity).apply {
        isFocusable = false
        isFillViewport = true
        overScrollMode = View.OVER_SCROLL_NEVER
        isHorizontalScrollBarEnabled = false
        visibility = View.GONE
        addView(moreControls, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }
    private val actionMessage = TextView(activity).apply {
        setTextColor(0xFFE6F0FB.toInt())
        textSize = 12f
        gravity = Gravity.CENTER
        visibility = View.GONE
        setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6))
    }
    private val controlHint = TextView(activity).apply {
        setTextColor(0xFFE6F0FB.toInt())
        textSize = 12f
        gravity = Gravity.CENTER
        minHeight = activity.dp(20)
        maxWidth = activity.dp(320)
        setLines(2)
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val timeline = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        max = 1_000
        progressTintList = ColorStateList.valueOf(NativeTheme.palette.focus)
        progressBackgroundTintList = ColorStateList.valueOf(0xFF586575.toInt())
    }
    private val progressStrip = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = if (request.kind == PlaybackKind.RECORDED) View.VISIBLE else View.GONE
        isFocusable = request.kind == PlaybackKind.RECORDED
        isClickable = request.kind == PlaybackKind.RECORDED
        tag = "recorded:timeline"
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        background = activity.nativeFlatOverlayFocusableBackground()
        contentDescription = "Playback timeline, use left and right to seek 10 seconds"
        accessibilityDelegate = NativeTimelineAccessibility({ timelineRange }, ::seekBy)
        setPadding(activity.dp(10), 0, activity.dp(10), activity.dp(3))
        setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN || request.kind != PlaybackKind.RECORDED) {
                return@setOnKeyListener false
            }
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000L); true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(10_000L); true }
                else -> false
            }
        }
        setOnClickListener { togglePlayback() }
        onFocusChangeListener = OnFocusChangeListener { _, focused ->
            if (focused) controlHint.setText(R.string.native_playback_seek_help)
        }
        addView(progress, LinearLayout.LayoutParams(activity.dp(92), LayoutParams.WRAP_CONTENT))
        addView(
            timeline,
            LinearLayout.LayoutParams(0, activity.dp(3), 1f).apply { marginStart = activity.dp(8) },
        )
    }
    private var player: ExoPlayer? = null
    internal var playingLiveStreamName: String? = null
        private set
    private var liveJob: Job? = null
    private var httpsBackend: app.opah.tv.playback.HttpsLivePlayer? = null
    private var rtcPlayer: ReceiveOnlyWebRtcPlayer? = null
    internal var webRtcReception = WebRtcReception()
        private set
    private var httpsPipCheck: ((entering: Boolean) -> Unit)? = null
    private var httpsPipConfirmed = false
    private var directPlaybackJob: Job? = null
    private var directLivePlayer: LivePlayer? = null
    private var recordedPositionMillis = request.historyClock?.initialPositionMillis ?: 0L
    private var recordedPlayWhenReady = true
    private var progressJob: Job? = null
    private var muted = startMuted
    private var compatibilityTestExitScheduled = false
    private var playbackEndedReported = false
    private var automaticReviewThresholdReported = false
    private var watchedPlaybackMillis = 0L
    private var lastWatchSampleElapsedRealtime: Long? = null
    private var documentationPositionMillis =
        if (documentationPlayback) DocumentationSupport.data.nativePlaybackPositionMillis() else 0L
    private var timelineRange = NativeTimelineRange()
    private val documentationDurationMillis =
        if (documentationPlayback) DocumentationSupport.data.nativePlaybackDurationMillis() else 0L
    private var pictureInPictureReady = false
    private var pictureInPictureActive = false
    private var chromeVisible = true
    private var moreExpanded = false
    private var chromeHideJob: Job? = null
    private val heldKeys = mutableSetOf<Int>()
    private var revealKey: Int? = null
    private var selectTarget: View? = null
    private var interactionOverlayOpen = false
    private var closed = false
    private var feedbackPending = initialFeedbackPending
    private var liveRecoveryActions = initialLiveRecoveryActions
    private var automaticConnectionActive = false
    private var liveConnectionPreparing = false
    private val allowPictureInPicture = pictureInPictureAvailable
    private var setupRecoveryVisible = false
    private var recoveryBackOnly = false
    private var recoverySizeOnly = false
    private var terminalRtspSession: SingleLivePlaybackSession? = null
    private var liveDowngradeNotice: SingleLiveDowngradeNotice? = null
    private var recoveryActionJob: Job? = null
    private val dynamicButtons = linkedMapOf<String, TextView>()
    private val coordinatorOwned = request.kind == PlaybackKind.LIVE &&
        (request.liveCompatibilityRequestId != null || request.httpsLiveRequestId != null)
    private val playPause = controlButton("Pause", R.drawable.ic_pause, "Pause playback", emphasized = true) {
        togglePlayback()
    }
    private val seekBack = controlButton("10 sec", R.drawable.ic_replay, "Back 10 seconds") { seekBy(-10_000L) }.apply {
        visibility = if (request.kind == PlaybackKind.RECORDED) View.VISIBLE else View.GONE
    }
    private val seekForward = controlButton("10 sec", R.drawable.ic_forward, "Forward 10 seconds") { seekBy(10_000L) }.apply {
        visibility = if (request.kind == PlaybackKind.RECORDED) View.VISIBLE else View.GONE
    }
    private val audio = controlButton(
        if (muted) "Muted" else "Audio",
        if (muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on,
        if (muted) "Turn on audio" else "Mute audio",
    ) { toggleAudio() }
    private val talkButton = controlButton("Hold to talk", null, "Hold to talk") {
        controlHint.text = controlHint.context.getString(R.string.tv_hold_ok_to_talk_release_to_stop)
    }.apply { tag = "playback:talk" }
    private val talk = NativeTalkbackControl(activity, talkButton, talkbackRoute, {
        !closed && rtcPlayer?.isPaused == false && webRtcReception.iceConnected &&
            webRtcReception.renderedFrames > 0 && !pictureInPictureActive && !interactionOverlayOpen
    }) { detail ->
        actionMessage.text = detail
        actionMessage.visibility = View.VISIBLE
    }
    private val retry = controlButton("Retry", R.drawable.ic_retry, "Try playback again") { retryPlayback() }.apply {
        visibility = View.GONE
    }
    private val pictureInPicture = controlButton(
        "PiP",
        R.drawable.ic_picture_in_picture,
        "Picture-in-picture",
    ) { enterPictureInPicture() }.apply {
        tag = "playback:pip"
        isEnabled = false
        alpha = 0.45f
        visibility = if (pictureInPictureAvailable && request.kind == PlaybackKind.LIVE && !request.receiveOnlyWebRtc) View.VISIBLE else View.GONE
    }
    private val moreButton = controlButton("More", R.drawable.ic_more, "More playback actions") { toggleMoreControls() }.apply {
        tag = "more"
        visibility = View.GONE
    }
    private val recoveryChooseStream = activity.getString(R.string.native_live_stream).let { label ->
        controlButton(label, R.drawable.ic_settings, label) {
            runLiveRecovery(NativeLiveRecoveryActions::chooseStream)
        }.apply { tag = "playback:recovery-stream" }
    }
    private val recoveryRetry = controlButton("Try again", R.drawable.ic_retry, "Try again") {
        runLiveRecovery(NativeLiveRecoveryActions::retry)
    }.apply { tag = "playback:recovery-retry" }
    private val recoveryHttps = controlButton("Connection", R.drawable.ic_videocam, "Try another connection") {
        runLiveRecovery(NativeLiveRecoveryActions::tryHttps)
    }
        .apply { tag = "playback:recovery-https" }
    private val recoveryConnection = controlButton("Connection", R.drawable.ic_videocam, "Choose another connection") { liveRecoveryActions.chooseConnection?.invoke() }
        .apply { tag = "playback:recovery-connection" }
    private val recoveryBack = controlButton("Back", R.drawable.ic_arrow_back, "Back", action = onClose)
        .apply { tag = "playback:recovery-back" }
    private val recoveryControls = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        visibility = View.GONE
        addView(recoveryHttps)
        addView(recoveryChooseStream)
        addView(recoveryRetry)
        addView(recoveryConnection)
        addView(recoveryBack)
    }
    private val topPanel: LinearLayout
    private val bottomPanel: LinearLayout

    init {
        setBackgroundColor(Color.BLACK)
        isFocusable = true
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        liveStartupCover?.let { addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        documentationImage?.let { image ->
            addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        topPanel = NativePlaybackOverlayColumn(activity, minimumDp = 220, maximumDp = 680).apply {
            tag = "playback:heading"
            orientation = LinearLayout.VERTICAL
            setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
            background = activity.nativeGlassOverlayBackground()
            addView(title)
            addView(status)
        }
        addView(
            topPanel,
            LayoutParams(if (request.kind == PlaybackKind.LIVE) LayoutParams.WRAP_CONTENT else activity.dp(680), LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                topMargin = activity.dp(24)
                marginStart = activity.dp(36)
                marginEnd = activity.dp(36)
            },
        )
        mainControlRow.addView(controlButton("Back", R.drawable.ic_arrow_back, "Back", action = onClose).apply { tag = "playback:back" })
        mainControlRow.addView(contextControls)
        mainControlRow.addView(primaryControls)
        primaryControls.addView(seekBack)
        primaryControls.addView(playPause)
        primaryControls.addView(seekForward)
        primaryControls.addView(audio)
        if (request.receiveOnlyWebRtc) {
            primaryControls.addView(talkButton)
            primaryControls.addView(controlButton("Info", R.drawable.ic_videocam, "Connection details") {
                val info = webRtcReception
                actionMessage.text = listOf(
                    if (info.signalingConnected) "Signaling connected" else "Waiting for signaling",
                    if (info.iceConnected) "Media connected" else "Waiting for media",
                    info.firstFrameMillis?.let { "First frame " + it + " ms" } ?: "Waiting for video",
                    "Audio packets " + info.receivedAudioPackets
                ).joinToString(" • ")
                actionMessage.visibility = View.VISIBLE
            }.apply { tag = "playback:rtc-info" })
        }
        primaryControls.addView(retry)
        primaryControls.addView(pictureInPicture)
        primaryControls.addView(moreButton)
        bottomPanel = NativePlaybackOverlayColumn(activity, minimumDp = 320).apply {
            tag = "playback:controls"
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(10))
            background = activity.nativeGlassOverlayBackground()
            clipChildren = false
            addView(
                actionMessage,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
            addView(progressStrip, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(controlHint, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(moreScroller, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(mainControlScroller, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            addView(recoveryControls, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(
            bottomPanel,
            LayoutParams(if (request.kind == PlaybackKind.LIVE) LayoutParams.WRAP_CONTENT else LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                marginStart = activity.dp(36)
                marginEnd = activity.dp(36)
                bottomMargin = activity.dp(24)
            },
        )
        if (documentationPlayback) {
            startDocumentationPlayback()
        } else if (request.httpsLiveRequestId != null) {
            startHttpsPlayback()
        } else if (request.kind == PlaybackKind.LIVE && request.liveCompatibilityRequestId != null) {
            startCompatibilityPlayback(request.liveCompatibilityRequestId)
        } else {
            directPlaybackJob = activity.lifecycleScope.launch {
                activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    try {
                        startDirectPlayback()
                        awaitCancellation()
                    } finally {
                        releaseDirectPlayback()
                    }
                }
            }
        }
        updateControls(initialControls, initialActionMessage, initialFeedbackPending)
        if (request.compatibilityTest) {
            bottomPanel.visibility = View.GONE
        } else {
            primaryControls.post { if (!setupRecoveryVisible) focusPlaybackControls() }
        }
    }

    fun updateLiveRecoveryActions(actions: NativeLiveRecoveryActions) {
        liveRecoveryActions = actions
        recoveryChooseStream.visibility = if (actions.chooseStream == null || recoveryBackOnly) View.GONE else View.VISIBLE
        recoveryRetry.visibility = if (actions.retry == null || recoveryBackOnly || recoverySizeOnly) View.GONE else View.VISIBLE
        recoveryHttps.visibility = if (actions.tryHttps == null || recoveryBackOnly || recoverySizeOnly) View.GONE else View.VISIBLE
        recoveryConnection.visibility = if (actions.chooseConnection == null || recoveryBackOnly || recoverySizeOnly) View.GONE else View.VISIBLE
        if (setupRecoveryVisible && findFocus()?.takeIf {
                recoveryControls.isAncestorOf(it) && it.isShown && it.isEnabled && it.isFocusable
            } == null
        ) focusRecovery()
    }

    private fun showSetupRecovery(visible: Boolean, backOnly: Boolean = false) {
        val newlyVisible = visible && !setupRecoveryVisible
        recoveryBackOnly = backOnly
        setupRecoveryVisible = visible && !request.compatibilityTest
        recoveryControls.visibility = if (setupRecoveryVisible) View.VISIBLE else View.GONE
        mainControlScroller.visibility = if (setupRecoveryVisible) View.GONE else View.VISIBLE
        if (setupRecoveryVisible) {
            moreExpanded = false
            moreScroller.visibility = View.GONE
            pictureInPictureReady = false
            updateLiveRecoveryActions(liveRecoveryActions)
            showChrome(requestFocus = false)
            if (newlyVisible) recoveryControls.post { if (!closed && setupRecoveryVisible && !interactionOverlayOpen) focusRecovery() }
        }
    }

    private fun focusRecovery() {
        (recoveryControls.firstEnabledFocusableChild() ?: recoveryBack).requestFocus()
    }

    private fun runLiveRecovery(action: (NativeLiveRecoveryActions) -> (() -> Unit)?) {
        val selected = action(liveRecoveryActions) ?: return
        val terminalSession = terminalRtspSession
        if (terminalSession == null) {
            selected()
            return
        }
        if (recoveryActionJob?.isActive == true) return
        recoveryActionJob = activity.lifecycleScope.launch {
            val released = try {
                terminalSession.close()
                !terminalSession.snapshots.value.cleanupHandedOff
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (closed || terminalRtspSession !== terminalSession ||
                !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            ) return@launch
            if (released) {
                action(liveRecoveryActions)?.invoke()
            } else {
                status.setText(R.string.playback_diagnostic_release_failed)
                showSetupRecovery(true, backOnly = true)
            }
        }
    }

    fun updateControls(updated: List<NativePlaybackControl>, message: String?, feedbackPending: Boolean = false) {
        val messageChanged = actionMessage.text.toString() != message.orEmpty()
        val pendingChanged = this.feedbackPending != feedbackPending
        this.feedbackPending = feedbackPending
        val focusedKey = findFocus()?.tag as? String
        val dynamicControlHadFocus = focusedKey != null
        playerView.resizeMode = nativePlaybackResizeMode(
            updated.firstOrNull { it.key == "stretch" }?.selected == true,
        )
        rtcPlayer?.picture?.resizeMode = playerView.resizeMode
        val nextKeys = updated.map(NativePlaybackControl::key).toSet()
        dynamicButtons.keys.filter { it !in nextKeys }.toList().forEach { key ->
            dynamicButtons.remove(key)?.let { button ->
                if (selectTarget === button) {
                    button.isPressed = false
                    selectTarget = null
                }
                (button.parent as? ViewGroup)?.removeView(button)
            }
        }
        fun reconcile(group: LinearLayout, placement: NativePlaybackControlPlacement) {
            updated.filter { nativePlaybackControlPlacement(it.key) == placement }.forEachIndexed { index, control ->
                val button = dynamicButtons.getOrPut(control.key) {
                    controlButton(control.label, nativePlaybackControlIcon(control.key), control.label, action = control.onClick)
                        .apply { tag = control.key }
                }
                if (group.indexOfChild(button) != index) {
                    (button.parent as? ViewGroup)?.removeView(button)
                    group.addView(button, index)
                }
                if (button.contentDescription?.toString() != control.label) {
                    updateControlContent(button, control.label, nativePlaybackControlIcon(control.key), control.label)
                }
                button.isEnabled = control.enabled
                button.isSelected = control.selected
                button.alpha = if (control.enabled) 1f else 0.5f
                button.setOnClickListener { control.onClick() }
                if (!control.enabled && selectTarget === button) {
                    button.isPressed = false
                    selectTarget = null
                }
            }
        }
        reconcile(contextControls, NativePlaybackControlPlacement.CONTEXT)
        reconcile(moreControls, NativePlaybackControlPlacement.MORE)
        contextControls.visibility = if (contextControls.isEmpty()) View.GONE else View.VISIBLE
        moreButton.visibility = if (moreControls.isEmpty()) View.GONE else View.VISIBLE
        if (moreControls.isEmpty()) moreExpanded = false
        updateMoreControlsVisibility()
        actionMessage.text = message.orEmpty()
        actionMessage.visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
        if (dynamicControlHadFocus && chromeVisible && !interactionOverlayOpen &&
            findFocus()?.takeIf { bottomPanel.isAncestorOf(it) && it.isEnabled && it.isFocusable && it.isShown } == null
        ) {
            bottomPanel.post {
                if (closed || !chromeVisible || interactionOverlayOpen) return@post
                val target = findViewWithTag<View>(focusedKey)?.takeIf { it.isEnabled && it.isFocusable }
                    ?: contextControls.firstEnabledFocusableChild()
                    ?: primaryControls.firstEnabledFocusableChild()
                    ?: moreControls.firstEnabledFocusableChild()
                target?.requestFocus()
            }
        }
        if ((messageChanged && !message.isNullOrBlank()) || (pendingChanged && feedbackPending)) {
            showChrome(requestFocus = false)
        } else if (messageChanged || pendingChanged) {
            scheduleChromeHide()
        }
    }

    fun close() {
        closed = true
        talk.detach()
        rtcPlayer?.picture?.visibility = View.INVISIBLE
        rtcPlayer?.setAudio(false)
        clearHistoryTracking()
        closeHttpPictureInPicture()
        awakeSessionActive = false
        screenAwake.close()
        stopHttpsPlayback()
        selectTarget?.isPressed = false
        playingLiveStreamName = null
        selectTarget = null
        heldKeys.clear()
        chromeHideJob?.cancel()
        chromeHideJob = null
        liveJob?.cancel()
        liveJob = null
        recoveryActionJob?.cancel()
        recoveryActionJob = null
        terminalRtspSession = null
        directPlaybackJob?.cancel()
        directPlaybackJob = null
        progressJob?.cancel()
        progressJob = null
        playerView.player = null
        if (!coordinatorOwned) releaseDirectPlayback()
        else player = null
    }

    fun setPictureInPictureActive(active: Boolean) {
        if (closed) return
        pictureInPictureActive = active
        if (active) {
            talk.release()
            selectTarget?.isPressed = false
            selectTarget = null
            heldKeys.clear()
            revealKey = null
            chromeHideJob?.cancel()
            topPanel.visibility = View.GONE
            bottomPanel.visibility = View.GONE
        } else {
            if (httpsPipConfirmed) {
                httpsPipConfirmed = false
                playerView.visibility = View.INVISIBLE
                httpsPipCheck?.invoke(false)
            }
            showChrome(requestFocus = false)
        }
    }

    /** Controller-owned selectors and dialogs suspend idle chrome until dismissed. */
    fun setInteractionOverlayOpen(open: Boolean) {
        interactionOverlayOpen = open
        if (open) talk.release()
        selectTarget?.isPressed = false
        selectTarget = null
        heldKeys.clear()
        revealKey = null
        if (open) chromeHideJob?.cancel() else scheduleChromeHide()
    }

    /** Remote and system Back dismiss all visible playback controls before leaving. */
    fun dismissPlaybackOsd(): Boolean {
        if (request.httpsLiveRequestId != null || automaticConnectionActive) return false
        // A pending live connection has no picture to keep watching behind the controls.
        if (liveConnectionPreparing && player == null) return false
        if (closed || pictureInPictureActive || !chromeVisible || setupRecoveryVisible) return false
        chromeHideJob?.cancel()
        chromeHideJob = null
        selectTarget?.isPressed = false
        selectTarget = null
        heldKeys.clear()
        revealKey = null
        moreExpanded = false
        updateMoreControlsVisibility()
        hideChrome(force = true)
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (closed) return true
        val key = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val up = event.action == KeyEvent.ACTION_UP
        if (down) {
            heldKeys.add(key)
            chromeHideJob?.cancel()
        } else if (up) {
            heldKeys.remove(key)
        }
        // Consume the entire press that reveals chrome, including repeats and its key-up.
        if (revealKey == key) {
            if (up) {
                revealKey = null
                scheduleChromeHide()
            }
            return true
        }
        if (key == KeyEvent.KEYCODE_BACK) {
            // NativeRootLayout consumes the matching key-up after dispatching Back down.
            heldKeys.remove(key)
            if (down && event.repeatCount == 0 && !event.isCanceled && !dismissPlaybackOsd()) onClose()
            return true
        }
        if (key in playbackMediaKeys) {
            if (down && event.repeatCount == 0) {
                when (key) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> togglePlayback()
                    KeyEvent.KEYCODE_MEDIA_PLAY -> player?.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> player?.pause()
                    KeyEvent.KEYCODE_MEDIA_REWIND -> seekBy(-10_000L)
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> seekBy(10_000L)
                }
            }
            if (up) scheduleChromeHide()
            return true
        }
        val select = key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER ||
            key == KeyEvent.KEYCODE_NUMPAD_ENTER
        val directional = key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT ||
            key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN
        val chromeActuallyVisible = topPanel.isVisible &&
            (request.compatibilityTest || bottomPanel.isVisible)
        val liveControlsNeedFocus = request.kind == PlaybackKind.LIVE &&
            !request.compatibilityTest && !interactionOverlayOpen && isFocused
        if (down && (select || directional) && !pictureInPictureActive &&
            (!chromeVisible || !chromeActuallyVisible || liveControlsNeedFocus)
        ) {
            revealKey = key
            showChrome(requestFocus = true)
            return true
        }
        if (select && findFocus() === talkButton && talkButton.isShown) {
            if (down && event.repeatCount == 0 && !event.isCanceled) talk.press()
            if (up || event.isCanceled) { talk.release(); scheduleChromeHide() }
            return true
        }
        if (select) {
            if (down && event.repeatCount == 0) {
                selectTarget = findFocus()?.takeIf { it.isClickable && it.isEnabled && it.isShown }
                selectTarget?.isPressed = true
            } else if (up) {
                val target = selectTarget
                selectTarget = null
                target?.isPressed = false
                // A refreshed action row cannot redirect a held Select to a different action.
                if (!event.isCanceled && target != null && target === findFocus() &&
                    target.isAttachedToWindow && target.isShown && target.isEnabled && !interactionOverlayOpen
                ) target.performClick()
                scheduleChromeHide()
            }
            return true
        }
        val handled = super.dispatchKeyEvent(event)
        if (up) scheduleChromeHide()
        return handled
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            talk.release()
            selectTarget?.isPressed = false
            selectTarget = null
            heldKeys.clear()
            revealKey = null
            chromeHideJob?.cancel()
        } else {
            scheduleChromeHide()
        }
    }

    private fun controlButton(
        label: String,
        iconRes: Int?,
        accessibilityLabel: String,
        emphasized: Boolean = false,
        action: () -> Unit,
    ): TextView = TextView(activity).apply {
        text = if (iconRes == null) label else ""
        textSize = 13f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        isFocusable = true
        isClickable = true
        contentDescription = accessibilityLabel
        background = activity.nativeFlatOverlayFocusableBackground()
        if (emphasized) setTypeface(typeface, android.graphics.Typeface.BOLD)
        iconRes?.let { resource ->
            setCompoundDrawablesRelativeWithIntrinsicBounds(resource, 0, 0, 0)
            compoundDrawablePadding = 0
            compoundDrawablesRelative.forEach { drawable -> drawable?.setTint(Color.WHITE) }
        }
        setPadding(activity.dp(8), activity.dp(5), activity.dp(8), activity.dp(5))
        layoutParams = LinearLayout.LayoutParams(
            if (iconRes == null) LayoutParams.WRAP_CONTENT else activity.dp(42),
            activity.dp(40),
        ).apply {
            marginStart = activity.dp(2)
            marginEnd = activity.dp(2)
        }
        onFocusChangeListener = OnFocusChangeListener { _, focused ->
            applyNativeFocusMotion(focused, scale = 1.05f)
            if (focused) {
                controlHint.text = contentDescription
            } else if (controlHint.text == contentDescription) {
                controlHint.text = ""
            }
        }
        setOnClickListener { action() }
    }

    private fun nativePlaybackControlIcon(key: String): Int? = when (key) {
        "video-stream" -> R.drawable.ic_settings
        "history-camera" -> R.drawable.ic_videocam
        "previous" -> R.drawable.ic_chevron_left
        "next" -> R.drawable.ic_chevron_right
        "next-activity" -> R.drawable.ic_forward
        "return-live" -> R.drawable.ic_videocam
        "rewind" -> R.drawable.ic_replay
        "reviewed" -> R.drawable.ic_mark_reviewed
        "save" -> R.drawable.ic_save_recording
        "stretch" -> R.drawable.ic_stretch
        "recording" -> R.drawable.ic_videocam
        "snapshot" -> R.drawable.ic_snapshot
        else -> null
    }

    private fun toggleMoreControls() {
        moreExpanded = !moreExpanded
        updateMoreControlsVisibility()
        if (moreExpanded) {
            val target = (0 until moreControls.childCount)
                .map(moreControls::getChildAt)
                .firstOrNull { it.isEnabled && it.isFocusable }
            target?.requestFocus()
        } else {
            moreButton.requestFocus()
        }
        showChrome(requestFocus = false)
    }

    private fun updateMoreControlsVisibility() {
        moreScroller.visibility = if (moreExpanded && moreControls.isNotEmpty()) View.VISIBLE else View.GONE
        moreButton.isSelected = moreExpanded
    }

    private fun showChrome(requestFocus: Boolean) {
        if (pictureInPictureActive) return
        chromeVisible = true
        topPanel.visibility = View.VISIBLE
        bottomPanel.visibility = if (request.compatibilityTest) View.GONE else View.VISIBLE
        val focused = findFocus()
        if (
            !request.compatibilityTest &&
            !interactionOverlayOpen &&
            (requestFocus || focused == null || focused === this || !bottomPanel.isAncestorOf(focused))
        ) {
            if (setupRecoveryVisible) focusRecovery() else focusPlaybackControls()
        }
        scheduleChromeHide()
    }

    private fun focusPlaybackControls() {
        if (playPause.isEnabled) playPause.requestFocus() else mainControlRow.firstEnabledFocusableChild()?.requestFocus()
    }

    private fun hideChrome(force: Boolean = false) {
        if (!force && !canHideChrome()) return
        chromeVisible = false
        topPanel.visibility = View.GONE
        bottomPanel.visibility = View.GONE
        requestFocus()
    }

    private fun scheduleChromeHide() {
        chromeHideJob?.cancel()
        chromeHideJob = null
        if (!canHideChrome()) return
        chromeHideJob = activity.lifecycleScope.launch {
            delay(4_500)
            hideChrome()
        }
    }

    private fun canHideChrome(): Boolean = !closed && !request.compatibilityTest &&
        liveStartupCover?.isVisible != true &&
        !pictureInPictureActive && !interactionOverlayOpen && !moreExpanded && !setupRecoveryVisible &&
        heldKeys.isEmpty() && revealKey == null && selectTarget == null && !feedbackPending &&
        hasWindowFocus() && (player?.isPlaying == true || (rtcPlayer?.isPaused == false && webRtcReception.renderedFrames > 0))

    private fun beginAwakePlayback() {
        if (closed) return
        awakeSessionActive = true
        screenAwake.awaitPlayer(awakeStream)
    }

    private fun endAwakePlayback() {
        awakeSessionActive = false
        screenAwake.stopStream(awakeStream)
    }

    private fun startDirectPlayback() {
        beginAwakePlayback()
        retry.visibility = View.GONE
        status.setText(R.string.native_playback_loading)
        runCatching {
            when (request.kind) {
                PlaybackKind.LIVE -> {
                    val livePlayer = livePlayerFactory.create(activity, false)
                    directLivePlayer = livePlayer
                    player = livePlayer.player
                    livePlayer.prepare(
                        request.uri,
                        LivePlaybackOptions(forceRtpTcp = preferRtpTcp, videoOnly = false),
                    )
                    livePlayer.player
                }
                PlaybackKind.RECORDED -> recordedPlayerFactory(
                    activity,
                    recordedClient(),
                    false,
                ).apply {
                    player = this
                    val item = MediaItem.Builder().setUri(request.uri).apply {
                        val path = request.uri.substringBefore('?').lowercase()
                        when {
                            path.endsWith(".m3u8") -> setMimeType("application/x-mpegURL")
                            path.endsWith(".mp4") -> setMimeType("video/mp4")
                        }
                    }.build()
                    setMediaItem(item)
                    if (recordedPositionMillis > 0L) seekTo(recordedPositionMillis)
                    prepare()
                }
            }
        }.onSuccess(::attachPlayer).onFailure {
            endAwakePlayback()
            releaseDirectPlayback()
            status.setText(R.string.native_playback_start_failed)
            if (birdseye) {
                retry.visibility = View.VISIBLE
                showChrome(requestFocus = false)
            }
        }
    }

    private fun stopHttpsPlayback(): Boolean {
        httpsPipCheck = null
        endAwakePlayback()
        val backend = httpsBackend ?: return true
        httpsBackend = null
        return backend.close()
    }

    private fun closeHttpPictureInPicture() {
        if (request.httpsLiveRequestId != null && pictureInPictureActive && activity.isInPictureInPictureMode) {
            // Do not leave the next screen, camera names or recovery actions in a pinned window.
            activity.finish()
        }
    }

    private fun showHttpsFailure(reason: app.opah.tv.playback.HttpsLiveFailure) {
        playingLiveStreamName = null
        closeHttpPictureInPicture()
        endAwakePlayback()
        if (reason == app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED) {
            title.setText(R.string.native_https_title)
            playerView.visibility = View.INVISIBLE
        }
        recoverySizeOnly = reason == app.opah.tv.playback.HttpsLiveFailure.VIDEO_SIZE
        status.setText(when (reason) {
            app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED -> R.string.native_live_access_changed
            app.opah.tv.playback.HttpsLiveFailure.LOCAL_UNAVAILABLE -> R.string.native_local_live_unavailable
            app.opah.tv.playback.HttpsLiveFailure.VIDEO_SIZE -> R.string.native_live_video_size_unsupported
            app.opah.tv.playback.HttpsLiveFailure.TIMEOUT -> R.string.native_https_timeout
            app.opah.tv.playback.HttpsLiveFailure.UNAVAILABLE -> R.string.native_https_unavailable
            app.opah.tv.playback.HttpsLiveFailure.CLEANUP_FAILED -> R.string.native_https_cleanup_failed
            app.opah.tv.playback.HttpsLiveFailure.BUSY -> R.string.native_https_busy
            app.opah.tv.playback.HttpsLiveFailure.FAILED -> R.string.native_https_failed
        })
        showSetupRecovery(true, reason == app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED ||
            reason == app.opah.tv.playback.HttpsLiveFailure.LOCAL_UNAVAILABLE ||
            reason == app.opah.tv.playback.HttpsLiveFailure.CLEANUP_FAILED)
    }

    private fun startHttpsPlayback() {
        liveJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // A PiP transition pauses the host. Only retain an existing, explicitly pinned
                // session across that pause. Ordinary pauses and every stop still tear it down.
                activity.lifecycle.currentStateFlow.map { state ->
                    state == Lifecycle.State.RESUMED ||
                        state == Lifecycle.State.STARTED && pictureInPictureActive && httpsBackend != null
                }.distinctUntilChanged().collectLatest { visible ->
                    if (visible && !closed) runHttpsPlayback()
                }
            }
        }
    }

    private suspend fun runHttpsPlayback() {
        beginAwakePlayback()
        showSetupRecovery(false)
        recoverySizeOnly = false
        if (request.kind != PlaybackKind.LIVE || request.compatibilityTest || request.liveCompatibilityRequestId != null) {
            showHttpsFailure(app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED)
            return
        }
        status.setText(R.string.native_https_connecting)
        val live = try { prepareHttpLive(request) }
        catch (cancelled: CancellationException) { endAwakePlayback(); throw cancelled }
        catch (_: app.opah.tv.playback.LocalLiveUnavailableException) {
            showHttpsFailure(app.opah.tv.playback.HttpsLiveFailure.LOCAL_UNAVAILABLE)
            return
        }
        catch (_: Exception) { null }
        if (closed) { live?.close(); return }
        if (live == null || !live.isAuthorized()) {
            live?.close()
            showHttpsFailure(app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED)
            return
        }
        try {
            title.text = request.title
            val target = PlayerViewMedia3VideoOutputTarget(playerView, ::attachPlayer) { if (player === it) detachPlayer() }
            val attempt = app.opah.tv.playback.compatibility.PlaybackAttemptId(
                app.opah.tv.playback.compatibility.PlaybackSessionId("https-${java.util.UUID.randomUUID()}"), 1)
            val lease = app.opah.tv.playback.media3.awaitExclusiveVideoOutput(
                app.opah.tv.playback.media3.ProcessMedia3VideoOutputRegistry.instance, target, attempt,
                { !closed && live.isAuthorized() }, elapsedMillis = SystemClock::elapsedRealtime)
            if (lease == null) {
                showHttpsFailure(if (live.isAuthorized()) app.opah.tv.playback.HttpsLiveFailure.BUSY else app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED)
                return
            }
            if (request.receiveOnlyWebRtc) {
                var receiver: ReceiveOnlyWebRtcPlayer? = null
                var clean: Boolean
                val result = try {
                    val active = ReceiveOnlyWebRtcPlayer(activity, live, live.clientFor(application.container.httpClient))
                    receiver = active
                    rtcPlayer = active
                    webRtcReception = WebRtcReception()
                    playerView.visibility = View.GONE
                    active.picture.resizeMode = playerView.resizeMode
                    active.picture.tag = "playback:rtc-video"
                    addView(active.picture, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
                    var lastFrameAt = SystemClock.elapsedRealtime()
                    active.run(muted) { info ->
                        if (info.renderedFrames != webRtcReception.renderedFrames) lastFrameAt = SystemClock.elapsedRealtime()
                        val first = webRtcReception.renderedFrames == 0L && info.renderedFrames > 0L
                        webRtcReception = info
                        screenAwake.externalVideo(awakeStream, when {
                            active.isPaused -> PlaybackAwakeState.INACTIVE
                            info.renderedFrames > 0 && SystemClock.elapsedRealtime() - lastFrameAt < 2_000 -> PlaybackAwakeState.PLAYING_VIDEO
                            else -> PlaybackAwakeState.CONNECTING
                        })
                        if (first) {
                            if (!closed && live.isAuthorized()) playingLiveStreamName = request.liveStreamName
                            talk.attach(live, live.clientFor(application.container.httpClient))
                            status.text = status.context.getString(R.string.tv_low_delay_live_video)
                            updatePlayPauseControl(true)
                            scheduleChromeHide()
                        }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { HttpsLiveFailure.UNAVAILABLE }
                catch (_: LinkageError) { HttpsLiveFailure.UNAVAILABLE }
                finally {
                    talk.detach()
                    clean = lease.finish { receiver?.close() ?: true }
                    receiver?.let { removeView(it.picture) }
                    rtcPlayer = null
                    playingLiveStreamName = null
                }
                if (!closed) {
                    when {
                        !clean -> showHttpsFailure(HttpsLiveFailure.CLEANUP_FAILED)
                        result == HttpsLiveFailure.ACCESS_CHANGED || !live.isAuthorized() -> showHttpsFailure(HttpsLiveFailure.ACCESS_CHANGED)
                        else -> onWebRtcFallback(requireNotNull(request.httpsLiveRequestId))
                    }
                }
                return
            }
            val backend = try { httpsPlayerFactory(live, lease) } catch (_: Exception) {
                lease.finish { false }
                showHttpsFailure(app.opah.tv.playback.HttpsLiveFailure.CLEANUP_FAILED)
                return
            }
            httpsBackend = backend
            var firstFrame = false
            var failure: app.opah.tv.playback.HttpsLiveFailure? = null
            val frames = java.util.concurrent.atomic.AtomicLong()
            backend.player.setVideoFrameMetadataListener { _, _, _, _ -> frames.incrementAndGet() }
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    if (closed || httpsBackend !== backend || !live.isAuthorized()) return
                    firstFrame = true
                    playingLiveStreamName = request.liveStreamName
                    updateLivePipButton(backend.player.isPlaying)
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (httpsBackend === backend) updateLivePipButton(firstFrame && isPlaying)
                }
                override fun onPlayerError(error: PlaybackException) {
                    failure = when {
                        !live.isAuthorized() || app.opah.tv.playback.liveFailureStatus(error) in setOf("HTTP 401", "HTTP 403") -> app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED
                        DefaultMedia3PlaybackFailureClassifier.classify(error).category == FailureCategory.UNSUPPORTED_VIDEO_SIZE -> app.opah.tv.playback.HttpsLiveFailure.VIDEO_SIZE
                        else -> app.opah.tv.playback.HttpsLiveFailure.UNAVAILABLE
                    }
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) failure = app.opah.tv.playback.HttpsLiveFailure.UNAVAILABLE
                }
            }
            try {
                backend.player.addListener(listener)
                kotlinx.coroutines.coroutineScope {
                    val scopeCheck = Mutex()
                    suspend fun refreshScope(): Boolean = scopeCheck.withLock {
                        live.isAuthorized() && live.refreshAuthorization() && live.isAuthorized()
                    }
                    var transition: Job? = null
                    httpsPipCheck = check@{ entering ->
                        if (transition?.isActive == true || closed || httpsBackend !== backend) return@check
                        transition = launch {
                            if (!refreshScope()) {
                                failure = app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED
                                playerView.visibility = View.INVISIBLE
                                live.close()
                                return@launch
                            }
                            if (closed || httpsBackend !== backend || failure != null) return@launch
                            if (!entering) {
                                playerView.visibility = View.VISIBLE
                                backend.player.volume = if (muted) 0f else 1f
                            } else if (pictureInPictureReady && backend.player.isPlaying &&
                                activity.lifecycle.currentState == Lifecycle.State.RESUMED && !interactionOverlayOpen) {
                                requestPictureInPicture()
                            }
                        }
                    }
                    val refresh = launch {
                        while (true) { delay(30_000L); if (!refreshScope()) { failure = app.opah.tv.playback.HttpsLiveFailure.ACCESS_CHANGED; break } }
                    }
                    try {
                        val result = app.opah.tv.playback.runAuthorizedLiveSession(
                            authorized = { !closed && live.isAuthorized() },
                            start = { backend.prepare(live.uri, LivePlaybackOptions(videoOnly = request.compatibilityTestVideoOnly)) },
                            firstFrame = { firstFrame }, failure = { failure },
                            close = { if (!stopHttpsPlayback()) failure = app.opah.tv.playback.HttpsLiveFailure.CLEANUP_FAILED },
                            progress = frames::get, wantsPlayback = { backend.player.playWhenReady }, elapsedMillis = SystemClock::elapsedRealtime)
                        if (!closed) showHttpsFailure(if (failure == app.opah.tv.playback.HttpsLiveFailure.CLEANUP_FAILED) requireNotNull(failure)
                            else result ?: failure ?: app.opah.tv.playback.HttpsLiveFailure.FAILED)
                    } finally { refresh.cancel(); transition?.cancel() }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (!closed) showHttpsFailure(app.opah.tv.playback.HttpsLiveFailure.FAILED) }
            finally {
                backend.player.removeListener(listener)
                stopHttpsPlayback()
                detachPlayer()
            }
        } finally { endAwakePlayback(); live.close() }
    }

    private fun updateLivePipButton(ready: Boolean) {
        pictureInPictureReady = ready && allowPictureInPicture && !closed && !setupRecoveryVisible
        pictureInPicture.isEnabled = pictureInPictureReady
        pictureInPicture.alpha = if (pictureInPictureReady) 1f else 0.45f
    }

    private fun startDocumentationPlayback() {
        status.text = request.detail ?: if (request.kind == PlaybackKind.LIVE) "Live" else "Recording"
        status.isVisible = status.text.isNotEmpty()
        if (request.kind == PlaybackKind.LIVE) {
            pictureInPictureReady = true
            pictureInPicture.isEnabled = true
            pictureInPicture.alpha = 1f
        } else {
            updateDocumentationProgress()
        }
        updatePlayPauseControl(true)
    }

    private fun startCompatibilityPlayback(rawRequestId: String) {
        liveJob = activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                beginAwakePlayback()
                compatibilityTestExitScheduled = false
                showSetupRecovery(false)
                retry.visibility = View.GONE
                val cover = liveStartupCover
                cover?.isVisible = true
                playPause.isEnabled = cover == null
                status.isVisible = true
                status.text = if (request.compatibilityTest) {
                    "Checking camera compatibility automatically"
                } else {
                    activity.getString(R.string.native_playback_loading)
                }
                val target = PlayerViewMedia3VideoOutputTarget(
                    playerView = playerView,
                    onAttached = { attached -> attachPlayer(attached) },
                    onDetached = { detached ->
                        if (player === detached) {
                            cover?.isVisible = true
                            playPause.isEnabled = cover == null
                            detachPlayer()
                        }
                    },
                )
                liveConnectionPreparing = true
                val session = try {
                    openLiveSession(
                        SingleLivePlaybackRequestId(rawRequestId),
                        target,
                        request.compatibilityTestVideoOnly,
                    )
                } catch (cancelled: CancellationException) {
                    endAwakePlayback()
                    liveConnectionPreparing = false
                    throw cancelled
                } catch (_: Exception) {
                    endAwakePlayback()
                    liveConnectionPreparing = false
                    status.setText(R.string.native_live_start_failed)
                    return@repeatOnLifecycle
                }
                try {
                    var automaticRecoveryUsed = false
                    var displayedFailures = emptyList<PlaybackDiagnosticRow>()
                    session.snapshots.collect { snapshot ->
                        val state = snapshot.state
                        if (state is PlaybackCompatibilityState.Finished) liveConnectionPreparing = false
                        automaticConnectionActive = when (state) {
                            is PlaybackCompatibilityState.Attempting -> state.attempt.candidate.alternativeConnection
                            is PlaybackCompatibilityState.UnpersistedLive -> state.attempt.candidate.alternativeConnection
                            is PlaybackCompatibilityState.Releasing -> state.attempt.candidate.alternativeConnection
                            else -> false
                        }
                        automaticRecoveryUsed = automaticRecoveryUsed || automaticConnectionActive
                        val result = (state as? PlaybackCompatibilityState.Finished)?.result
                        val denied = result?.let(::nativePlaybackAccessDenied) == true
                        if (denied) {
                            displayedFailures = emptyList()
                            onPlaybackDiagnostics(emptyList())
                        } else {
                            val failures = snapshot.recentFailures.mapNotNull { item ->
                                if (item.candidate.alternativeConnection || item.failure.stopsFallback) return@mapNotNull null
                                val stream = session.streamName(item.candidate) ?: return@mapNotNull null
                                PlaybackDiagnosticRow(item.attemptId.ordinal, stream, playbackDiagnosticReason(item.failure))
                            }
                            if (failures != displayedFailures) {
                                displayedFailures = failures
                                onPlaybackDiagnostics(failures)
                            }
                        }
                        val cleanupPending = snapshot.cleanupHandedOff ||
                            result?.let(::nativePlaybackTerminalCause) == PlaybackTerminalCause.AttemptReleaseFailed
                        terminalRtspSession = session.takeIf {
                            result?.let(::nativePlaybackTerminalCause) != null && !denied && !cleanupPending
                        }
                        pictureInPicture.visibility = if (allowPictureInPicture && request.kind == PlaybackKind.LIVE &&
                            !automaticConnectionActive) View.VISIBLE else View.GONE
                        if (automaticConnectionActive) { pictureInPictureReady = false; pictureInPicture.isEnabled = false }
                        val verified = nativeVerifiedLiveAttempt(snapshot)?.takeIf { target.isAttachedTo(it.id) }
                        playingLiveStreamName = verified?.let { session.streamName(it.candidate) }
                        val videoReady = cover != null && verified != null
                        liveDowngradeNotice = if (videoReady) session.downgradeNotice(snapshot) else null
                        if (cover != null) {
                            val revealing = cover.isVisible && videoReady
                            cover.isVisible = !videoReady
                            playPause.isEnabled = videoReady
                            updateLivePipButton(videoReady && !automaticConnectionActive && player?.playbackState == Player.STATE_READY)
                            if (revealing) scheduleChromeHide()
                        }
                        val recovering = cover != null && !videoReady && nativeLiveIsRetrying(state)
                        val message = when {
                            cover == null || result != null -> compatibilityStatusText(session, snapshot, cleanupPending)
                            videoReady -> liveDowngradeNotice?.message(muted).orEmpty()
                            recovering -> activity.getString(R.string.native_live_retrying)
                            else -> activity.getString(R.string.native_playback_loading)
                        }
                        if (!TextUtils.equals(status.text, message)) {
                            status.text = message
                            if (recovering) showChrome(requestFocus = false)
                        }
                        status.isVisible = message.isNotEmpty()
                        if (result != null && result !is PlaybackResult.VerifiedLive && result !is PlaybackResult.UnpersistedLive) {
                            endAwakePlayback()
                        }
                        recoverySizeOnly = result?.let(::nativePlaybackSizeRejected) == true
                        showSetupRecovery(
                            denied || result?.let(::nativePlaybackTerminalCause) != null ||
                                (automaticRecoveryUsed && result != null && result !is PlaybackResult.Cancelled),
                            backOnly = denied || cleanupPending,
                        )
                        if (request.compatibilityTest) {
                            nativeCompatibilityTestStatus(request.title, state)?.let(onCompatibilityTestStatus)
                        }
                        if (
                            request.compatibilityTest &&
                            nativeCompatibilityTestComplete(state) &&
                            !compatibilityTestExitScheduled
                        ) {
                            compatibilityTestExitScheduled = true
                            delay(COMPATIBILITY_TEST_RESULT_DISPLAY_MILLIS)
                            onClose()
                        }
                    }
                } finally {
                    endAwakePlayback()
                    liveConnectionPreparing = false
                    terminalRtspSession = null
                    withContext(NonCancellable) { session.close() }
                    detachPlayer()
                }
            }
        }
    }

    private fun compatibilityStatusText(
        session: SingleLivePlaybackSession,
        snapshot: PlaybackCompatibilitySessionSnapshot,
        cleanupPending: Boolean,
    ): String = when (val state = snapshot.state) {
        is PlaybackCompatibilityState.Attempting -> if (automaticConnectionActive) "Trying another connection" else "Trying a playback option"
        is PlaybackCompatibilityState.Recovering -> "Trying the next playback option"
        is PlaybackCompatibilityState.Verified,
        is PlaybackCompatibilityState.UnpersistedLive,
        is PlaybackCompatibilityState.Persisting,
        -> session.downgradeNotice(snapshot)?.message(muted) ?: "Live"
        is PlaybackCompatibilityState.Finished -> when (state.result) {
            is PlaybackResult.VerifiedLive,
            is PlaybackResult.UnpersistedLive,
            -> if (request.compatibilityTest) "Playing with a verified camera setting" else ""
            is PlaybackResult.Cancelled -> if (request.compatibilityTest) "Compatibility check stopped" else ""
            else -> {
                val missingSetup = nativePlaybackMissingSetup(state.result)
                when {
                    nativePlaybackAccessDenied(state.result) -> activity.getString(R.string.native_live_access_changed)
                    cleanupPending -> activity.getString(R.string.playback_diagnostic_release_failed)
                    missingSetup != null -> activity.getString(nativeMissingSetupMessage(missingSetup))
                    nativePlaybackSizeRejected(state.result) -> activity.getString(R.string.native_live_video_size_unsupported)
                    request.compatibilityTest -> "No reliable playback choice was found"
                    else -> activity.getString(R.string.native_playback_failed)
                }
            }
        }
        is PlaybackCompatibilityState.Idle -> "Preparing compatibility check"
        is PlaybackCompatibilityState.Releasing,
        is PlaybackCompatibilityState.ReleasedAwaitingPersistence,
        -> "Saving the camera setting"
        is PlaybackCompatibilityState.PresentingSnapshot -> "Confirming video output"
    }

    private fun attachPlayer(attached: ExoPlayer) {
        if (player !== attached) {
            if (!coordinatorOwned) player?.release()
            player = attached
        }
        playerView.player = attached
        attached.volume = if (muted) 0f else 1f
        attached.playWhenReady = if (request.kind == PlaybackKind.RECORDED) recordedPlayWhenReady else true
        attached.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (closed || player !== attached) return
                updatePlayPauseControl(attached.isPlaying)
                when (playbackState) {
                    Player.STATE_IDLE -> Unit
                    Player.STATE_BUFFERING -> if (liveStartupCover == null) status.setText(R.string.native_playback_loading)
                    Player.STATE_READY -> if (!request.compatibilityTest && liveStartupCover == null) {
                        status.text = request.detail ?: if (request.kind == PlaybackKind.LIVE) "Live" else "Recording"
                        if (request.kind == PlaybackKind.LIVE && request.httpsLiveRequestId == null) {
                            pictureInPictureReady = !automaticConnectionActive
                            pictureInPicture.isEnabled = !automaticConnectionActive
                            pictureInPicture.alpha = 1f
                        }
                    }
                    Player.STATE_ENDED -> {
                        if (!coordinatorOwned) endAwakePlayback()
                        status.setText(R.string.native_playback_finished)
                        showChrome(requestFocus = false)
                        if (!playbackEndedReported) {
                            playbackEndedReported = true
                            onPlaybackEnded()
                        }
                    }
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (closed || player !== attached) return
                updatePlayPauseControl(isPlaying)
                if (isPlaying) {
                    if (!birdseye || chromeHideJob?.isActive != true) scheduleChromeHide()
                } else if (!birdseye) {
                    showChrome(requestFocus = false)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (closed || player !== attached) return
                if (!coordinatorOwned) endAwakePlayback()
                // The coordinator owns live failure/recovery text after its bounded ladder.
                val failure = DefaultMedia3PlaybackFailureClassifier.classify(error)
                if (!coordinatorOwned) status.setText(when {
                    failure.diagnosticCode.isMissingRtspSetup -> nativeMissingSetupMessage(failure.diagnosticCode)
                    failure.category == FailureCategory.UNSUPPORTED_VIDEO_SIZE -> R.string.native_live_video_size_unsupported
                    else -> R.string.native_playback_failed
                })
                retry.visibility = if (coordinatorOwned) View.GONE else View.VISIBLE
                showChrome(requestFocus = false)
            }
        })
        if (awakeSessionActive) screenAwake.bindPlayer(awakeStream, attached)
        startProgressUpdates(attached)
    }

    private fun detachPlayer() {
        playingLiveStreamName = null
        liveDowngradeNotice = null
        if (awakeSessionActive) screenAwake.awaitPlayer(awakeStream) else screenAwake.stopStream(awakeStream)
        timelineRange = NativeTimelineRange()
        progressJob?.cancel()
        progressJob = null
        playerView.player = null
        player = null
        pictureInPictureReady = false
        pictureInPicture.isEnabled = false
        pictureInPicture.alpha = 0.45f
    }

    private fun releaseDirectPlayback() {
        endAwakePlayback()
        val active = player
        if (request.kind == PlaybackKind.RECORDED && active != null) {
            recordedPositionMillis = active.currentPosition.coerceAtLeast(0L)
            recordedPlayWhenReady = active.playWhenReady
        }
        val live = directLivePlayer
        directLivePlayer = null
        detachPlayer()
        if (live != null) live.release() else active?.release()
        lastWatchSampleElapsedRealtime = null
    }

    private fun seekBy(offsetMillis: Long) {
        if (request.kind != PlaybackKind.RECORDED) return
        if (documentationPlayback) {
            documentationPositionMillis = boundedSeekPosition(
                documentationPositionMillis,
                documentationDurationMillis,
                offsetMillis,
            )
            updateDocumentationProgress()
            return
        }
        val active = player ?: return
        val duration = active.duration.takeIf { it > 0L }
        if (!active.isCurrentMediaItemSeekable || duration == null) {
            status.setText(R.string.native_playback_seek_unavailable)
            showChrome(requestFocus = false)
            return
        }
        active.seekTo(boundedSeekPosition(active.currentPosition, duration, offsetMillis))
        updateProgress(active)
    }

    private fun updateDocumentationProgress() {
        timelineRange = NativeTimelineRange(documentationPositionMillis, documentationDurationMillis, seekable = true)
        progress.text = activity.getString(
            R.string.native_playback_progress,
            playbackTime(documentationPositionMillis),
            playbackTime(documentationDurationMillis),
        )
        timeline.progress = (
            documentationPositionMillis.toDouble() / documentationDurationMillis.toDouble() * timeline.max
            ).toInt().coerceIn(0, timeline.max)
        progressStrip.contentDescription =
            "Playback timeline, ${progress.text}, use left and right to seek 10 seconds"
    }

    private fun startProgressUpdates(active: ExoPlayer) {
        progressJob?.cancel()
        if (request.kind != PlaybackKind.RECORDED) return
        progressJob = activity.lifecycleScope.launch {
            while (player === active) {
                updateProgress(active)
                delay(500)
            }
        }
    }

    fun pauseHistory(): Double? {
        val clock = request.historyClock ?: return null
        val active = player ?: return null
        active.pause()
        showChrome(requestFocus = false)
        return clock.timestamp(active.currentPosition)
    }

    internal var historyTracking: NativeHistoryTracking? = null
        private set

    fun isPausedAt(timestamp: Double): Boolean {
        val clock = request.historyClock ?: return false
        val active = player ?: return false
        return !closed && !active.playWhenReady && active.playbackState == Player.STATE_READY &&
            Math.round(clock.timestamp(active.currentPosition) * 1000) == Math.round(timestamp * 1000)
    }

    suspend fun settledHistoryFrame(): Double? {
        val active = player ?: return null
        val clock = request.historyClock ?: return null
        var previous = -1L
        repeat(30) {
            if (closed || player !== active || active.playWhenReady) return null
            val position = active.currentPosition
            if (active.playbackState == Player.STATE_READY) {
                if (position == previous) return clock.timestamp(position)
                previous = position
            } else previous = -1L
            kotlinx.coroutines.delay(50)
        }
        return null
    }

    fun clearHistoryTracking() {
        historyTracking?.let(::removeView)
        historyTracking = null
    }

    fun showHistoryTracking(data: app.opah.tv.data.HistoryTracking) {
        val clock = request.historyClock ?: return
        if (closed || request.cameraName != data.camera) return
        clearHistoryTracking()
        val layer = NativeHistoryTracking(activity, playerView, clock, data)
        historyTracking = layer
        addView(layer, indexOfChild(playerView) + 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun seekHistoryObservation(timestamp: Double): Boolean {
        val clock = request.historyClock ?: return false
        val active = player ?: return false
        val target = HistoryClock.create(clock.segments, clock.mediaStart, clock.mediaEnd, timestamp) ?: return false
        active.pause()
        active.seekTo(target.initialPositionMillis)
        historyTracking?.invalidate()
        return true
    }

    private fun updateProgress(active: Player) {
        historyTracking?.invalidate()
        recordAutomaticReviewWatch(active)
        val position = active.currentPosition.coerceAtLeast(0L)
        request.historyClock?.let {
            val moment = app.opah.tv.ui.historyMomentLabel(it.timestamp(position))
            title.text = title.context.getString(R.string.recording_title_moment, request.title, moment)
        }
        val duration = active.duration.takeIf { it > 0 }
        val seekable = active.isCurrentMediaItemSeekable && duration != null
        timelineRange = NativeTimelineRange(position, duration, seekable)
        progressStrip.isEnabled = seekable
        progressStrip.alpha = if (seekable) 1f else 0.55f
        progress.text = if (duration != null) {
            "${playbackTime(position)} / ${playbackTime(duration)}"
        } else {
            playbackTime(position)
        }
        timeline.progress = if (duration != null) {
            ((position.toDouble() / duration.toDouble()) * timeline.max)
                .toInt()
                .coerceIn(0, timeline.max)
        } else {
            0
        }
        progressStrip.contentDescription = if (duration != null) {
            "Playback timeline, ${playbackTime(position)} of ${playbackTime(duration)}, " +
                if (seekable) "use left and right to seek 10 seconds" else "loading"
        } else {
            "Playback timeline loading"
        }
    }

    private fun recordAutomaticReviewWatch(active: Player) {
        val now = SystemClock.elapsedRealtime()
        if (active.isPlaying && active.playbackState == Player.STATE_READY) {
            lastWatchSampleElapsedRealtime?.let { previous ->
                watchedPlaybackMillis += (now - previous).coerceIn(0L, 1_000L)
            }
            lastWatchSampleElapsedRealtime = now
        } else {
            lastWatchSampleElapsedRealtime = null
        }
        val duration = active.duration.takeIf { it > 0L }
        if (
            !automaticReviewThresholdReported &&
            request.activityItemId != null &&
            watchedEnoughForAutomaticReview(watchedPlaybackMillis, duration)
        ) {
            automaticReviewThresholdReported = true
            onAutomaticReviewWatchThresholdReached()
        }
    }

    private fun playbackTime(milliseconds: Long): String {
        val totalSeconds = (milliseconds / 1_000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    private fun retryPlayback() {
        if (closed || coordinatorOwned || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        screenAwake.explicitAction()
        releaseDirectPlayback()
        recordedPositionMillis = request.historyClock?.initialPositionMillis ?: 0L
        recordedPlayWhenReady = true
        playbackEndedReported = false
        startDirectPlayback()
    }

    private fun togglePlayback() {
        if (liveStartupCover?.isVisible == true) return
        rtcPlayer?.let { active ->
            talk.release()
            active.setPaused(!active.isPaused)
            updatePlayPauseControl(!active.isPaused)
            if (active.isPaused) showChrome(requestFocus = false) else scheduleChromeHide()
            return
        }
        val active = player ?: return
        if (active.isPlaying) {
            active.pause()
        } else {
            screenAwake.explicitAction()
            beginAwakePlayback()
            if (active.playbackState == Player.STATE_ENDED) active.seekTo(0L)
            active.play()
            if (awakeSessionActive) screenAwake.bindPlayer(awakeStream, active)
        }
        updatePlayPauseControl(active.isPlaying)
        if (active.isPlaying) scheduleChromeHide() else showChrome(requestFocus = false)
    }

    private fun toggleAudio() {
        muted = !muted
        rtcPlayer?.setAudio(!muted)
        player?.volume = if (muted) 0f else 1f
        liveDowngradeNotice?.let { notice ->
            val message = notice.message(muted).orEmpty()
            status.text = message
            status.isVisible = message.isNotEmpty()
        }
        updateControlContent(
            view = audio,
            label = if (muted) "Muted" else "Audio",
            iconRes = if (muted) R.drawable.ic_volume_off else R.drawable.ic_volume_on,
            accessibilityLabel = if (muted) "Turn on audio" else "Mute audio",
        )
    }

    private fun updatePlayPauseControl(isPlaying: Boolean) {
        updateControlContent(
            view = playPause,
            label = if (isPlaying) "Pause" else "Play",
            iconRes = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
            accessibilityLabel = if (isPlaying) "Pause playback" else "Resume playback",
        )
    }

    private fun updateControlContent(
        view: TextView,
        label: String,
        iconRes: Int?,
        accessibilityLabel: String,
    ) {
        view.text = if (iconRes == null) label else ""
        view.contentDescription = accessibilityLabel
        view.setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes ?: 0, 0, 0, 0)
        view.compoundDrawablesRelative.forEach { drawable -> drawable?.setTint(Color.WHITE) }
        if (view.hasFocus()) controlHint.text = accessibilityLabel
    }

    private fun View.isAncestorOf(descendant: View): Boolean {
        var parent = descendant.parent
        while (parent is View) {
            if (parent === this) return true
            parent = parent.parent
        }
        return false
    }

    private fun LinearLayout.firstEnabledFocusableChild(): View? =
        (0 until childCount)
            .map(::getChildAt)
            .firstOrNull { it.isEnabled && it.isFocusable && it.isVisible }

    private fun enterPictureInPicture() {
        if (!pictureInPictureReady || automaticConnectionActive || pictureInPictureActive || closed) return
        if (request.httpsLiveRequestId != null) {
            httpsPipCheck?.invoke(true)
            return
        }
        requestPictureInPicture()
    }

    private fun requestPictureInPicture() {
        val httpLive = request.httpsLiveRequestId != null
        if (httpLive) player?.volume = 0f
        val videoSize = player?.videoSize
        val sourceRect = Rect().takeIf { playerView.getGlobalVisibleRect(it) }
        setPictureInPictureActive(true)
        val entered = onEnterPictureInPicture(
            PictureInPictureRequest(
                title = if (httpLive) activity.getString(R.string.native_https_title) else request.title,
                subtitle = if (httpLive) "" else request.detail ?: "Live",
                aspectRatio = videoSize?.let { pipAspectRatio(it.width, it.height) },
                sourceRectHint = sourceRect,
            ),
        )
        if (httpLive && entered) httpsPipConfirmed = true
        if (!entered) {
            if (httpLive) player?.volume = if (muted) 0f else 1f
            setPictureInPictureActive(false)
            status.setText(R.string.native_picture_in_picture_unavailable)
        }
    }
}

internal fun nativeVerifiedLiveAttempt(snapshot: PlaybackCompatibilitySessionSnapshot): PlaybackAttempt? {
    val verifiedAttempt = when (val state = snapshot.state) {
        is PlaybackCompatibilityState.Persisting -> state.attempt
        is PlaybackCompatibilityState.Verified -> state.attempt
        is PlaybackCompatibilityState.UnpersistedLive -> state.attempt
        else -> null
    }
    return verifiedAttempt?.takeIf { it.id == snapshot.activeAttemptId && !snapshot.cleanupHandedOff }
}

internal fun nativeLiveIsRetrying(state: PlaybackCompatibilityState): Boolean = when (state) {
    is PlaybackCompatibilityState.Attempting -> state.run.attemptsStarted > 1 || state.attempt.candidate.alternativeConnection
    is PlaybackCompatibilityState.Releasing -> state.afterRelease is AfterRelease.Retry || state.afterRelease is AfterRelease.Recover
    is PlaybackCompatibilityState.Recovering -> true
    else -> false
}

internal fun nativeCompatibilityTestComplete(state: PlaybackCompatibilityState): Boolean = when (state) {
    is PlaybackCompatibilityState.Verified,
    is PlaybackCompatibilityState.UnpersistedLive,
    -> true
    is PlaybackCompatibilityState.Finished -> nativeCompatibilityTestResultComplete(state.result)
    else -> false
}

private fun nativePlaybackTerminalCause(result: PlaybackResult): PlaybackTerminalCause? = when (result) {
    is PlaybackResult.Failed -> result.cause
    is PlaybackResult.DegradedSnapshot -> result.cause
    is PlaybackResult.SnapshotUnavailable -> result.cause
    else -> null
}

internal fun nativePlaybackSizeRejected(result: PlaybackResult): Boolean {
    val cause = nativePlaybackTerminalCause(result)
    return (cause as? PlaybackTerminalCause.CandidateLadderExhausted)
        ?.lastFailure?.category == FailureCategory.UNSUPPORTED_VIDEO_SIZE
}

internal fun nativePlaybackMissingSetup(result: PlaybackResult): PlaybackDiagnosticCode? {
    if (result is PlaybackResult.SnapshotUnavailable &&
        result.presentationOutcome == PlaybackSnapshotPresentationOutcome.DENIED
    ) return null
    val cause = nativePlaybackTerminalCause(result)
    val failure = (cause as? PlaybackTerminalCause.CandidateLadderExhausted)?.lastFailure
    return failure?.diagnosticCode?.takeIf {
        failure.category == FailureCategory.MEDIA_SOURCE_OR_SDP && it.isMissingRtspSetup
    }
}

internal fun nativePlaybackAccessDenied(result: PlaybackResult): Boolean = when (result) {
    is PlaybackResult.Blocked -> result.failure.category == FailureCategory.AUTHENTICATION ||
        result.failure.category == FailureCategory.AUTHORIZATION
    is PlaybackResult.SnapshotUnavailable -> result.presentationOutcome == PlaybackSnapshotPresentationOutcome.DENIED
    else -> false
}

private fun nativeMissingSetupMessage(code: PlaybackDiagnosticCode): Int =
    if (code == PlaybackDiagnosticCode.RTSP_MISSING_FMTP) R.string.native_live_missing_setup
    else R.string.native_live_missing_video_setup

internal fun nativeCompatibilityTestResultComplete(result: PlaybackResult): Boolean =
    result !is PlaybackResult.Cancelled

internal fun nativeCompatibilityTestStatus(
    cameraName: String,
    state: PlaybackCompatibilityState,
): String? = when (state) {
    is PlaybackCompatibilityState.Attempting ->
        "$cameraName: trying choice ${state.run.attemptsStarted.coerceAtLeast(1)} of " +
            "${state.plan.budget.maxAttempts + state.plan.budget.maxRecoveryCycles} • " +
            nativeCompatibilityChoiceLabel(state.attempt.candidate)
    is PlaybackCompatibilityState.Recovering ->
        "$cameraName: reconnecting before the next safe choice"
    is PlaybackCompatibilityState.Verified ->
        "$cameraName: choice saved • ${nativeCompatibilityChoiceLabel(state.result.strategy.candidate)}"
    is PlaybackCompatibilityState.UnpersistedLive ->
        "$cameraName: video works for now, but the choice could not be saved"
    is PlaybackCompatibilityState.Persisting ->
        "$cameraName: video works • saving ${nativeCompatibilityChoiceLabel(state.strategy.candidate)}"
    is PlaybackCompatibilityState.Finished -> when (val result = state.result) {
        is PlaybackResult.VerifiedLive ->
            "$cameraName: choice saved • ${nativeCompatibilityChoiceLabel(result.strategy.candidate)}"
        is PlaybackResult.UnpersistedLive ->
            "$cameraName: video works for now, but the choice could not be saved"
        is PlaybackResult.Cancelled -> null
        else -> "$cameraName: Opah couldn't confirm a new choice. Existing playback settings were not changed"
    }
    is PlaybackCompatibilityState.Idle -> "$cameraName: preparing the first safe choice"
    is PlaybackCompatibilityState.Releasing -> "$cameraName: moving to the next safe choice"
    is PlaybackCompatibilityState.ReleasedAwaitingPersistence -> "$cameraName: saving the working choice"
    is PlaybackCompatibilityState.PresentingSnapshot -> "$cameraName: preparing video"
}

private fun nativeCompatibilityChoiceLabel(candidate: PlaybackCandidate): String = buildList {
    add(if (candidate.transportMode == TransportMode.FORCE_RTP_TCP) "more reliable connection" else "standard connection")
    add(if (candidate.audioMode == AudioMode.VIDEO_ONLY) "video only" else "video and sound")
    add(
        when (candidate.decoderMode) {
            DecoderMode.PLATFORM_DEFAULT -> "automatic video decoder"
            DecoderMode.PREFER_HARDWARE -> "TV video decoder"
            DecoderMode.ALLOW_SOFTWARE -> "compatibility video decoder"
        },
    )
}.joinToString(" • ")

private const val COMPATIBILITY_TEST_RESULT_DISPLAY_MILLIS = 1_200L
