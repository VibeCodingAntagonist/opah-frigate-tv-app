package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.opah.tv.data.PlusFrame
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun showPlusFrameDialog(
    activity: ComponentActivity,
    dialog: Dialog,
    cameraLabel: String,
    selected: Double,
    prepare: suspend () -> PlusFrame,
    loadPicture: suspend (PlusFrame) -> Bitmap?,
    track: (Job) -> Unit,
) {
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
        background = activity.nativeGlassPanelBackground(strong = true)
    }
    fun label(value: String) = TextView(activity).apply {
        text = value
        setTextColor(NativeTheme.palette.text)
        panel.addView(this)
    }
    label("Submit frame to Frigate+").textSize = 20f
    val time = SimpleDateFormat("MMM d, yyyy HH:mm:ss.SSS Z", Locale.getDefault()).format(Date(Math.round(selected * 1000)))
    label("$cameraLabel • $time")
    val picture = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        tag = "plus:frame"
        contentDescription = "Selected recording frame"
        panel.addView(this, -1, activity.dp(170))
    }
    val status = label("Checking the selected frame")
    val buttons = LinearLayout(activity).also(panel::addView)
    fun button(key: String, value: String) = Button(activity).apply {
        tag = key
        text = value
        isAllCaps = false
        buttons.addView(this)
    }
    val close = button("plus:close", "Close").apply { setOnClickListener { dialog.dismiss() } }
    val action = button("plus:confirm", "Send to Frigate+").apply { visibility = View.GONE }
    var frame: PlusFrame? = null
    var reviewedReceipt: String? = null
    fun showReceipt(receipt: String?) {
        reviewedReceipt = receipt
        status.text = when (receipt) {
            null -> "Your Frigate server will send this image to Frigate+"
            PlusFrame.ACCEPTED -> "Frigate confirmed that it sent this frame"
            else -> "Delivery is uncertain. Check this camera and time in Frigate+ before sending again"
        }
        action.text = if (receipt == null) "Send to Frigate+" else "I checked and the frame is missing"
        action.visibility = if (receipt == PlusFrame.ACCEPTED) View.GONE else View.VISIBLE
        action.isEnabled = true
        close.requestFocus()
    }
    fun runTask(block: suspend () -> Unit) {
        action.isEnabled = false
        track(activity.lifecycleScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (dialog.isShowing) {
                    picture.setImageDrawable(null)
                    action.visibility = View.GONE
                    status.text = (error as? app.opah.tv.data.FrameReviewUnavailable)?.message
                        ?: "Could not verify this frame or your access • Close and reopen to check"
                    close.requestFocus()
                }
            }
        })
    }
    action.setOnClickListener {
        val ready = frame ?: return@setOnClickListener
        val reviewed = reviewedReceipt
        if (reviewed == PlusFrame.ACCEPTED || !action.isEnabled) return@setOnClickListener
        runTask {
            val result = if (reviewed == null) {
                status.text = status.context.getString(R.string.tv_sending_this_frame)
                ready.submit()
            } else {
                ready.checkedMissing(reviewed)
                ready.receipt()
            }
            if (dialog.isShowing) showReceipt(result)
        }
    }
    dialog.setContentView(panel)
    dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    dialog.show()
    dialog.window?.setLayout(activity.dp(540), WindowManager.LayoutParams.WRAP_CONTENT)
    close.requestFocus()
    runTask {
        val ready = prepare()
        val bitmap = loadPicture(ready) ?: throw app.opah.tv.data.FrameReviewUnavailable("Frigate could not return a still for this moment")
        val receipt = ready.receipt()
        if (dialog.isShowing) {
            picture.setImageBitmap(bitmap)
            frame = ready
            showReceipt(receipt)
        }
    }
}
