package app.opah.tv.ui.views

import app.opah.tv.data.CameraEnrollment
import app.opah.tv.data.CameraEnrollmentRequest
import app.opah.tv.data.CameraEnrollmentStatus
import app.opah.tv.data.cameraSourceAddress
import app.opah.tv.data.newCameraId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraEnrollment(private val service: CameraEnrollment, private val scope: CoroutineScope,
    private val active: () -> Boolean, private val choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    private val enter: (String, String, Boolean, (String) -> Unit) -> Unit, private val note: (String) -> Unit) {

    private fun run(block: suspend () -> Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Refresh the camera list, then check the saved addition in Frigate") }
        }
    }

    fun open() = run {
        val claim = service.pending()
        if (!active()) return@run
        if (claim == null) enter("Camera ID", "Use a short name such as front_door", false) { id ->
            val name = id.trim()
            if (newCameraId(name)) address(name) else note("Choose a camera ID using letters, numbers, underscores or dashes")
        } else checkRequest(claim)
    }

    private fun address(id: String) = run {
        val status = service.status(id,null)
        if (!active()) return@run
        if (status != CameraEnrollmentStatus.AVAILABLE) { note(status.message); return@run }
        enter("Camera stream address", "Enter the camera’s RTSP address, including its sign-in if required", true) { typed ->
            val source = typed.trim()
            if (!cameraSourceAddress(source,id)) note("Enter a complete RTSP or secure RTSP camera address")
            else choose("Add this camera?", id +
                "\nFrigate will use this camera for live video, detection and the server’s recording settings" +
                "\nAccounts with access to all cameras will see it after Frigate restarts",
                listOf(Triple("back","Go back",""), Triple("add","Add camera",""))) { action ->
                if (action == "add") run {
                    val result = service.add(id,source)
                    if (active()) note(result.message)
                }
            }
        }
    }

    private fun checkRequest(claim: CameraEnrollmentRequest) = run {
        val status = service.status(claim.id,claim)
        if (!active()) return@run
        val confirmed = status in setOf(CameraEnrollmentStatus.SAVED,CameraEnrollmentStatus.RUNNING)
        val label = if (confirmed) "Finish reviewing" else "Review unresolved request"
        choose(claim.id,status.message,listOf(Triple("close","Close",""), Triple("finish",label,""))) {
            if (it == "finish") {
                if (confirmed) forget(claim,status)
                else choose("Clear this TV’s request?", "Check the camera in Frigate first. Clearing this entry lets you begin a new addition",
                    listOf(Triple("back","Keep request",""), Triple("clear","Clear request",""))) { action ->
                    if (action == "clear") forget(claim,status)
                }
            }
        }
    }

    private fun forget(claim: CameraEnrollmentRequest, status: CameraEnrollmentStatus) = run {
        service.forget(claim,status)
        if (active()) note("Review finished")
    }
}
