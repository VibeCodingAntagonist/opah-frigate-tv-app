package app.opah.tv.ui.views

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.opah.tv.R
import app.opah.tv.data.model.MotionSearchPoint
import app.opah.tv.ui.MotionScanOptions
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class NativeMotionCamera(
    val name: String,
    val label: String,
)

internal data class NativeMotionSearchUiState(
    val subtitle: String,
    val tabs: List<NativeBrowserTab>,
    val cameras: List<NativeMotionCamera>,
    val selectedCameraName: String?,
    val regionIndex: Int,
    val searching: Boolean,
    val progress: Double?,
    val resultRows: List<NativeRowModel>,
    val emptyMessage: String,
    val customRegion: List<MotionSearchPoint>? = null,
    val privacyEpoch: Long = 0L,
    val scanOptions: MotionScanOptions = MotionScanOptions(),
    val awaitingJobId: Boolean = false,
    val checkStatus: Boolean = false,
)

internal data class NativeMotionSearchBookmark(
    val focusedKey: String? = null,
    val focusedResultPosition: Int = 0,
    val resultAnchor: NativeBrowserScrollAnchor = NativeBrowserScrollAnchor(),
    val cameraScrollX: Int = 0,
)

@SuppressLint("ViewConstructor")
internal class NativeMotionSearchSurface(
    private val activity: ComponentActivity,
    initialState: NativeMotionSearchUiState,
    private val cachedBitmap: (String) -> Bitmap?,
    private val refreshBitmap: suspend (String, Int) -> Bitmap?,
    private val onActivate: (String) -> Unit,
    private val onCamera: (String) -> Unit,
    private val onRegion: (Int) -> Unit,
    private val onSearch: () -> Unit,
    private val onFocused: (String, View) -> Unit,
    private val onNavigateOutLeft: () -> Unit,
    initialBookmark: NativeMotionSearchBookmark? = null,
    private val onPolygon: ((String, List<MotionSearchPoint>) -> Unit)? = null,
    private val onOptions: ((String, MotionScanOptions) -> Unit)? = null,
    private val previewsDialog: ((String, MotionScanOptions) -> android.app.Dialog)? = null,
) : LinearLayout(activity) {
    private val subtitle = text(13f, secondary = true)
    private val tabs = LinearLayout(activity).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = activity.nativeGlassPanelBackground()
        setPadding(activity.dp(4), activity.dp(4), activity.dp(4), activity.dp(4))
    }
    private val cameras = LinearLayout(activity).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val cameraScroller = HorizontalScrollView(activity).apply {
        isFocusable = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(cameras, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }
    private val preview = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(NativeTheme.palette.panel)
    }
    private val grid = GridLayout(activity).apply {
        rowCount = 3
        columnCount = 3
    }
    private val areaHint = text(12f, secondary = true)
    private var editor: android.app.Dialog? = null
    private val outline = MotionPolygonPicture(activity).apply {
        setBackgroundColor(android.graphics.Color.BLACK)
        visibility = View.GONE
    }
    private val optionsButton = TextView(activity).apply {
        text = context.getString(R.string.tv_scan_options)
        tag = "activity:motion:options"
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(NativeTheme.palette.text)
        setPadding(activity.dp(10), 0, activity.dp(10), 0)
        background = activity.nativeFlatFocusableBackground()
        isFocusable = true
        onFocusChangeListener = focusListener(tag as String)
        setOnClickListener { editOptions() }
    }
    private val drawButton = TextView(activity).apply {
        text = context.getString(R.string.tv_draw_region)
        textSize = 14f
        setTextColor(NativeTheme.palette.text)
        setPadding(activity.dp(10), 0, activity.dp(10), 0)
        gravity = Gravity.CENTER
        tag = "activity:motion:draw"
        background = activity.nativeFlatFocusableBackground()
        isFocusable = true
        onFocusChangeListener = focusListener(tag as String)
        setOnClickListener { drawRegion() }
    }
    private val searchButton = TextView(activity).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(NativeTheme.palette.text)
        setTypeface(typeface, Typeface.BOLD)
        isFocusable = true
        isClickable = true
        background = activity.nativeFlatFocusableBackground()
        setPadding(activity.dp(13), activity.dp(6), activity.dp(13), activity.dp(6))
        setOnClickListener { if (state.searching || state.selectedCameraName != null) onSearch() }
        tag = "activity:motion:start"
        onFocusChangeListener = focusListener(tag as String)
    }
    private val progress = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1_000
        visibility = View.GONE
    }
    private val resultsTitle = text(16f, bold = true).apply {
        setText(R.string.native_motion_results_title)
    }
    private val previewsButton = TextView(activity).apply {
        text = context.getString(R.string.tv_motion_previews)
        tag = "activity:motion:previews"
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(NativeTheme.palette.text)
        setPadding(activity.dp(10), 0, activity.dp(10), 0)
        background = activity.nativeFlatFocusableBackground()
        isFocusable = true
        onFocusChangeListener = focusListener(tag as String)
        setOnClickListener {
            val camera = state.selectedCameraName ?: return@setOnClickListener
            if (closed || editor != null) return@setOnClickListener
            val dialog = previewsDialog?.invoke(camera, state.scanOptions) ?: return@setOnClickListener
            editor = dialog
            dialog.setOnDismissListener {
                editor = null
                if (!closed) requestFocus()
            }
            dialog.show()
        }
    }
    private val empty = text(13f, secondary = true).apply {
        gravity = Gravity.CENTER
        setPadding(activity.dp(12), activity.dp(18), activity.dp(12), activity.dp(18))
    }
    private val results = RecyclerView(activity).apply {
        isFocusable = false
        layoutManager = NativeLinearLayoutManager(activity)
        itemAnimator = null
        overScrollMode = View.OVER_SCROLL_NEVER
        setPadding(0, 0, activity.dp(4), activity.dp(8))
        clipToPadding = false
    }
    private val resultAdapter = NativeListAdapter(
        onActivate = onActivate,
        onFocused = onFocused,
    )
    private val regionButtons = mutableListOf<TextView>()
    private var previewJob: Job? = null
    private var displayedCamera: String? = null
    private var state = initialState
    private var pendingBookmark = initialBookmark
    private var pendingFocusMoved = false
    private var updateGeneration = 0
    private var closed = false

    init {
        orientation = VERTICAL
        clipChildren = false
        addView(
            LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    LinearLayout(activity).apply {
                        orientation = VERTICAL
                        addView(text(26f, bold = true).apply { setText(R.string.native_activity_title) })
                        addView(subtitle)
                    },
                    LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(tabs)
            },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = activity.dp(9) },
        )
        addView(
            LinearLayout(activity).apply {
                orientation = HORIZONTAL
                addView(
                    LinearLayout(activity).apply {
                        orientation = VERTICAL
                        background = activity.nativeGlassPanelBackground(strong = true)
                        setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                        addView(text(14f, bold = true).apply { setText(R.string.native_motion_choose_camera) })
                        addView(
                                LinearLayout(activity).apply {
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(cameraScroller, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
                                    if (onOptions != null) addView(optionsButton, LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(36)))
                                },
                            LayoutParams(LayoutParams.MATCH_PARENT, activity.dp(43)).apply { topMargin = activity.dp(3) },
                        )
                        addView(text(14f, bold = true).apply {
                            setText(R.string.native_motion_choose_area)
                            setPadding(0, activity.dp(8), 0, activity.dp(4))
                        })
                        addView(
                            FrameLayout(activity).apply {
                                background = activity.nativeGlassPanelBackground(strong = true)
                                clipToOutline = true
                                addView(preview, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                                addView(outline, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                                repeat(9) { index ->
                                    val button = TextView(activity).apply {
                                        id = View.generateViewId()
                                        tag = "activity:motion:region:$index"
                                        isFocusable = true
                                        isClickable = true
                                        gravity = Gravity.CENTER
                                        contentDescription = motionRegionName(index)
                                        background = activity.nativeMotionRegionBackground()
                                        setOnClickListener { onRegion(index) }
                                        onFocusChangeListener = View.OnFocusChangeListener { view, focused ->
                                            view.invalidate()
                                            if (focused) {
                                                areaHint.text = motionRegionName(index)
                                                onFocused(tag as String, view)
                                            }
                                        }
                                    }
                                    regionButtons += button
                                    grid.addView(
                                        button,
                                        GridLayout.LayoutParams(
                                            GridLayout.spec(index / 3, 1f),
                                            GridLayout.spec(index % 3, 1f),
                                        ).apply {
                                            width = 0
                                            height = 0
                                            setMargins(activity.dp(1), activity.dp(1), activity.dp(1), activity.dp(1))
                                        },
                                    )
                                }
                                addView(grid, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f),
                        )
                        addView(
                            LinearLayout(activity).apply {
                                gravity = Gravity.CENTER_VERTICAL
                                addView(areaHint, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                                if (onPolygon != null) addView(drawButton, LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(38)))
                                addView(searchButton, LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(38)))
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(6) },
                        )
                        addView(progress, LayoutParams(LayoutParams.MATCH_PARENT, activity.dp(3)).apply { topMargin = activity.dp(4) })
                    },
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1.12f).apply { marginEnd = activity.dp(10) },
                )
                addView(
                    LinearLayout(activity).apply {
                        orientation = VERTICAL
                        background = activity.nativeGlassPanelBackground(strong = true)
                        setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10))
                        addView(LinearLayout(activity).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(resultsTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                            if (previewsDialog != null) addView(previewsButton, LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(36)))
                        })
                        addView(
                            FrameLayout(activity).apply {
                                results.adapter = resultAdapter
                                addView(results, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                                addView(empty, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                            },
                            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = activity.dp(5) },
                        )
                    },
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 0.88f),
                )
            },
            LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f),
        )
        update(initialState)
        if (initialBookmark == null) post {
            val selectedTabIndex = initialState.tabs.indexOfFirst { it.selected }.coerceAtLeast(0)
            tabs.getChildAt(selectedTabIndex)?.requestFocus()
        }
    }

    fun update(next: NativeMotionSearchUiState) {
        val generation = ++updateGeneration
        val explicitRestore = pendingBookmark != null && !pendingFocusMoved
        val bookmark = pendingBookmark ?: captureBookmark()
        val resultsHadFocus = results.hasFocus()
        val awaitingRows = next.searching && next.resultRows.isEmpty()
        pendingBookmark = bookmark.takeIf { awaitingRows }
        if (!awaitingRows) pendingFocusMoved = false
        if (state.selectedCameraName != next.selectedCameraName || state.privacyEpoch != next.privacyEpoch) {
            editor?.dismiss()
            outline.image = null
            displayedCamera = null
        }
        state = next
        outline.points = next.customRegion.orEmpty()
        outline.visibility = if (outline.points.isEmpty()) View.GONE else View.VISIBLE
        subtitle.text = next.subtitle
        updateTabs(next.tabs)
        updateCameras(next.cameras, next.selectedCameraName)
        regionButtons.forEachIndexed { index, button ->
            button.isSelected = next.customRegion == null && index == next.regionIndex
            button.isEnabled = !next.searching
            button.alpha = if (button.isEnabled) 1f else 0.65f
            button.text = if (button.isSelected) "✓" else ""
            button.setTextColor(NativeTheme.palette.text)
        }
        areaHint.text = if (next.customRegion == null) activity.getString(R.string.native_motion_selected_area, motionRegionName(next.regionIndex)) else "Custom region"
        updateDrawButton()
        optionsButton.isEnabled = !next.searching && next.selectedCameraName != null
        previewsButton.isEnabled = next.selectedCameraName != null
        optionsButton.alpha = if (optionsButton.isEnabled) 1f else 0.5f
        searchButton.isEnabled = !next.awaitingJobId
        searchButton.setText(if (next.searching) R.string.native_motion_cancel_search else R.string.native_motion_find)
        if (next.checkStatus) searchButton.text = searchButton.context.getString(R.string.tv_check_scan)
        progress.visibility = if (next.searching) View.VISIBLE else View.GONE
        progress.progress = ((next.progress ?: 0.0) * progress.max).toInt().coerceIn(0, progress.max)
        resultAdapter.submitList(next.resultRows) {
            if (generation != updateGeneration || closed) return@submitList
            if (awaitingRows) {
                if ((explicitRestore || resultsHadFocus) && !hasFocus() && !searchButton.requestFocus()) focusSelectedTab()
            } else {
                restorePosition(bookmark, explicitRestore || resultsHadFocus, explicitRestore, generation)
            }
        }
        empty.text = next.emptyMessage
        empty.visibility = if (next.resultRows.isEmpty()) View.VISIBLE else View.GONE
        resultsTitle.text = if (next.resultRows.isEmpty()) {
            activity.getString(R.string.native_motion_results_title)
        } else {
            activity.resources.getQuantityString(
                R.plurals.native_motion_results_count,
                next.resultRows.size,
                next.resultRows.size,
            )
        }
        loadPreview(next.selectedCameraName)
        if (next.searching && (grid.hasFocus() || cameras.hasFocus())) searchButton.requestFocus()
    }

    fun captureBookmark(): NativeMotionSearchBookmark {
        if (state.searching && state.resultRows.isEmpty()) pendingBookmark?.let { return it }
        val manager = results.layoutManager as? LinearLayoutManager
        val position = manager?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        return NativeMotionSearchBookmark(
            focusedKey = findFocus()?.tag as? String,
            focusedResultPosition = results.findFocus()?.let { results.findContainingViewHolder(it)?.bindingAdapterPosition }
                ?.coerceAtLeast(0) ?: position,
            resultAnchor = NativeBrowserScrollAnchor(
                resultAdapter.currentList.getOrNull(position)?.key,
                position,
                manager?.findViewByPosition(position)?.let { manager.getDecoratedTop(it) - results.paddingTop } ?: 0,
            ),
            cameraScrollX = cameraScroller.scrollX,
        )
    }

    fun restoreBookmark(bookmark: NativeMotionSearchBookmark) {
        pendingBookmark = bookmark
        pendingFocusMoved = false
        update(state)
    }

    private fun restorePosition(
        bookmark: NativeMotionSearchBookmark,
        restoreFocus: Boolean,
        explicit: Boolean,
        generation: Int,
    ) {
        val anchor = bookmark.resultAnchor
        val rows = resultAdapter.currentList
        if (rows.isNotEmpty()) {
            val position = rows.indexOfFirst { it.key == anchor.key }.takeIf { it >= 0 }
                ?: anchor.position.coerceIn(0, rows.lastIndex)
            (results.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(position, anchor.offset)
        }
        doOnPreDraw {
            if (closed || generation != updateGeneration) return@doOnPreDraw
            cameraScroller.scrollTo(bookmark.cameraScrollX, 0)
            if (!restoreFocus) return@doOnPreDraw
            val currentFocus = activity.currentFocus
            if (!explicit && currentFocus != null && currentFocus !== this && !isAncestorOf(currentFocus)) return@doOnPreDraw
            val exact = bookmark.focusedKey?.let { findViewWithTag<View>(it) }
                ?.takeIf { it.isFocusable && it.isEnabled && it.isShown }
            if (exact?.requestFocus() == true) return@doOnPreDraw
            val rowIndex = rows.indexOfFirst { it.key == bookmark.focusedKey && it.focusable }.takeIf { it >= 0 }
                ?: rows.indices.filter { rows[it].focusable }.minByOrNull { kotlin.math.abs(it - bookmark.focusedResultPosition) }
            if (rowIndex != null) results.focusRow(rowIndex)
            else if (!searchButton.requestFocus()) focusSelectedTab()
        }
    }

    fun close() {
        closed = true
        editor?.dismiss()
        outline.image = null
        previewJob?.cancel()
        previewJob = null
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val trackIntent = event.action == KeyEvent.ACTION_DOWN && when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> true
            else -> false
        }
        if (trackIntent) rememberLoadingFocusIntent()
        val handled = dispatchContentKeyEvent(event)
        if (trackIntent) rememberLoadingFocusIntent()
        return handled
    }

    private fun rememberLoadingFocusIntent() {
        if (!state.searching || state.resultRows.isNotEmpty()) return
        val saved = pendingBookmark ?: return
        pendingFocusMoved = true
        findFocus()?.let { focused -> pendingBookmark = saved.copy(focusedKey = focused.tag as? String) }
    }

    private fun dispatchContentKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event)
        val focused = findFocus() ?: return super.dispatchKeyEvent(event)
        when {
            tabs.isAncestorOf(focused) -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> return true
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusSelectedCameraOrRegion()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                -> {
                    val forward = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    if (focusHorizontalSibling(tabs, focused, forward)) return true
                    if (!forward) {
                        onNavigateOutLeft()
                        return true
                    }
                    return true
                }
            }
            cameras.isAncestorOf(focused) -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    focusSelectedTab()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    focusSelectedRegion()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                -> {
                    val forward = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    if (focusHorizontalSibling(cameras, focused, forward)) return true
                    if (forward && onOptions != null && optionsButton.isEnabled) optionsButton.requestFocus()
                    if (!forward) {
                        onNavigateOutLeft()
                        return true
                    }
                    return true
                }
            }
            focused === optionsButton -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (previewsDialog != null) return previewsButton.requestFocus()
                KeyEvent.KEYCODE_DPAD_LEFT -> return focusSelectedCamera()
                KeyEvent.KEYCODE_DPAD_DOWN -> return focusSelectedRegion()
                KeyEvent.KEYCODE_DPAD_UP -> return focusSelectedTab()
            }
            focused === previewsButton -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> return if (optionsButton.isEnabled) optionsButton.requestFocus() else focusSelectedTab()
                KeyEvent.KEYCODE_DPAD_DOWN -> return focusFirstResult()
                KeyEvent.KEYCODE_DPAD_UP -> return focusSelectedTab()
            }
            grid.isAncestorOf(focused) -> {
                val index = regionButtons.indexOf(focused)
                if (index >= 0) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> {
                            if (index >= 3) regionButtons[index - 3].requestFocus() else focusSelectedCameraOrTab()
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_DOWN -> {
                            if (index <= 5) regionButtons[index + 3].requestFocus() else searchButton.requestFocus()
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT -> {
                            if (index % 3 != 0) {
                                regionButtons[index - 1].requestFocus()
                            } else {
                                onNavigateOutLeft()
                            }
                            return true
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> {
                            if (index % 3 != 2) regionButtons[index + 1].requestFocus() else focusFirstResult()
                            return true
                        }
                    }
                }
            }
            focused === searchButton -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (onPolygon != null && drawButton.isEnabled) drawButton.requestFocus() else focusSelectedRegion()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP,
                -> {
                    focusSelectedRegion()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_RIGHT,
                -> {
                    focusFirstResult()
                    return true
                }
            }
            results.isAncestorOf(focused) -> when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    focusSelectedRegion()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                KeyEvent.KEYCODE_DPAD_UP,
                KeyEvent.KEYCODE_DPAD_DOWN,
                -> {
                    val forward = event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    if (!results.focusAdjacentRow(
                        resultAdapter,
                        focused,
                        forward = forward,
                    ) && !forward) {
                        searchButton.requestFocus()
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun updateTabs(models: List<NativeBrowserTab>) {
        val focusedKey = tabs.findFocus()?.tag as? String
        val existingKeys = (0 until tabs.childCount).map { tabs.getChildAt(it).tag as? String }
        if (existingKeys != models.map(NativeBrowserTab::key)) {
            tabs.removeAllViews()
            models.forEach { tab ->
                tabs.addView(
                    TextView(activity).apply {
                        id = View.generateViewId()
                        tag = tab.key
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setTextColor(NativeTheme.palette.text)
                        background = activity.nativeFlatFocusableBackground()
                        setPadding(activity.dp(10), activity.dp(5), activity.dp(10), activity.dp(5))
                        setOnClickListener { onActivate(tab.key) }
                        onFocusChangeListener = focusListener(tab.key)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(36)).apply { marginStart = activity.dp(3) },
                )
            }
        }
        models.forEachIndexed { index, tab ->
            (tabs.getChildAt(index) as? TextView)?.apply {
                text = tab.label
                isFocusable = tab.enabled
                isClickable = tab.enabled
                isEnabled = tab.enabled
                isSelected = tab.selected
                alpha = if (tab.enabled) 1f else 0.5f
            }
        }
        if (focusedKey != null) tabs.post { tabs.findViewWithTag<View>(focusedKey)?.requestFocus() }
    }

    private fun updateCameras(models: List<NativeMotionCamera>, selected: String?) {
        val focusedKey = cameras.findFocus()?.tag as? String
        val keys = models.map { "activity:motion:camera:${it.name}" }
        val existingKeys = (0 until cameras.childCount).map { cameras.getChildAt(it).tag as? String }
        if (existingKeys != keys) {
            cameras.removeAllViews()
            models.forEach { camera ->
                cameras.addView(
                    TextView(activity).apply {
                        id = View.generateViewId()
                        tag = "activity:motion:camera:${camera.name}"
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTextColor(NativeTheme.palette.text)
                        background = activity.nativeFlatFocusableBackground()
                        setPadding(activity.dp(11), activity.dp(5), activity.dp(11), activity.dp(5))
                        setOnClickListener { onCamera(camera.name) }
                        onFocusChangeListener = focusListener(tag as String)
                    },
                    LayoutParams(LayoutParams.WRAP_CONTENT, activity.dp(36)).apply { marginEnd = activity.dp(3) },
                )
            }
        }
        models.forEachIndexed { index, camera ->
            (cameras.getChildAt(index) as? TextView)?.apply {
                text = camera.label
                isFocusable = !state.searching
                isClickable = !state.searching
                isEnabled = !state.searching
                isSelected = camera.name == selected
                alpha = if (isEnabled) 1f else 0.5f
            }
        }
        if (focusedKey != null) cameras.post { cameras.findViewWithTag<View>(focusedKey)?.requestFocus() }
    }

    private fun loadPreview(cameraName: String?) {
        if (cameraName == displayedCamera && preview.drawable != null) return
        displayedCamera = cameraName
        previewJob?.cancel()
        preview.setImageDrawable(null)
        outline.image = null
        updateDrawButton()
        if (cameraName == null) return
        cachedBitmap(cameraName)?.let { preview.setImageBitmap(it); outline.image = it; updateDrawButton() }
        previewJob = activity.lifecycleScope.launch {
            refreshBitmap(cameraName, 720)?.let { bitmap ->
                if (!closed && displayedCamera == cameraName) {
                    preview.setImageBitmap(bitmap)
                    outline.image = bitmap
                    updateDrawButton()
                }
            }
        }
    }

    private fun updateDrawButton() {
        drawButton.isEnabled = !state.searching && preview.drawable is BitmapDrawable && displayedCamera == state.selectedCameraName
        drawButton.alpha = if (drawButton.isEnabled) 1f else 0.5f
    }

    private fun drawRegion() {
        val camera = state.selectedCameraName ?: return
        val bitmap = (preview.drawable as? BitmapDrawable)?.bitmap ?: return
        if (camera != displayedCamera || state.searching || editor != null || closed) return
        val epoch = state.privacyEpoch
        val dialog = motionPolygonEditor(activity, bitmap, state.customRegion.orEmpty()) { points ->
            if (!closed && state.privacyEpoch == epoch && state.selectedCameraName == camera) onPolygon?.invoke(camera, points)
        }
        editor = dialog
        dialog.setOnDismissListener { editor = null; if (!closed) drawButton.requestFocus() }
        dialog.show()
    }

    private fun editOptions() {
        val camera = state.selectedCameraName ?: return
        if (editor != null || state.searching || closed) return
        val epoch = state.privacyEpoch
        val dialog = motionScanOptionsDialog(activity, state.scanOptions) { options ->
            if (!closed && state.privacyEpoch == epoch && state.selectedCameraName == camera) onOptions?.invoke(camera, options)
        }
        editor = dialog
        dialog.setOnDismissListener {
            editor = null
            if (!closed) optionsButton.requestFocus()
        }
        dialog.show()
    }

    private fun focusListener(key: String) = OnFocusChangeListener { view, focused ->
        view.applyNativeFocusMotion(focused)
        if (focused) onFocused(key, view)
    }

    private fun focusSelectedTab(): Boolean {
        val index = state.tabs.indexOfFirst { it.selected && it.enabled }
            .takeIf { it >= 0 }
            ?: state.tabs.indexOfFirst(NativeBrowserTab::enabled)
        return tabs.getChildAt(index)?.requestFocus() == true
    }

    private fun focusSelectedCameraOrTab(): Boolean = focusSelectedCamera() || focusSelectedTab()

    private fun focusSelectedCameraOrRegion(): Boolean = focusSelectedCamera() || focusSelectedRegion()

    private fun focusSelectedCamera(): Boolean {
        val index = state.cameras.indexOfFirst { it.name == state.selectedCameraName }
            .takeIf { it >= 0 }
            ?: state.cameras.indices.firstOrNull()
            ?: return false
        return cameras.getChildAt(index)?.takeIf { it.isFocusable && it.isEnabled }?.requestFocus() == true
    }

    private fun focusSelectedRegion(): Boolean = regionButtons
        .getOrNull(state.regionIndex.coerceIn(0, regionButtons.lastIndex))
        ?.takeIf { it.isFocusable && it.isEnabled }
        ?.requestFocus() == true

    private fun focusFirstResult(): Boolean {
        val position = resultAdapter.currentList.indexOfFirst(NativeRowModel::focusable)
        return position >= 0 && results.focusRow(position)
    }

    private fun focusHorizontalSibling(group: ViewGroup, focused: View, forward: Boolean): Boolean {
        val index = group.indexOfChild(focused)
        if (index < 0) return false
        val range = if (forward) index + 1 until group.childCount else index - 1 downTo 0
        val target = range.map(group::getChildAt).firstOrNull { it.isFocusable && it.isEnabled }
        return target?.requestFocus() == true
    }

    private fun ViewGroup.isAncestorOf(view: View): Boolean {
        var parent = view.parent
        while (parent is View) {
            if (parent === this) return true
            parent = parent.parent
        }
        return false
    }

    private fun text(size: Float, bold: Boolean = false, secondary: Boolean = false) = TextView(activity).apply {
        textSize = size
        setTextColor(if (secondary) NativeTheme.palette.secondaryText else NativeTheme.palette.text)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
}

private fun motionRegionName(index: Int): String = when (index.coerceIn(0, 8)) {
    0 -> "Top left"
    1 -> "Top center"
    2 -> "Top right"
    3 -> "Middle left"
    4 -> "Center"
    5 -> "Middle right"
    6 -> "Bottom left"
    7 -> "Bottom center"
    else -> "Bottom right"
}
