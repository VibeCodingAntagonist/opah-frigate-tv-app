package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.opah.tv.data.model.MotionPreviewSegment
import app.opah.tv.ui.MotionScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** The server stores 256 cells in row-major order, in uncropped camera coordinates. */
private class MotionCellPicture(context: android.content.Context) : View(context) {
    var image: Bitmap? = null
    var cells: Map<Int, Double>? = null
    val selected = mutableSetOf<Int>()
    var cursor = 0
    var onSelection: () -> Unit = {}
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bounds = RectF()

    init {
        tag = "motion:cells"
        isFocusable = true
        setBackgroundColor(Color.BLACK)
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = image
        val aspect = bitmap?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
        val w = minOf(width.toFloat(), height * aspect)
        val h = w / aspect
        bounds.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        if (bitmap != null) canvas.drawBitmap(bitmap, null, bounds, paint)
        val levels = cells ?: return
        val max = levels.values.maxOrNull() ?: 1.0
        val cellWidth = bounds.width() / 16
        val cellHeight = bounds.height() / 16
        for (i in 0 until 256) {
            val left = bounds.left + (i % 16) * cellWidth
            val top = bounds.top + (i / 16) * cellHeight
            val right = left + cellWidth
            val bottom = top + cellHeight
            val level = levels[i]
            if (level != null) {
                paint.style = Paint.Style.FILL
                paint.color = Color.argb((45 + 130 * level / max).toInt(), 255, 135, 0)
                canvas.drawRect(left, top, right, bottom, paint)
            }
            paint.style = Paint.Style.STROKE
            paint.color = when {
                hasFocus() && i == cursor -> Color.WHITE
                i in selected -> Color.CYAN
                else -> 0x44999999
            }
            paint.strokeWidth = if (i in selected || hasFocus() && i == cursor) 3f else 1f
            canvas.drawRect(left, top, right, bottom, paint)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (!event.isCanceled && cells != null) {
                if (!selected.add(cursor)) selected.remove(cursor)
                invalidate()
                onSelection()
            }
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val next = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (cursor % 16 > 0) cursor - 1 else cursor
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (cursor % 16 < 15) cursor + 1 else cursor
            KeyEvent.KEYCODE_DPAD_UP -> if (cursor >= 16) cursor - 16 else cursor
            KeyEvent.KEYCODE_DPAD_DOWN -> if (cursor < 240) cursor + 16 else return super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> return true
            else -> return super.onKeyDown(keyCode, event)
        }
        cursor = next
        onSelection()
        invalidate()
        return true
    }
}

