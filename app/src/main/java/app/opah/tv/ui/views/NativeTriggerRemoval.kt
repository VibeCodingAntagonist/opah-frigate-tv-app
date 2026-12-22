package app.opah.tv.ui.views

import app.opah.tv.data.RemovalState
import app.opah.tv.data.SemanticTriggerEntry
import app.opah.tv.data.TriggerRemovalReview
import app.opah.tv.data.TriggerRemovals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeTriggerRemoval(
    private val service: TriggerRemovals, private val camera: String, private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
) {
    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not verify removal • Check pending removal before trying again") }
        }
    }

    fun open(item: SemanticTriggerEntry?) = run {
        val review = service.review(item)
        if (active()) {
            if (review == null) note("No removal is waiting on this camera") else show(review)
        }
    }

    private fun show(review: TriggerRemovalReview) {
        if (!active()) return
        val canRemove = review.state in setOf(RemovalState.READY,RemovalState.REFERENCE_ONLY)
        val detail = listOf(camera, review.request.name, review.state.message).joinToString("\n")
        choose(if (canRemove) "Remove this trigger?" else "Trigger removal", detail, buildList {
            add(Triple("back",if (canRemove) "Go back" else "Done",""))
            if (canRemove) add(Triple("remove",if (review.state == RemovalState.READY) "Remove trigger" else "Finish removing reference",""))
            if (review.pending) {
                add(Triple("check","Check again",""))
                add(Triple("dismiss","Dismiss this request on the TV",""))
            }
        }) { key ->
            when (key) {
                "remove" -> run { val updated = service.remove(review); if (active()) show(updated) }
                "check" -> open(null)
                "dismiss" -> choose("Dismiss this removal?", "Frigate keeps any remaining reference and camera rule",
                    listOf(Triple("back","Go back",""), Triple("dismiss","Dismiss request",""))) {
                    if (it == "dismiss") run { service.dismiss(review); if (active()) note("Removal request dismissed on this TV") }
                    else show(review)
                }
            }
        }
    }
}
