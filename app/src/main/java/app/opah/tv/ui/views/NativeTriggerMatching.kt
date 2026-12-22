package app.opah.tv.ui.views

import app.opah.tv.data.MatchReview
import app.opah.tv.data.MatchState
import app.opah.tv.data.SemanticTriggerEntry
import app.opah.tv.data.TriggerDraft
import app.opah.tv.data.TriggerMatching
import java.math.BigDecimal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeTriggerMatching(
    private val service: TriggerMatching, private val camera: String, private val scope: CoroutineScope,
    private val active: () -> Boolean, private val choose: (String,String,List<Triple<String,String,String>>,(String) -> Unit) -> Unit,
    private val enter: (String,String,String,(String) -> Unit) -> Unit, private val note: (String) -> Unit,
    private val formatTime: (Double) -> String,
) {
    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not check the matching settings • Check pending changes on this camera") }
        }
    }

    fun open(item: SemanticTriggerEntry?, replacement: TriggerDraft?) = run {
        val pending = service.pending()
        if (!active()) return@run
        if (pending != null) { result(pending); return@run }
        if (item != null) {
            if (item.active?.enabled == false && item.verified) edit(item,replacement)
            else note("Turn the trigger off before editing its matching settings")
            return@run
        }
        if (replacement == null) { note("No matching change is waiting on this camera"); return@run }
        val matches = service.choices(if (replacement.imageTime == null) "description" else "thumbnail")
        if (!active()) return@run
        if (matches.isEmpty()) note("Turn off a trigger with this reference type before editing it")
        else choose("Choose a trigger",camera,matches.mapIndexed { i,row -> Triple(i.toString(),row.name,"Off") }) {
            it.toIntOrNull()?.let { i -> edit(matches[i],replacement) }
        }
    }

    private fun edit(item: SemanticTriggerEntry, replacement: TriggerDraft?) {
        val base = checkNotNull(item.active)
        form(item,replacement?.seed ?: base.data,replacement?.imageTime,base.threshold.movePointRight(2).stripTrailingZeros())
    }

    private fun form(item: SemanticTriggerEntry, seed: String, time: Double?, percent: BigDecimal, message: String = "") {
        if (!active()) return
        val image = item.active?.type == "thumbnail"
        val source = if (!image) seed else time?.let { "Selected object image • " + formatTime(it) } ?: "Current reference image"
        choose("Edit matching settings",listOf(camera,item.name,source,message).filter(String::isNotBlank).joinToString("\n"),buildList {
            add(Triple("threshold","Minimum similarity",percent.toPlainString()+"%"))
            if (!image) add(Triple("text","Matching text",seed))
            add(Triple("review","Review change",""))
            add(Triple("back","Cancel",""))
        }) { key -> when (key) {
            "threshold" -> enter("Minimum similarity","Enter a percentage greater than 0 and up to 100",percent.toPlainString()) {
                val value = it.trim().takeIf { text -> text.length in 1..12 }?.toBigDecimalOrNull()
                if (value == null || value <= BigDecimal.ZERO || value > BigDecimal(100) || value.scale() !in 0..8)
                    form(item,seed,time,percent,"Enter a percentage greater than 0 and up to 100")
                else form(item,seed,time,value.stripTrailingZeros())
            }
            "text" -> enter("Matching text","Describe the activity to match",seed) {
                val value = it.trim()
                if (value.isEmpty() || value.length > 1000 || value.any(Char::isISOControl)) form(item,seed,time,percent,"Enter a description of 1 to 1,000 characters")
                else form(item,value,null,percent)
            }
            "review" -> run {
                val review = service.prepare(item,seed,time,percent.movePointLeft(2))
                if (active()) result(review)
            }
        } }
    }

    private fun result(review: MatchReview) {
        if (!active()) return
        val edit = review.edit
        val label = when (review.state) {
            MatchState.READY -> "Save matching settings"
            MatchState.UNCONFIRMED -> "Reapply reference"
            MatchState.RULE_NEEDED -> "Finish saving camera settings"
            else -> null
        }
        val source = if (edit.type == "description") edit.seed else edit.time?.let { "Object image • " + formatTime(it) } ?: "Current reference image"
        val percent = edit.threshold.toBigDecimal().movePointRight(2).stripTrailingZeros().toPlainString()
        val detail = listOf(camera,edit.name,source,"Minimum similarity • $percent%",review.state.message).joinToString("\n")
        choose("Matching settings",detail,buildList {
            add(Triple("back",if (label == null) "Done" else "Go back",""))
            if (label != null) add(Triple("apply",label,""))
            if (review.pending) add(Triple("check","Check again",""))
            if (review.pending && (review.state == MatchState.CHANGED ||
                !edit.restoring && review.state in setOf(MatchState.UNCONFIRMED,MatchState.RULE_NEEDED)))
                add(Triple("restore","Review the camera’s saved values",""))
        }) { key -> when (key) {
            "apply" -> run { val updated = service.apply(review); if (active()) result(updated) }
            "check" -> open(null,null)
            "restore" -> run { val saved = service.reviewSavedValues(review); if (active()) result(saved) }
        } }
    }
}