internal fun motionPreviewsDialog(
    activity: ComponentActivity,
    options: MotionScanOptions,
    load: suspend (Long, Long) -> List<MotionPreviewSegment>,
    frame: suspend (Double) -> Bitmap?,
    openHistory: (Double) -> Unit,
): Dialog {
    val dialog = Dialog(activity)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val picture = MotionCellPicture(activity)
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        setPadding(activity.dp(12), activity.dp(4), activity.dp(12), activity.dp(4))
    }
    fun text() = TextView(activity).apply {
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        root.addView(this)
    }
    val title = text()
    root.addView(picture, LinearLayout.LayoutParams(-1, 0, 1f))
    val detail = text()
    val controls = LinearLayout(activity).apply { gravity = Gravity.CENTER; root.addView(this) }
    fun button(label: String) = Button(activity).apply {
        text = label
        isAllCaps = false
        controls.addView(this)
    }
    val older = button("Older")
    val previous = button("Previous clip")
    val next = button("Next clip")
    val newer = button("Newer")
    val open = button("Open History")
    val close = button("Close")
    val rangeEnd = options.end ?: System.currentTimeMillis() / 1000
    val rangeStart = options.start ?: rangeEnd - 3600
    var pageEnd = rangeEnd
    var rows = emptyList<MotionPreviewSegment>()
    var index = 0
    var pageJob: Job? = null
    var frameJob: Job? = null
    val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
    fun at(time: Double) = format.format(Date((time * 1000).toLong()))
    fun pageStart() = maxOf(rangeStart, pageEnd - 900)
    fun selectedTime(row: MotionPreviewSegment): Double {
        val start = maxOf(row.start, pageStart().toDouble())
        val end = minOf(row.end, pageEnd.toDouble())
        return start + (end - start) / 2
    }
    fun match(row: MotionPreviewSegment): Boolean = picture.selected.isEmpty() ||
        picture.selected.any { (row.cells?.get(it) ?: 0.0) > 0 }
    fun adjacent(step: Int): Int? = generateSequence(index + step) { it + step }
        .takeWhile { it in rows.indices }.firstOrNull { match(rows[it]) }
    fun describe() {
        val row = rows.getOrNull(index)
        previous.isEnabled = adjacent(-1) != null
        next.isEnabled = adjacent(1) != null
        open.isEnabled = row != null
        picture.isFocusable = row?.cells != null
        if (row == null) return
        val grid = row.cells
        val cell = picture.cursor
        val parts = mutableListOf<String>()
        if (picture.image == null) parts += "Preview image unavailable"
        if (grid == null) {
            parts += "No recorded motion grid"
        } else {
            parts += if ((grid[cell] ?: 0.0) > 0) "Movement in cell" else "No movement in cell"
            parts += "Row " + (cell / 16 + 1) + ", column " + (cell % 16 + 1)
            parts += if (picture.selected.isEmpty()) "OK to filter by cell" else "Selected cells: " + picture.selected.size
            if (picture.hasFocus()) parts += "Back for controls"
        }
        detail.text = parts.joinToString(" • ")
    }
    fun display() {
        frameJob?.cancel()
        val row = rows.getOrNull(index)
        picture.cells = row?.cells
        picture.image = null
        picture.invalidate()
        describe()
        if (row == null) return
        title.text = title.context.getString(R.string.motion_preview_times, at(row.start), at(row.end))
        frameJob = activity.lifecycleScope.launch {
            try {
                val bitmap = frame(selectedTime(row))
                ensureActive()
                picture.image = bitmap
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                picture.image = null
            }
            picture.invalidate()
            describe()
        }
    }
    fun loadPage() {
        pageJob?.cancel()
        frameJob?.cancel()
        rows = emptyList()
        index = 0
        older.isEnabled = pageStart() > rangeStart
        newer.isEnabled = pageEnd < rangeEnd
        title.text = title.context.getString(R.string.motion_preview_times, at(pageStart().toDouble()), at(pageEnd.toDouble()))
        detail.text = detail.context.getString(R.string.tv_loading_recordings)
        display()
        pageJob = activity.lifecycleScope.launch {
            try {
                val loaded = load(pageStart(), pageEnd)
                ensureActive()
                rows = loaded
                index = rows.indexOfLast(::match)
                if (index == -1 && rows.isNotEmpty()) {
                    // Keep the grid accessible so the viewer can change an unmatched filter.
                    index = rows.lastIndex
                }
                if (rows.isEmpty()) detail.text = detail.context.getString(R.string.tv_no_recordings_in_this_period)
                display()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                detail.text = detail.context.getString(R.string.tv_could_not_load_these_recordings)
            }
        }
    }
    older.setOnClickListener { pageEnd = pageStart(); loadPage() }
    newer.setOnClickListener { pageEnd = minOf(rangeEnd, pageEnd + 900); loadPage() }
    previous.setOnClickListener { adjacent(-1)?.let { index = it; display() } }
    next.setOnClickListener { adjacent(1)?.let { index = it; display() } }
    open.setOnClickListener {
        rows.getOrNull(index)?.let { row -> dialog.dismiss(); openHistory(selectedTime(row)) }
    }
    close.setOnClickListener { dialog.dismiss() }
    picture.onSelection = ::describe
    dialog.setOnKeyListener { _, key, event ->
        if (key == KeyEvent.KEYCODE_BACK && picture.hasFocus()) {
            if (event.action == KeyEvent.ACTION_UP) close.requestFocus()
            true
        } else false
    }
    dialog.setContentView(root)
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.window?.setLayout(-1, -1)
    root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) {
            pageJob?.cancel()
            frameJob?.cancel()
            picture.image = null
            picture.cells = null
        }
    })
    dialog.setOnShowListener { loadPage(); close.requestFocus() }
    return dialog
}
