package app.opah.tv.ui.views

import app.opah.tv.R
import android.app.Dialog
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import app.opah.tv.data.CameraWatchDraft
import app.opah.tv.data.CameraWatchJob
import app.opah.tv.data.VisualWatch
import app.opah.tv.data.WatchOptions
import app.opah.tv.data.WatchResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal fun showVisualWatchDialog(
    activity: ComponentActivity,
    dialog: Dialog,
    service: VisualWatch,
    name: (String) -> String,
    draft: (WatchOptions, (CameraWatchDraft) -> Unit) -> Unit,
    confirmCancel: (CameraWatchJob, () -> Unit) -> Unit,
    track: (Job) -> Unit,
) {
    val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
        background = activity.nativeGlassPanelBackground(strong = true)
    }
    fun label(initial: String) = TextView(activity).apply {
        text = initial
        setTextColor(NativeTheme.palette.text)
        panel.addView(this)
    }
    label("Watch for…").textSize = 22f
    val title = label("Checking Frigate")
    val detail = label("")
    val note = label("")
    val buttons = LinearLayout(activity).also(panel::addView)
    fun button(key: String, value: String) = Button(activity).apply {
        tag = "watch:$key"
        text = value
        isAllCaps = false
        buttons.addView(this)
    }
    val close = button("close", "Close").apply { setOnClickListener { dialog.dismiss() } }
    val create = button("new", "Set up a watch")
    val cancel = button("cancel", "Cancel server watch")
    var displayed: CameraWatchJob? = null
    var options: WatchOptions? = null
    var job: Job? = null
    fun render(value: CameraWatchJob?) {
        displayed = value
        val state = when (value?.status) {
            "success" -> "Condition met"
            "failed" -> "Watch ended"
            "cancelled", "canceled" -> "Cancelled"
            "queued", "pending" -> "Waiting to start"
            "running" -> "Watching"
            else -> ""
        }
        title.text = value?.let { name(it.camera) + " • " + state } ?: "No watch is running"
        detail.text = value?.let { listOf(it.condition, it.message).filter(String::isNotBlank).joinToString("\n") }.orEmpty()
        create.visibility = if (value?.running != true && options?.cameras?.isNotEmpty() == true) View.VISIBLE else View.GONE
        cancel.visibility = if (value?.running == true) View.VISIBLE else View.GONE
        close.text = if (value?.running == true) "Leave running" else "Close"
    }
    fun monitor(operation: (suspend () -> WatchResult)? = null) {
        job?.cancel()
        create.visibility = View.GONE
        cancel.visibility = View.GONE
        job = activity.lifecycleScope.launch {
            var written = false
            var reconnecting = false
            while (dialog.isShowing) {
                try {
                    if (options == null) options = service.options()
                    if (operation != null && !written) {
                        written = true
                        val result = operation()
                        note.text = result.note
                        render(result.job)
                    } else {
                        render(service.current())
                        if (reconnecting) note.text = ""
                    }
                    reconnecting = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    reconnecting = true
                    displayed = null
                    title.text = title.context.getString(R.string.tv_could_not_check_the_server_watch)
                    detail.text = ""
                    note.text = if (written) "Rechecking the server result" else ""
                    cancel.visibility = View.GONE
                    create.visibility = View.GONE
                    close.text = close.context.getString(R.string.tv_close)
                }
                delay(2000)
            }
        }.also(track)
    }
    create.setOnClickListener {
        val available = options ?: return@setOnClickListener
        draft(available) { requested ->
            if (dialog.isShowing) monitor { service.start(requested, available.provider) }
        }
    }
    cancel.setOnClickListener {
        val reviewed = displayed ?: return@setOnClickListener
        confirmCancel(reviewed) { if (dialog.isShowing) monitor { service.cancel(reviewed) } }
    }
    dialog.setContentView(panel)
    dialog.show()
    dialog.window?.setLayout(activity.dp(540), android.view.WindowManager.LayoutParams.WRAP_CONTENT)
    close.requestFocus()
    monitor()
}

internal fun editVisualWatch(
    options: WatchOptions,
    name: (String) -> String,
    choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    enter: (String, (String) -> Unit) -> Unit,
    submit: (CameraWatchDraft) -> Unit,
) {
    val initial = options.cameras.firstOrNull() ?: return
    fun edit(draft: CameraWatchDraft, hint: String = "") {
        val camera = options.cameras.single { it.id == draft.camera }
        val choices = buildList {
            add(Triple("camera", "Camera", name(camera.id)))
            add(Triple("condition", "Watch for", draft.condition.ifBlank { "Describe what should happen" }))
            add(Triple("duration", "Time limit", "${draft.minutes} min"))
            if (camera.labels.isNotEmpty()) add(Triple("label", "Object", draft.labels.firstOrNull() ?: "Any object"))
            if (camera.zones.isNotEmpty()) add(Triple("zone", "Zone", draft.zones.firstOrNull() ?: "Anywhere"))
            if (draft.condition.isNotBlank()) add(Triple("start", "Start watch", "Continue on Frigate after leaving this screen"))
        }
        val disclosure = "Frigate can send camera images and your condition to its ${options.provider} provider"
        choose("Set up a watch", hint.ifBlank { disclosure }, choices) { key ->
            when (key) {
                "camera" -> choose("Watch camera", "", options.cameras.mapIndexed { index, item -> Triple(index.toString(), name(item.id), "") }) {
                    edit(draft.copy(camera = options.cameras[it.toInt()].id, labels = emptyList(), zones = emptyList()))
                }
                "condition" -> enter(draft.condition) { value ->
                    if (value.isNotBlank() && value.length <= 240 && value.none(Char::isISOControl)) edit(draft.copy(condition = value))
                    else edit(draft, "Enter a condition of 1 to 240 characters")
                }
                "duration" -> choose("Time limit", "", listOf(1,5,15,60).map { Triple(it.toString(), "$it min", "") }) {
                    edit(draft.copy(minutes = it.toInt()))
                }
                "label", "zone" -> {
                    val isLabel = key == "label"
                    val names = if (isLabel) camera.labels else camera.zones
                    val rows = listOf(Triple("any", if (isLabel) "Any object" else "Anywhere", "")) +
                        names.mapIndexed { i, text -> Triple(i.toString(), text, "") }
                    choose(if (isLabel) "Object" else "Zone", "", rows) {
                        val selected = it.toIntOrNull()?.let(names::getOrNull)?.let(::listOf).orEmpty()
                        edit(if (isLabel) draft.copy(labels = selected) else draft.copy(zones = selected))
                    }
                }
                "start" -> submit(draft)
            }
        }
    }
    edit(CameraWatchDraft(initial.id, "", 5))
}
