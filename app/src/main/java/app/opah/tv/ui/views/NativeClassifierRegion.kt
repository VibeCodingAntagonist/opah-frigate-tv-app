package app.opah.tv.ui.views

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import app.opah.tv.data.ClassifierCrop
import app.opah.tv.data.model.MotionSearchPoint

internal fun classifierRegionEditor(activity: ComponentActivity, dialog: Dialog, image: Bitmap, original: ClassifierCrop?,
    apply: (ClassifierCrop) -> Unit): Dialog {
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
    val picture = MotionPolygonPicture(activity).apply {
        this.image = image
        isFocusable = true
        tag = "region:picture"
    }
    val hint = TextView(activity).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
    val tools = LinearLayout(activity).apply { gravity = Gravity.CENTER }
    fun button(key: String, label: String, action: () -> Unit) = Button(activity).apply {
        text = label
        isAllCaps = false
        tag = "region:" + key
        setOnClickListener { action() }
        tools.addView(this)
    }
    var crop = original ?: ClassifierCrop(0.25, 0.25, 0.75, 0.75).resize(0.0, image.width, image.height)
    var resizing = false
    lateinit var review: Button
    fun render() {
        picture.points = listOf(MotionSearchPoint(crop.left, crop.top), MotionSearchPoint(crop.right, crop.top),
            MotionSearchPoint(crop.right, crop.bottom), MotionSearchPoint(crop.left, crop.bottom))
        hint.text = if (resizing) "Right or up to enlarge • Left or down to shrink • OK for tools"
            else "Use the arrows to move the area • OK for tools"
        review.isEnabled = crop != original
    }
    val move = button("move", "Move") { resizing = false; picture.requestFocus(); render() }
    val resize = button("resize", "Resize") { resizing = true; picture.requestFocus(); render() }
    review = button("review", "Review area") { val chosen = crop; dialog.dismiss(); apply(chosen) }
    button("cancel", "Cancel") { dialog.dismiss() }
    fun focusTools() { (if (resizing) resize else move).requestFocus() }
    picture.setOnKeyListener { _, key, event ->
        val arrow = when (key) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0.025 to 0.0
            KeyEvent.KEYCODE_DPAD_LEFT -> -0.025 to 0.0
            KeyEvent.KEYCODE_DPAD_UP -> 0.0 to -0.025
            KeyEvent.KEYCODE_DPAD_DOWN -> 0.0 to 0.025
            else -> null
        }
        if (arrow != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val (dx, dy) = arrow
                crop = if (resizing) crop.resize(dx - dy, image.width, image.height) else crop.move(dx, dy)
                render()
            }
            true
        } else if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) focusTools()
            true
        } else false
    }
    var dragStart: MotionSearchPoint? = null
    var dragCrop = crop
    picture.setOnTouchListener { _, event ->
        val bounds = picture.bounds
        if (bounds.isEmpty) return@setOnTouchListener false
        val x = ((event.x - bounds.left) / bounds.width()).toDouble()
        val y = ((event.y - bounds.top) / bounds.height()).toDouble()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (x !in crop.left..crop.right || y !in crop.top..crop.bottom) return@setOnTouchListener false
                dragStart = MotionSearchPoint(x,y); dragCrop = crop; picture.requestFocus()
            }
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> dragStart?.let { start ->
                crop = if (resizing) dragCrop.resize(x - start.x - (y - start.y), image.width, image.height)
                    else dragCrop.move(x - start.x, y - start.y)
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    dragStart = null
                    if (x == start.x && y == start.y) picture.performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> { if (dragStart != null) crop = dragCrop; dragStart = null }
        }
        render()
        true
    }
    dialog.setOnKeyListener { _, key, event ->
        if (key != KeyEvent.KEYCODE_BACK || !picture.hasFocus()) false
        else { if (event.action == KeyEvent.ACTION_UP) focusTools(); true }
    }
    dialog.setContentView(LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        addView(picture, LinearLayout.LayoutParams(-1, 0, 1f)); addView(hint); addView(tools)
    })
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    dialog.setOnShowListener { picture.requestFocus() }
    render()
    return dialog
}
