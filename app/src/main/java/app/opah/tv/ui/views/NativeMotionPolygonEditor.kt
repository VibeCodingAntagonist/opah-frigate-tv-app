package app.opah.tv.ui.views

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import app.opah.tv.data.model.MotionSearchPoint
import app.opah.tv.ui.MAX_MOTION_VERTICES
import app.opah.tv.ui.validMotionPolygon
import kotlin.math.hypot

internal class MotionPolygonPicture(context: Context) : View(context) {
    var image: Bitmap? = null
        set(value) { field = value; invalidate() }
    var points = emptyList<MotionSearchPoint>()
        set(value) { field = value; invalidate() }
    var cursor: MotionSearchPoint? = null
        set(value) { field = value; invalidate() }
    var selected = -1
        set(value) { field = value; invalidate() }
    private val path = Path()
    override fun performClick(): Boolean = super.performClick()
    val bounds = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val density = resources.displayMetrics.density
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bitmap = image ?: return
        val scale = minOf(width.toFloat()/bitmap.width, height.toFloat()/bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        bounds.set((width-w)/2, (height-h)/2, (width+w)/2, (height+h)/2)
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        canvas.drawBitmap(bitmap, null, bounds, paint)
        fun x(p: MotionSearchPoint) = bounds.left + p.x.toFloat()*w
        fun y(p: MotionSearchPoint) = bounds.top + p.y.toFloat()*h
        path.rewind()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p),y(p)) else path.lineTo(x(p),y(p)) }
        if (points.size >= 3) path.close()
        paint.color = 0x5533C8CC
        canvas.drawPath(path,paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2*density
        paint.color = Color.WHITE
        canvas.drawPath(path,paint)
        paint.style = Paint.Style.FILL
        points.forEachIndexed { i,p ->
            paint.color = if (i == selected) Color.YELLOW else Color.WHITE
            canvas.drawCircle(x(p),y(p),4*density,paint)
        }
        cursor?.let { p ->
            paint.style = Paint.Style.STROKE
            paint.color = Color.BLACK
            paint.strokeWidth = 4*density
            canvas.drawCircle(x(p),y(p),10*density,paint)
            paint.strokeWidth = 2*density
            paint.color = Color.YELLOW
            canvas.drawCircle(x(p),y(p),10*density,paint)
        }
    }
}

