package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.opah.tv.data.MediaCategory
import app.opah.tv.data.MediaCheckRequired
import app.opah.tv.data.MediaMaintenance
import app.opah.tv.data.MediaScan
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun showMediaMaintenanceDialog(
    activity: ComponentActivity,
    dialog: Dialog,
    session: MediaMaintenance,
    track: (Job) -> Unit,
    confirmCleanup: (String, () -> Unit) -> Unit,
) {
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
        background = activity.nativeGlassPanelBackground(strong = true)
    }
    fun text(label: String) = TextView(activity).apply {
        text = label
        setTextColor(NativeTheme.palette.text)
        panel.addView(this)
    }
    fun button(label: String) = Button(activity).apply {
        text = label
        isAllCaps = false
        panel.addView(this)
    }
    text("Check media files").textSize = 20f
    text("Choose what Frigate should check for unlinked files")
    val checks = MediaCategory.entries.associateWith { type ->
        CheckBox(activity).apply {
            text = type.label
            isChecked = type == MediaCategory.EXPORTS
            panel.addView(this)
        }
    }
    val message = text("Checking the server").apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    val scan = button("Check selected files")
    val clean = button("Review cleanup")
    val refresh = button("Check current job")
    val leave = button("Close")
    var result: MediaScan? = null
    var busy = false
    fun selected() = checks.filterValues { it.isChecked }.keys
    fun update() {
        checks.values.forEach { it.isEnabled = !busy }
        scan.isEnabled = !busy && selected().isNotEmpty()
        refresh.isEnabled = !busy
        val job = result
        clean.visibility = if (!busy && job?.canClean == true && job.categories == selected()) View.VISIBLE else View.GONE
        leave.text = if (busy) "Leave running" else "Close"
    }
    fun describe(job: MediaScan): String {
        val name = if (job.dry) "Media check" else "Cleanup"
        return when {
            job.running -> name + " is " + job.status + " on Frigate"
            job.status == "failed" -> name + " failed on Frigate"
            job.status == "cancelled" -> name + " was cancelled on Frigate"
            else -> buildList {
                val whenDone = job.completedAt?.let { DateFormat.getDateTimeInstance().format(Date((it * 1000).toLong())) }
                add(if (whenDone == null) name else name + " • " + whenDone)
                for (type in job.categories) {
                    val counts = job.results[type]
                    add(when {
                        counts == null -> type.label + " • No result available"
                        counts.stopped -> type.label + " • Frigate stopped this check"
                        job.dry -> type.label + " • Checked " + counts.checked + " • Unlinked " + counts.found
                        else -> type.label + " • Checked " + counts.checked + " • Removed " + counts.removed
                    })
                }
            }.joinToString("\n")
        }
    }
    fun runOperation(operation: suspend () -> MediaScan?) {
        if (busy || !dialog.isShowing) return
        busy = true
        result = null
        message.text = message.context.getString(R.string.tv_checking_the_server)
        update()
        track(activity.lifecycleScope.launch {
            try {
                var job = operation()
                while (dialog.isShowing && job != null && job.running) {
                    message.text = describe(job)
                    delay(1500)
                    job = session.status(job.id)
                }
                if (dialog.isShowing) {
                    result = job
                    message.text = job?.let(::describe) ?: "No current media check"
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MediaCheckRequired) {
                if (dialog.isShowing) message.text = message.context.getString(R.string.tv_run_a_new_media_check_before_requesting_cleanup)
            } catch (_: Exception) {
                if (dialog.isShowing) message.text = message.context.getString(R.string.tv_could_not_confirm_the_server_result_check_the_current_job_before_starting_again)
            } finally {
                busy = false
                if (dialog.isShowing) update()
            }
        })
    }
    checks.values.forEach { it.setOnCheckedChangeListener { _, _ -> update() } }
    scan.setOnClickListener {
        val types = selected()
        runOperation { session.start(types) }
    }
    clean.setOnClickListener {
        val reviewed = result ?: return@setOnClickListener
        val total = reviewed.results.values.sumOf { it.found }
        val names = reviewed.categories.joinToString(", ") { it.label }
        confirmCleanup(names + " • " + total + " unlinked • Frigate checks again, so the number may change") {
            if (selected() == reviewed.categories) runOperation { session.start(reviewed.categories, reviewed) }
        }
    }
    refresh.setOnClickListener { runOperation(session::current) }
    leave.setOnClickListener { dialog.dismiss() }
    dialog.setContentView(ScrollView(activity).apply { addView(panel) })
    dialog.show()
    dialog.window?.setLayout(activity.dp(535), (activity.resources.displayMetrics.heightPixels * 0.85).toInt())
    runOperation(session::current)
}
