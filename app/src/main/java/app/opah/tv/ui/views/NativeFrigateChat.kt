package app.opah.tv.ui.views

import androidx.core.view.isNotEmpty
import app.opah.tv.R
import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import app.opah.tv.data.ChatSetup
import app.opah.tv.data.ChatTarget
import app.opah.tv.data.ChatTurn
import app.opah.tv.data.FrigateChat
import app.opah.tv.data.network.OpahErrorCode
import app.opah.tv.data.network.toOpahFailure
import kotlinx.coroutines.*

internal class NativeFrigateChat(
    private val activity: ComponentActivity,
    private val dialog: Dialog,
    private val service: FrigateChat,
    private val setup: ChatSetup,
    private val enter: (String, (String) -> Unit) -> Unit,
    private val chooseQuestion: ((String) -> Unit) -> Unit,
    private val confirm: (() -> Unit) -> Unit,
    private val name: (String) -> String,
    private val formatDateTime: (Double) -> String,
    private val open: suspend (ChatTarget) -> Boolean,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turns = mutableListOf<ChatTurn>()
    private var operation: Job? = null
    private val panel = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(activity.dp(18), activity.dp(12), activity.dp(18), activity.dp(12))
        background = activity.nativeGlassPanelBackground(strong = true)
    }
    private val transcript = TextView(activity).apply {
        setTextColor(NativeTheme.palette.text)
        setTextIsSelectable(false)
    }
    private val note = TextView(activity).apply { setTextColor(NativeTheme.palette.text) }
    private val actions = LinearLayout(activity)
    private val links = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val linkScroll = ScrollView(activity).apply { addView(links); visibility = View.GONE }
    private var enabled = false
    private var receiving = false
    private var awaitingAccess = false
    private var checked = false
    private var question = ""

    private fun button(key: String, title: String, container: LinearLayout, clicked: () -> Unit) =
        Button(activity).apply {
            tag = "chat:$key"
            text = title
            isAllCaps = false
            setOnClickListener { clicked() }
            container.addView(this)
        }

    fun show(initiallyEnabled: Boolean) {
        enabled = initiallyEnabled
        panel.addView(TextView(activity).apply { text = context.getString(R.string.tv_ask_frigate); textSize = 22f; setTextColor(NativeTheme.palette.text) })
        panel.addView(ScrollView(activity).apply { addView(transcript); isFocusable = true },
            ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(125))
        panel.addView(note)
        panel.addView(actions)
        panel.addView(linkScroll, ViewGroup.LayoutParams.MATCH_PARENT, activity.dp(55))
        dialog.setContentView(panel)
        dialog.show()
        dialog.window?.setLayout(activity.dp(600), ViewGroup.LayoutParams.WRAP_CONTENT)
        controls()
        actions.getChildAt(0)?.requestFocus()
        scope.launch {
            while (isActive) {
                delay(5_000)
                try {
                    service.verify()
                    if (awaitingAccess) {
                        awaitingAccess = false
                        transcript.visibility = View.VISIBLE
                        if (links.isNotEmpty()) linkScroll.visibility = View.VISIBLE
                        controls()
                    }
                }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) {
                    if (!receiving || error.toOpahFailure().code != OpahErrorCode.TIMEOUT) {
                        dialog.dismiss()
                        return@launch
                    }
                    // A busy server may stall profile reads during inference. Keep the
                    // original request cancellable and hide its output until verified.
                    awaitingAccess = true
                    transcript.visibility = View.INVISIBLE
                    linkScroll.visibility = View.GONE
                }
            }
        }
    }

    fun close() {
        scope.cancel()
        turns.clear()
        transcript.text = ""
        links.removeAllViews()
        question = ""
    }

    private fun controls() {
        actions.removeAllViews()
        button("close", "Close", actions) { dialog.dismiss() }
        if (receiving) {
            button("stop", "Stop receiving", actions) {
                operation?.cancel()
                receiving = false
                note.text = note.context.getString(R.string.tv_stopped_receiving_frigate_may_already_have_used_a_tool)
                controls()
            }.requestFocus()
            return
        }
        if (awaitingAccess) return
        if (!enabled) {
            transcript.text = transcript.context.getString(R.string.chat_provider_notice, setup.provider)
            button("enable", "Enable chat", actions) { confirm {
                if (dialog.isShowing) scope.launch {
                    try { service.enable(setup); enabled = true; transcript.text = ""; controls() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { dialog.dismiss() }
                }
            } }
            return
        }
        button("question", "Question", actions) { chooseQuestion { sample ->
            if (dialog.isShowing) enter(sample.ifBlank { question }) { value ->
                if (!dialog.isShowing) return@enter
                if (value.isNotBlank() && value.length <= 500) {
                    question = value.trim()
                    note.text = question
                    controls()
                    actions.findViewWithTag<View>("chat:send")?.requestFocus()
                } else note.text = note.context.getString(R.string.tv_enter_a_question_of_1_to_500_characters)
            }
        } }
        if (question.isNotBlank()) button("send", "Send", actions, ::send)
        button("disable", "Turn off", actions) {
            scope.launch {
                try { service.disable(); dialog.dismiss() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { dialog.dismiss() }
            }
        }
        if (!checked) { checked = true; note.text = note.context.getString(R.string.chat_questions_provider, setup.provider) }
    }

    private fun send() {
        if (receiving || question.isBlank()) return
        val sent = question
        question = ""
        receiving = true
        links.removeAllViews()
        linkScroll.visibility = View.GONE
        controls()
        val previous = turns.takeLast(3).joinToString("\n\n") { it.question + "\n" + it.answer }
        val prefix = listOf(previous, sent).filter(String::isNotBlank).joinToString("\n\n") + "\n"
        transcript.text = prefix
        note.setText(R.string.tv_waiting_for_frigate_answer)
        operation = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var waiting = true
                val result = service.ask(setup, turns, sent) { answer ->
                    if (waiting) {
                        note.setText(R.string.tv_receiving_an_answer)
                        waiting = false
                    }
                    transcript.text = buildString { append(prefix); append(answer) }
                }
                turns.add(ChatTurn(sent, result.answer))
                if (turns.size > 4) turns.removeAt(0)
                note.text = note.context.getString(R.string.tv_answer_complete)
                service.targets(result.ids).forEach { target ->
                    button("event:" + target.id, name(target.camera) + " • " + formatDateTime(target.time), links) {
                        scope.launch {
                            try {
                                val current = service.targets(setOf(target.id)).singleOrNull()
                                if (current == target && open(target)) dialog.dismiss()
                                else note.text = note.context.getString(R.string.tv_this_recording_is_unavailable)
                            } catch (cancelled: CancellationException) { throw cancelled }
                            catch (_: Exception) { dialog.dismiss() }
                        }
                    }
                }
                if (links.isNotEmpty() && !awaitingAccess) linkScroll.visibility = View.VISIBLE
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) {
                try { service.verify() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { dialog.dismiss(); return@launch }
                note.text = note.context.getString(R.string.tv_answer_interrupted_check_frigate_before_repeating_an_action)
                links.removeAllViews()
            } finally {
                if (operation === coroutineContext[Job]) {
                    receiving = false
                    if (dialog.isShowing) controls()
                }
            }
        }
        operation?.start()
    }
}