internal fun motionPolygonEditor(activity: ComponentActivity, bitmap: Bitmap, previous: List<MotionSearchPoint>,
    dialog: Dialog = Dialog(activity), apply: (List<MotionSearchPoint>) -> Unit): Dialog {
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val picture = MotionPolygonPicture(activity).apply {
        image = bitmap
        points = previous
        cursor = previous.firstOrNull() ?: MotionSearchPoint(0.5,0.5)
        isFocusable = true
        tag = "motion:canvas"
    }
    val hint = TextView(activity).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
    val row = LinearLayout(activity).apply { gravity = Gravity.CENTER }
    fun button(label: String, action: () -> Unit) = Button(activity).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
        row.addView(this)
    }
    val history = ArrayDeque<List<MotionSearchPoint>>()
    fun remember() {
        if (history.size >= 64) history.removeFirst()
        history.addLast(picture.points)
    }
    var fine = false
    lateinit var step: Button
    lateinit var undo: Button
    lateinit var delete: Button
    lateinit var use: Button
    fun update() {
        step.text = if (fine) "Step: Fine" else "Step: Coarse"
        use.isEnabled = validMotionPolygon(picture.points)
        delete.isEnabled = picture.selected >= 0
        undo.isEnabled = history.isNotEmpty()
        hint.text = when {
            picture.selected >= 0 -> "Move the point • OK to set it • Back for tools"
            picture.points.size >= 3 && !use.isEnabled -> "Edges must form a single area • Select a point to move it"
            else -> "Move the cursor • OK to add or select a point • Back for tools"
        }
    }
    step = button("Step") { fine = !fine; picture.requestFocus(); update() }
    undo = button("Undo") {
        if (history.isNotEmpty()) picture.points = history.removeLast()
        picture.selected = -1
        picture.requestFocus()
        update()
    }
    delete = button("Delete") {
        if (picture.selected in picture.points.indices) {
            remember()
            picture.points = picture.points.filterIndexed { i,_ -> i != picture.selected }
        }
        picture.selected = -1
        picture.requestFocus()
        update()
    }
    use = button("Use region") {
        if (validMotionPolygon(picture.points)) { apply(picture.points.toList()); dialog.dismiss() }
    }.apply { tag = "motion:apply" }
    button("Cancel") { dialog.dismiss() }
    fun move(x: Double, y: Double) {
        val next = MotionSearchPoint(x.coerceIn(0.0,1.0), y.coerceIn(0.0,1.0))
        picture.cursor = next
        if (picture.selected >= 0) picture.points = picture.points.mapIndexed { i,p -> if(i==picture.selected) next else p }
        update()
    }
    fun place() {
        val p = requireNotNull(picture.cursor)
        if (picture.selected >= 0) picture.selected = -1
        else {
            val index = picture.points.indices.minByOrNull { hypot(p.x-picture.points[it].x,p.y-picture.points[it].y) }
            if (index != null && hypot(p.x-picture.points[index].x,p.y-picture.points[index].y) <= 0.025) {
                remember()
                picture.selected = index
                picture.cursor = picture.points[index]
            } else if (picture.points.size < MAX_MOTION_VERTICES) {
                remember()
                picture.points = picture.points + p
            }
        }
        update()
    }
    picture.setOnKeyListener { _, key, event ->
        val p = requireNotNull(picture.cursor)
        val delta = if(fine) 0.01 else 0.05
        when(key) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if(event.action == KeyEvent.ACTION_UP && !event.isCanceled) place()
                true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) when(key) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> move(p.x-delta,p.y)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> move(p.x+delta,p.y)
                    KeyEvent.KEYCODE_DPAD_UP -> move(p.x,p.y-delta)
                    else -> move(p.x,p.y+delta)
                }
                true
            }
            else -> false
        }
    }
    var touchStart: List<MotionSearchPoint>? = null
    var dragIndex = -1
    picture.setOnTouchListener { _, event ->
        val bounds = picture.bounds
        if (bounds.isEmpty) return@setOnTouchListener false
        val x = ((event.x - bounds.left) / bounds.width()).toDouble().coerceIn(0.0, 1.0)
        val y = ((event.y - bounds.top) / bounds.height()).toDouble().coerceIn(0.0, 1.0)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!bounds.contains(event.x, event.y)) return@setOnTouchListener false
                picture.requestFocus()
                touchStart = picture.points
                dragIndex = picture.points.indices.minByOrNull { index ->
                    hypot(x - picture.points[index].x, y - picture.points[index].y)
                }?.takeIf { hypot(x - picture.points[it].x, y - picture.points[it].y) <= 0.035 } ?: -1
                picture.selected = dragIndex
                if (dragIndex >= 0) remember()
            }
            MotionEvent.ACTION_MOVE -> if (dragIndex >= 0) move(x, y)
            MotionEvent.ACTION_UP -> {
                if (touchStart != null) {
                    move(x, y)
                    if (dragIndex < 0) { place(); picture.performClick() }
                }
                touchStart = null
                dragIndex = -1
            }
            MotionEvent.ACTION_CANCEL -> {
                touchStart?.let { picture.points = it }
                picture.selected = -1
                touchStart = null
                dragIndex = -1
            }
        }
        update()
        true
    }
    dialog.setOnKeyListener { _,key,event ->
        if (key == KeyEvent.KEYCODE_BACK && picture.hasFocus()) {
            if(event.action == KeyEvent.ACTION_UP) step.requestFocus()
            true
        } else false
    }
    val column = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        addView(picture,LinearLayout.LayoutParams(-1,0,1f))
        addView(hint)
        addView(row)
    }
    dialog.setContentView(column)
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
    dialog.setOnShowListener { picture.requestFocus() }
    update()
    return dialog
}
