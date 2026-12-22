package app.opah.tv.ui.views

import app.opah.tv.data.TriggerAuthoring
import app.opah.tv.data.TriggerDraft
import app.opah.tv.data.TriggerProgress
import app.opah.tv.data.TriggerSaveState
import app.opah.tv.data.semanticTriggerActions
import app.opah.tv.data.triggerActionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeTriggerAuthoring(
    private val service: TriggerAuthoring, private val camera: String, private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    private val enter: (String,String,String,(String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    private val formatTime: (Double) -> String,
    private val useExisting: (TriggerDraft) -> Unit,
) {
    private val actions = mapOf("" to "Record matches") + semanticTriggerActions

    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not verify the trigger • Check saved requests before trying again") }
        }
    }

    fun open(draft: TriggerDraft?) = run {
        val pending = service.pending()
        if (!active()) return@run
        when {
            pending != null -> result(pending)
            draft == null -> note("No pending trigger request on this camera")
            !service.hasReferenceSource(draft) -> note("The selected object image is no longer available")
            else -> form(draft)
        }
    }

    private fun reference(draft: TriggerDraft) = draft.imageTime?.let { "Object image • " + formatTime(it) } ?: draft.seed
    private fun form(draft: TriggerDraft, message: String = "") {
        if (!active()) return
        val rows = buildList {
            add(Triple("name", "Trigger name", draft.name.ifBlank { "Choose a name" }))
            if (draft.imageTime == null) add(Triple("text", "Matching text", draft.seed))
            add(Triple("threshold","Minimum similarity", "${draft.percent}%"))
            add(Triple("action", "When activity matches", actions.getValue(draft.action.orEmpty())))
            add(Triple("enabled", "Trigger", if (draft.enabled) "On" else "Off"))
            add(Triple("review", "Review trigger", ""))
            add(Triple("existing","Use with an existing trigger",""))
            add(Triple("back", "Cancel", ""))
        }
        choose("Create activity trigger", listOf(camera, reference(draft), message).filter(String::isNotBlank).joinToString("\n"), rows) { key ->
            when (key) {
                "existing" -> useExisting(draft)
                "name" -> enter("Trigger name","Enter a name for this camera",draft.name) { name ->
                    if (name.isBlank() || name.trim().length > 80 || name.any(Char::isISOControl)) form(draft,"Enter a name of 1 to 80 characters")
                    else form(draft.copy(name = name.trim(),attributeKey = null))
                }
                "text" -> enter("Matching text", "Describe future activity to match",draft.seed) { text ->
                    if (text.isBlank() || text.trim().length > 1000 || text.any(Char::isISOControl)) form(draft,"Enter a description of 1 to 1,000 characters")
                    else form(draft.copy(seed = text.trim()))
                }
                "threshold" -> enter("Minimum similarity","Enter a percentage from 1 to 100",draft.percent.toString()) { input ->
                    val value = input.trim().toIntOrNull()
                    if (value == null || value !in 1..100) form(draft,"Enter a percentage from 1 to 100")
                    else form(draft.copy(percent = value))
                }
                "action" -> choose("When activity matches",camera,actions.map { Triple(it.key.ifEmpty { "record" },it.value,"") }) {
                    form(draft.copy(action = it.takeUnless { key -> key == "record" }))
                }
                "enabled" -> form(draft.copy(enabled = !draft.enabled))
                "review" -> if (runCatching { draft.validate() }.isFailure) form(draft,"Check the trigger name and matching text")
                    else review(draft.reviewed())
            }
        }
    }

    private fun review(draft: TriggerDraft) {
        choose("Save this trigger?", summary(draft),listOf(Triple("back","Go back",""),Triple("save","Save trigger",""))) {
            if (it == "save") run { val saved = service.create(draft); if (active()) result(saved) } else form(draft)
        }
    }

    private fun summary(draft: TriggerDraft) = listOf(camera, draft.name, reference(draft),
        "Minimum similarity • ${draft.percent}%", triggerActionSummary(setOfNotNull(draft.action),draft.attributeKey.orEmpty(),draft.name),
        if (draft.enabled) "On • Applies to future matches" else "Off • Future matches will take no action").joinToString("\n")

    private fun result(progress: TriggerProgress) {
        if (!active()) return
        val state = progress.state
        val items = buildList {
            add(Triple("done","Done",""))
            if (state == TriggerSaveState.NAME_IN_USE) add(Triple("name","Choose a different name",""))
            if (state == TriggerSaveState.REFERENCE_ONLY) add(Triple("save","Finish saving the camera rule",""))
            if (state == TriggerSaveState.MISSING) add(Triple("save","Try this request again",""))
            if (state in setOf(TriggerSaveState.MISSING, TriggerSaveState.REFERENCE_ONLY, TriggerSaveState.CONFLICT)) {
                add(Triple("check","Check again",""))
                add(Triple("dismiss","Dismiss this request on the TV",""))
            }
        }
        choose("Activity trigger", summary(progress.pending.draft) + "\n" + progress.message, items) { key ->
            when (key) {
                "name" -> form(progress.pending.draft)
                "check" -> open(null)
                "save" -> run { val saved = service.resume(progress); if (active()) result(saved) }
                "dismiss" -> choose("Dismiss this request?", "Frigate keeps any reference and camera settings already saved",
                    listOf(Triple("back","Go back",""),Triple("dismiss","Dismiss request",""))) {
                    if (it == "dismiss") run { service.dismiss(progress); if (active()) note("Request dismissed on this TV") } else result(progress)
                }
            }
        }
    }
}
