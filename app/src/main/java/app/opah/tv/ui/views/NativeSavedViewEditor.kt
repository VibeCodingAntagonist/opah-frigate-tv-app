package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.opah.tv.data.model.CameraTileRect
import app.opah.tv.data.model.adjustSavedTile
import app.opah.tv.data.model.initialSavedLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun showSavedViewEditor(
    activity: ComponentActivity,
    dialog: Dialog,
    title: String,
    cameras: Map<String, String>,
    original: Map<String, CameraTileRect>,
    save: suspend (Map<String, CameraTileRect>) -> Boolean,
) {
    val names = cameras.keys.toList()
    val grid = NativeCameraTileGrid(activity).apply { tiles = original }
    val root = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(8))
        setBackgroundColor(NativeTheme.palette.panel)
    }
    fun label(size: Float) = TextView(activity).apply {
        setTextColor(Color.WHITE)
        textSize = size
        gravity = Gravity.CENTER
        root.addView(this)
    }
    label(20f).text = title
    root.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
    val hint = label(14f)
    val tools = LinearLayout(activity).apply { gravity = Gravity.CENTER; root.addView(this) }
    fun button(label: String) = Button(activity).apply {
        text = label
        isAllCaps = false
        tag = "layout:" + label
        tools.addView(this)
    }
    val move = button("Move")
    val resize = button("Resize")
    val equal = button("Equal tiles")
    val featured = button("Large tile")
    val apply = button("Save")
    val cancel = button("Cancel")
    var selected = names.first()
    var adjusting = false
    var resizing = false
    var beforeEdit = original
    val buttons = mutableMapOf<String, Button>()
    fun update() {
        buttons.forEach { (camera, tile) -> tile.isSelected = camera == selected }
        hint.text = when {
            adjusting && resizing -> "Arrows change width and height • OK to finish • Back to undo"
            adjusting -> "Arrows move or swap tiles • OK to finish • Back to undo"
            else -> cameras.getValue(selected) + " • Select a tile, then choose Move or Resize"
        }
    }
    fun begin(resizeTile: Boolean) {
        beforeEdit = grid.tiles
        resizing = resizeTile
        adjusting = true
        buttons.getValue(selected).requestFocus()
        update()
    }
    fun finish(undo: Boolean) {
        if (undo) grid.tiles = beforeEdit
        adjusting = false
        update()
    }
    cameras.forEach { (camera, name) ->
        val tile = Button(activity).apply {
            text = name
            tag = "layout:camera:" + camera
            isAllCaps = false
            background = activity.nativeFlatFocusableBackground()
            setTextColor(NativeTheme.palette.text)
            setOnFocusChangeListener { _, focused ->
                if (focused) { selected = camera; update() }
            }
            setOnClickListener { selected = camera; move.requestFocus(); update() }
            setOnKeyListener { _, key, event ->
                if (!adjusting) return@setOnKeyListener false
                when (key) {
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) finish(false)
                    }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (event.action == KeyEvent.ACTION_DOWN) {
                        val dx = when (key) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                            else -> 0
                        }
                        val dy = when (key) {
                            KeyEvent.KEYCODE_DPAD_UP -> -1
                            KeyEvent.KEYCODE_DPAD_DOWN -> 1
                            else -> 0
                        }
                        val adjusted = adjustSavedTile(grid.tiles, camera, dx, dy, resizing)
                        if (adjusted == grid.tiles) hint.text = hint.context.getString(R.string.tv_no_room_in_that_direction) else {
                            grid.tiles = adjusted
                            update()
                        }
                    }
                    else -> return@setOnKeyListener false
                }
                true
            }
        }
        buttons[camera] = tile
        grid.addCamera(camera, tile)
    }
    move.setOnClickListener { begin(false) }
    resize.setOnClickListener { begin(true) }
    equal.setOnClickListener { grid.tiles = initialSavedLayout(names); update() }
    featured.setOnClickListener { grid.tiles = initialSavedLayout(listOf(selected) + names.filter { it != selected }, true); update() }
    cancel.setOnClickListener { dialog.dismiss() }
    apply.setOnClickListener {
        val draft = grid.tiles.toMap()
        tools.isEnabled = false
        for (i in 0 until tools.childCount) tools.getChildAt(i).isEnabled = false
        grid.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        dialog.setCancelable(false)
        activity.lifecycleScope.launch {
            val saved = try {
                save(draft)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (!dialog.isShowing) return@launch
            if (saved) dialog.dismiss() else {
                hint.text = hint.context.getString(R.string.tv_could_not_save_this_layout_reopen_the_view_to_try_again)
                cancel.isEnabled = true
                tools.isEnabled = true
                dialog.setCancelable(true)
                cancel.requestFocus()
            }
        }
    }
    dialog.setOnKeyListener { _, key, event ->
        if (key == KeyEvent.KEYCODE_BACK && adjusting) {
            if (event.action == KeyEvent.ACTION_UP) finish(true)
            true
        } else false
    }
    dialog.setContentView(root)
    dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    dialog.window?.setLayout(-1, -1)
    dialog.show()
    buttons.getValue(selected).requestFocus()
    update()
}
