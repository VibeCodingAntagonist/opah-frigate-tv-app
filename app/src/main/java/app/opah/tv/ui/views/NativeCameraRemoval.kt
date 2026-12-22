package app.opah.tv.ui.views

import app.opah.tv.data.CameraRemoval
import app.opah.tv.data.CameraRemovalResult
import app.opah.tv.data.CameraRemovalReview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraRemoval(private val service: CameraRemoval, private val scope: CoroutineScope,
    private val active: () -> Boolean, private val choose: (String,String,List<Triple<String,String,String>>,(String)->Unit)->Unit,
    private val protect: (CameraRemovalReview) -> Unit, private val reopen: (String) -> Unit,
    private val cameraName: (String) -> String, private val note: (String) -> Unit) {

    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Refresh the camera list, then open Remove camera to check the result") }
        }
    }

    fun open(cameras: List<String>, confirmed: CameraRemovalReview?) = run {
        val pending = service.pending()
        if (pending != null) { result(service.status(pending)); return@run }
        if (!active()) return@run
        if (confirmed != null) {
            val fresh = service.review(confirmed.camera)
            if (fresh == confirmed && fresh.blocked == null) confirm(fresh)
            else if (active()) note("The camera or its permissions changed • Review it again")
        } else if (cameras.isEmpty()) note("No cameras are available to remove")
        else choose("Remove camera", "Choose the camera to review", cameras.map { Triple(it,cameraName(it),"") }) { camera ->
            run {
                val read = service.review(camera)
                if (!active()) return@run
                if (read.blocked != null) note(read.blocked)
                else choose(cameraName(camera), impact(read), listOf(Triple("keep","Keep camera",""),
                    Triple("review","Review removal",""))) { if (it == "review") protect(read) }
            }
        }
    }

    private fun impact(review: CameraRemovalReview) = buildList {
        add("Frigate will remove this camera from History and delete its events, Review items, previews, snapshots and triggers")
        add("Recording files can stay on disk. Check media files can find unlinked recordings")
        add("Frigate keeps exported videos, though they may disappear from this TV’s Clips list")
        if (review.keepsStream) add("The saved live stream will remain in Frigate’s configuration")
        if (review.roles.isNotEmpty()) add("Camera removed from roles • " + review.roles.joinToString(", "))
        if (review.removedRoles.isNotEmpty()) add("Unused roles removed • " + review.removedRoles.joinToString(", "))
    }.joinToString("\n")

    private fun confirm(review: CameraRemovalReview) {
        if (!active()) return
        choose("Remove " + cameraName(review.camera) + "?", impact(review),
            listOf(Triple("keep","Keep camera",""),Triple("remove","Remove camera",""))) {
            if (it == "remove") run { result(service.remove(review)) }
        }
    }

    private fun result(value: CameraRemovalResult) {
        if (!active()) { if (value.absent) reopen(value.request.camera); return }
        choose("Camera removal",value.message,listOf(Triple("close","Close",""),
            Triple("finish",if (value.absent) "Finish review" else "Review unresolved request",""))) { action ->
            if (action == "finish") {
                if (value.absent) finish(value)
                else choose("Clear this TV’s request?", "Check this camera in Frigate first. The removal may still finish",
                    listOf(Triple("keep","Keep request",""),Triple("clear","Clear request",""))) { if (it == "clear") finish(value) }
            }
        }
    }

    private fun finish(value: CameraRemovalResult) = run {
        service.finish(value)
        if (active()) note("Review finished")
    }
}
