package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.AlertDialog
import android.app.Dialog
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import app.opah.tv.ui.MotionScanOptions
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun motionScanOptionsDialog(
    activity: ComponentActivity,
    options: MotionScanOptions,
    onApply: (MotionScanOptions) -> Unit,
): Dialog {
    val zone = TimeZone.getDefault()
    val display = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).apply { timeZone = zone }
    val offset = SimpleDateFormat("z (Z)", Locale.getDefault()).apply { timeZone = zone }
    fun timeLabel(seconds: Long): String {
        val date = Date(seconds * 1000)
        return display.format(date) + " " + offset.format(date)
    }

    var start = options.start
    var end = options.end
    var threshold = options.threshold
    var area = options.minAreaTenths
    val fields = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(16), 0, activity.dp(16), 0)
    }
    fun button() = Button(activity).apply {
        isAllCaps = false
        fields.addView(this)
    }
    val from = button()
    val to = button()
    val reset = button().apply { text = context.getString(R.string.tv_use_last_hour) }
    val sensitivity = button()
    val minArea = button()
    val parallel = CheckBox(activity).apply {
        text = context.getString(R.string.tv_scan_recording_segments_in_parallel)
        isChecked = options.parallel
        fields.addView(this)
    }
    val message = TextView(activity).apply {
        accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        fields.addView(this)
    }
    val dialog = AlertDialog.Builder(activity)
        .setTitle("Scan options")
        .setView(ScrollView(activity).apply { addView(fields) })
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Use options", null)
        .create()
    var activeChild: Dialog? = null
    fun show(childDialog: Dialog) {
        activeChild = childDialog
        childDialog.show()
    }
    fun update() {
        from.text = start?.let { "From " + timeLabel(it) } ?: "From one hour ago"
        to.text = end?.let { "Until " + timeLabel(it) } ?: "Until now"
        sensitivity.text = sensitivity.context.getString(R.string.motion_threshold_value, threshold)
        minArea.text = minArea.context.getString(R.string.motion_area_value, area / 10.0)
        val latest = end
        val valid = start?.let { earliest -> latest != null && earliest < latest } ?: (latest == null)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = valid
        message.text = if (valid) "" else "Choose an end after the start"
    }
    fun chooseTime(editStart: Boolean) {
        val now = System.currentTimeMillis() / 1000
        val original = if (editStart) start ?: now - 3600 else end ?: now
        fun accept(seconds: Long) {
            if (editStart) {
                start = seconds
                if (end == null) end = now
            } else {
                end = seconds
                if (start == null) start = now - 3600
            }
            update()
        }
        chooseRecordingTime(activity, original, zone, ::show,
            onSkippedTime = { message.text = message.context.getString(R.string.tv_the_clock_skips_that_time_choose_another_time) }, onTime = ::accept)
    }
    fun number(title: String, current: Int, limit: Int, percent: Boolean, apply: (Int) -> Unit) {
        val picker = NumberPicker(activity).apply {
            minValue = 1
            maxValue = limit
            value = current
            wrapSelectorWheel = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            if (percent) setFormatter { String.format(Locale.getDefault(), "%.1f%%", it / 10.0) }
        }
        show(AlertDialog.Builder(activity).setTitle(title).setView(picker)
            .setPositiveButton("Use value") { _, _ -> apply(picker.value); update() }
            .setNegativeButton("Cancel", null).create())
    }
    from.setOnClickListener { chooseTime(true) }
    to.setOnClickListener { chooseTime(false) }
    reset.setOnClickListener {
        start = null
        end = null
        update()
    }
    sensitivity.setOnClickListener { number("Difference threshold", threshold, 255, false) { threshold = it } }
    minArea.setOnClickListener { number("Minimum changed area", area, 1000, true) { area = it } }
    dialog.setOnShowListener {
        update()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            onApply(MotionScanOptions(start, end, threshold, area, parallel.isChecked))
            dialog.dismiss()
        }
        from.requestFocus()
    }
    // A camera or privacy change dismisses the parent even while a picker is open.
    dialog.window?.decorView?.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: android.view.View) = Unit
        override fun onViewDetachedFromWindow(view: android.view.View) { activeChild?.dismiss() }
    })
    return dialog
}
