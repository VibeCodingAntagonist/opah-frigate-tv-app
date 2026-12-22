package app.opah.tv.ui.views

import app.opah.tv.data.ManagedRenditions
import app.opah.tv.data.TvRenditionReview
import app.opah.tv.data.TvRenditionStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeManagedRenditions(
    private val scope: CoroutineScope,
    private val service: ManagedRenditions,
    private val active: () -> Boolean,
    private val name: (String) -> String,
    private val choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    private val protect: (() -> Unit) -> Unit,
    private val play: suspend (String, String) -> Unit,
) {
    private fun work(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not confirm the stream • Reopen this camera to check the saved and running settings") }
        }
    }

    fun open() = work {
        val ids = service.cameras()
        if (!active()) return@work
        if (ids.isEmpty()) { note("No enabled cameras are available"); return@work }
        choose("TV-compatible streams", "Choose a source camera", ids.mapIndexed { index, id ->
            Triple(index.toString(),name(id),"")
        }) { index -> work { show(service.review(ids[index.toInt()])) } }
    }

    private fun show(review: TvRenditionReview) {
        if (!active()) return
        val settings = review.claim?.let { " • H.264 " + it.width + " × " + it.height + " • AAC audio" }.orEmpty()
        val rows = buildList {
            add(Triple("done","Done",""))
            if (review.status == TvRenditionStatus.NEW) add(Triple("create","Create TV-compatible stream",""))
            if (review.status == TvRenditionStatus.READY) add(Triple("play","Play TV stream","Use this camera's converted stream"))
            if (review.canRemove) add(Triple("remove","Remove TV stream","Keep the original camera stream"))
            if (review.status in setOf(TvRenditionStatus.REMOVED,TvRenditionStatus.UNCONFIRMED)) add(Triple("clear","Clear local request",""))
            add(Triple("check","Check again","Read saved and running settings"))
        }
        choose(name(review.camera),review.status.message + settings,rows) { key ->
            when (key) {
                "check" -> work { show(service.review(review.camera)) }
                "play" -> work { if (service.review(review.camera).status == TvRenditionStatus.READY && active())
                    play(review.camera, ManagedRenditions.alias(review.camera)) }
                "create" -> choose("Video size", "Frigate will convert " + name(review.camera) + " to H.264 with AAC audio",
                    ManagedRenditions.sizes.mapIndexed { index, size -> Triple(index.toString(), "${size.first} × ${size.second}", "") }) { index ->
                    val (width,height) = ManagedRenditions.sizes[index.toInt()]
                    choose("Create TV-compatible stream?", name(review.camera) + " • H.264 " + width + " × " + height +
                        " • AAC audio\nConversion uses extra server CPU while this stream plays. Restart Frigate after saving",
                        listOf(Triple("back","Go back",""),Triple("save","Save on Frigate",""))) {
                        if (it == "save") work { show(service.create(review,width,height)) } else show(review)
                    }
                }
                "remove" -> choose("Remove TV stream?", name(review.camera) + " • Restart Frigate after removing this converted stream",
                    listOf(Triple("back","Keep stream",""),Triple("remove","Remove converted stream",""))) {
                    if (it == "remove") protect { work { show(service.remove(review)) } } else show(review)
                }
                "clear" -> choose("Clear local request?", "Frigate lists no saved or running stream for this request",
                    listOf(Triple("back","Go back",""),Triple("clear","Clear request from this TV",""))) {
                    if (it == "clear") work { service.clear(review); show(service.review(review.camera)) } else show(review)
                }
            }
        }
    }
}
