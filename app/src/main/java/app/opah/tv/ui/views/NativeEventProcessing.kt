package app.opah.tv.ui.views

import app.opah.tv.data.EventProcessing
import app.opah.tv.data.EventProcessingKind
import app.opah.tv.data.EventProcessingReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeEventProcessing(
    private val service: EventProcessing, private val scope: CoroutineScope, private val camera: String,
    private val visible: () -> Boolean,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val feedback: (String) -> Unit,
) {
    fun open(review: EventProcessingReview, kind: EventProcessingKind?) {
        if (!visible()) return
        val receipt = review.receipt
        if (receipt != null) {
            val status = listOfNotNull(camera, review.status, review.event.description?.take(1000)?.takeIf(String::isNotBlank)).joinToString("\n")
            choose(receipt.kind.title, status, listOf(
                Triple("check", "Check again", ""), Triple("close", "Close", ""),
                Triple("clear", "Clear request from TV", ""),
            )) { key ->
                when (key) {
                    "check" -> run { open(service.review(), null) }
                    "clear" -> choose("Clear this request?", "This removes the reminder from this TV. Frigate may still be processing the activity",
                        listOf(Triple("keep", "Keep request", ""), Triple("clear", "Clear request", ""))) {
                        if (it == "clear") run {
                            val updated = service.clear(review)
                            if (updated.receipt != null) open(updated, null) else feedback("Request cleared from this TV")
                        } else open(review, null)
                    }
                }
            }
            return
        }
        if (kind == null || kind !in review.choices) {
            feedback("Activity details have changed • Open Edit details to review them")
            return
        }
        val source = when (kind) {
            EventProcessingKind.TRANSCRIBE -> "Frigate will transcribe this recording’s speech on the server"
            EventProcessingKind.SNAPSHOT -> "Frigate will send this snapshot to its ${review.provider} provider"
            EventProcessingKind.THUMBNAILS -> "Frigate will send this object's thumbnails to its ${review.provider} provider"
        }
        val previous = review.event.description?.takeIf(String::isNotBlank)?.let { "\nSaved description\n" + it.take(600) }.orEmpty()
        choose(kind.title, camera + "\n" + source + ". The result can replace the saved description" + previous,
            listOf(Triple("back", "Go back", ""), Triple("request", kind.title, ""))) {
            if (it == "request") run {
                val updated = service.start(review, kind)
                if (updated.receipt != null) open(updated, null)
                else feedback("The activity or provider changed • Open Edit details to review it")
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (visible()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (visible()) feedback("Could not check this activity • Reopen Edit details to check the saved description") }
        }
    }
}
