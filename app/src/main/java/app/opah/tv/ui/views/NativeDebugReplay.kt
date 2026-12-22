package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.graphics.BitmapFactory
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.opah.tv.data.ActiveReplay
import app.opah.tv.data.DebugReplay
import app.opah.tv.data.ReplayOverlay
import app.opah.tv.data.ReplayRange
import app.opah.tv.data.ReplayResult
import app.opah.tv.data.ReplaySource
import app.opah.tv.ui.historyMomentLabel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun showDebugReplayDialog(
    activity: ComponentActivity,
    dialog: Dialog,
    access: DebugReplay,
    source: ReplaySource,
    displayName: (String) -> String,
    chooseOverlays: (Set<ReplayOverlay>, (ReplayOverlay) -> Unit) -> Unit,
    confirmStop: (String, () -> Unit) -> Unit,
    track: (Job) -> Unit,
) {
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
        background = activity.nativeGlassPanelBackground(strong = true)
    }
    fun text(value: String) = TextView(activity).apply {
        text = value
        setTextColor(NativeTheme.palette.text)
        panel.addView(this)
    }
    fun rangeLabel(range: ReplayRange) =
        displayName(range.camera) + " • " + historyMomentLabel(range.start) + " – " + historyMomentLabel(range.end)
    text("Debug this range").textSize = 20f
    text(when (source) {
        is ReplaySource.Recording -> rangeLabel(ReplayRange(source.camera, source.start.toDouble(), source.end.toDouble()))
        is ReplaySource.Clip -> displayName(source.camera) + " • " + source.item.name + " • " + historyMomentLabel(source.item.createdAt)
    })
    text("Frigate runs its detector again on this footage using a temporary camera")
    val status = text("Checking for a shared replay")
    val message = text("")
    val picture = ImageView(activity).apply {
        tag = "replay:frame"
        contentDescription = "Detector replay frame"
        scaleType = ImageView.ScaleType.FIT_CENTER
        visibility = View.GONE
        panel.addView(this, -1, activity.dp(160))
    }
    val controls = LinearLayout(activity).also(panel::addView)
    fun button(key: String, label: String) = Button(activity).apply {
        tag = key
        text = label
        isAllCaps = false
        controls.addView(this)
    }
    val start = button("replay:start", "Start replay")
    val overlay = button("replay:overlays", "Overlays")
    val stop = button("replay:stop", "Stop replay")
    val leave = button("replay:leave", "Close")
    var last: ActiveReplay? = null
    var selected = setOf(ReplayOverlay.BOXES)
    var poll: Job? = null
    var checked = false
    var busy = false
    fun display(value: ActiveReplay?) {
        if (value?.range != last?.range || value?.ready != true) {
            picture.setImageDrawable(null)
            picture.visibility = View.GONE
        }
        last = value
        status.text = when {
            !checked -> "Could not check the shared replay"
            value == null -> "No replay is running"
            value.ready -> "Live detector replay • " + rangeLabel(value.range)
            else -> "Frigate is preparing the replay • " + rangeLabel(value.range)
        }
        start.visibility = if (checked && value == null) View.VISIBLE else View.GONE
        stop.visibility = if (value != null) View.VISIBLE else View.GONE
        overlay.visibility = stop.visibility
        start.isEnabled = !busy
        stop.isEnabled = !busy
        leave.text = if (value != null) "Leave running" else "Close"
    }
    fun monitor(operation: (suspend () -> ReplayResult)? = null) {
        poll?.cancel()
        busy = operation != null
        start.isEnabled = false
        stop.isEnabled = false
        poll = activity.lifecycleScope.launch {
            try {
                operation?.invoke()?.let { message.text = it.message }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                message.text = message.context.getString(R.string.tv_could_not_confirm_the_request_checking_the_current_replay)
            } finally {
                busy = false
            }
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    while (dialog.isShowing) {
                        try {
                            val value = access.current()
                            checked = true
                            display(value)
                            if (value?.ready == true) {
                                val options = selected
                                val bytes = access.frame(value.range, options)
                                val image = bytes?.let { withContext(Dispatchers.Default) {
                                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                    BitmapFactory.decodeByteArray(it, 0, it.size, bounds)
                                    if (bounds.outHeight in 1..720 && bounds.outWidth in 1..4096) BitmapFactory.decodeByteArray(it, 0, it.size) else null
                                } }
                                if (options == selected) {
                                    picture.setImageBitmap(image)
                                    picture.visibility = if (image != null) View.VISIBLE else View.GONE
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            checked = false
                            display(null)
                        }
                        delay(if (last?.ready == true) 900L else 1800L)
                    }
                } finally {
                    picture.setImageDrawable(null)
                    picture.visibility = View.GONE
                }
            }
        }.also(track)
    }
    start.setOnClickListener { if (checked && last == null && !busy) monitor { access.start(source) } }
    stop.setOnClickListener {
        val reviewed = last?.range ?: return@setOnClickListener
        confirmStop(rangeLabel(reviewed)) { if (dialog.isShowing && !busy) monitor { access.stop(reviewed) } }
    }
    overlay.setOnClickListener {
        chooseOverlays(selected) { option ->
            selected = if (option in selected) selected - option else selected + option
            picture.setImageDrawable(null)
            picture.visibility = View.GONE
        }
    }
    leave.setOnClickListener { dialog.dismiss() }
    display(null)
    status.text = status.context.getString(R.string.tv_checking_for_a_shared_replay)
    dialog.setContentView(ScrollView(activity).apply { addView(panel) })
    dialog.show()
    dialog.window?.setLayout(activity.dp(620), (activity.resources.displayMetrics.heightPixels * .85).toInt())
    monitor()
}
