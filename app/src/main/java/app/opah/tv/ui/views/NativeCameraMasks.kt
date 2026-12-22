package app.opah.tv.ui.views

import app.opah.tv.data.CameraMask
import app.opah.tv.data.CameraMaskList
import app.opah.tv.data.CameraMasks
import app.opah.tv.data.CameraMaskTarget
import app.opah.tv.data.MaskChange
import app.opah.tv.data.editableConfigCamera
import app.opah.tv.data.cameraPolygonCoordinates
import app.opah.tv.data.cameraPolygonVertices
import app.opah.tv.data.model.MotionSearchPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraMasks(
    private val service: CameraMasks, private val scope: CoroutineScope, private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String, String, String>>, (String) -> Unit) -> Unit,
    private val enter: (String, String, String, (String) -> Unit) -> Unit,
    private val draw: (String, List<MotionSearchPoint>, (List<MotionSearchPoint>) -> Unit) -> Unit,
    private val protectRemoval: (CameraMaskList, String) -> Unit,
    private val cameraName: (String) -> String, private val note: (String) -> Unit,
) {
    private fun work(action: suspend () -> Unit) {
        scope.launch {
            try { if (active()) action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not verify the camera masks • Check again before editing") }
        }
    }

    fun open(camera: String, target: CameraMaskTarget) = work {
        val data = service.read(camera,target)
        if (active()) list(data)
    }

    fun chooseObjects(camera: String) = work {
        val all = service.read(camera,CameraMaskTarget.Objects())
        if (!active()) return@work
        val labels = all.objectLabels.sorted()
        choose("Object masks",cameraName(camera) + " • Choose which detections to filter",
            listOf(Triple("all","All tracked objects","")) + labels.mapIndexed { i, label -> Triple(i.toString(),label,"") }
        ) { key ->
            if (key == "all") list(all) else key.toIntOrNull()?.let(labels::getOrNull)?.let { open(camera,CameraMaskTarget.Objects(it)) }
        }
    }

    private fun list(data: CameraMaskList, message: String = "") {
        val items = data.entries.values.sortedBy { it.display.lowercase() }
        val detail = listOfNotNull(cameraName(data.camera),data.target.objectScope,message,
            if (data.activeMode != null) "Choose Default on Home before editing camera masks"
            else if (data.target is CameraMaskTarget.Objects) "Ignore detections whose bottom center falls in a masked area"
            else "Frigate ignores motion in these parts of the picture").filter(String::isNotBlank).joinToString("\n")
        choose(data.target.title,detail,buildList {
            add(Triple("done","Done",""))
            if (data.activeMode == null) add(Triple("add","Add " + data.target.noun,""))
            add(Triple("refresh","Check again",""))
            items.forEachIndexed { i, mask -> add(Triple(i.toString(),mask.display,
                if (mask.savedSignature == null && mask.inherited) "Inherited" else if (mask.enabled == true) "On" else "Off")) }
        }) { key -> when (key) {
            "refresh" -> open(data.camera,data.target)
            "add" -> enter("Mask name","Choose a name for this part of the picture","") { raw -> create(data,raw.trim()) }
            else -> key.toIntOrNull()?.let { show(data,items[it]) }
        } }
    }

    private fun validLabel(name: String) = name.isNotBlank() && name.length <= 100 && name.none(Char::isISOControl)

    private fun create(data: CameraMaskList, name: String) {
        if (!validLabel(name)) { list(data,"Enter a name of 1 to 100 characters"); return }
        val suggested = name.lowercase().replace(Regex("[^a-z0-9_-]+"),"_").trim('_')
        enter("Mask ID","Frigate uses this ID in its camera settings",suggested) { entered ->
            val id = entered.trim()
            when {
                id.length > 100 || !editableConfigCamera(id) -> list(data,"Use letters, numbers, underscores or hyphens for the mask ID")
                id in data.entries || id in data.otherMaskIds -> list(data,"This camera already has that mask ID")
                else -> draw(data.camera, emptyList()) { points ->
                    review(data,id,name,"Add an enabled mask with " + points.size + " points",MaskChange.Add(name,cameraPolygonCoordinates(points)))
                }
            }
        }
    }

    private fun show(data: CameraMaskList, mask: CameraMask, message: String = "") {
        val editable = data.activeMode == null && editableConfigCamera(mask.id) && mask.savedSignature != null && mask.agrees
        val detail = listOfNotNull(cameraName(data.camera),data.target.objectScope,message,"ID • " + mask.id,
            if (mask.enabled == true) "Enabled" else "Off", when {
                data.activeMode != null -> "Choose Default on Home to edit"
                mask.savedSignature == null && mask.inherited -> "Inherited from a broader setting"
                !mask.agrees -> "Saved and current mask settings differ"
                else -> ""
            }).filter(String::isNotBlank).joinToString("\n")
        choose(mask.display,detail,buildList {
            add(Triple("back","Back to masks",""))
            if (editable) {
                mask.polygons.forEachIndexed { i, polygon ->
                    if (cameraPolygonVertices(polygon,data.width,data.height) != null)
                        add(Triple("draw:"+i,if (mask.polygons.size == 1) "Edit shape" else "Edit shape " + (i+1),"Move points on the camera picture"))
                }
                add(Triple("rename","Rename mask",""))
                add(Triple("enable",if (mask.enabled == true) "Turn off" else "Turn on",""))
                add(Triple("remove","Remove camera mask",if (mask.inherited) "Return to server defaults" else ""))
            }
        }) { key -> when {
            key == "back" -> list(data)
            key == "rename" -> enter("Mask name","Choose the name shown for this mask",mask.display) { raw ->
                val name = raw.trim()
                if (!validLabel(name)) show(data,mask,"Enter a name of 1 to 100 characters")
                else review(data,mask.id,mask.display,mask.display + " → " + name,MaskChange.Rename(name))
            }
            key == "enable" -> review(data,mask.id,mask.display,(if (mask.enabled == true) "Turn off this " else "Turn on this ") + data.target.noun,MaskChange.Enable(mask.enabled != true))
            key == "remove" -> protectRemoval(data,mask.id)
            key.startsWith("draw:") -> {
                val i = key.substringAfter(':').toInt()
                val points = cameraPolygonVertices(mask.polygons[i],data.width,data.height) ?: return@choose
                draw(data.camera,points) { result ->
                    review(data,mask.id,mask.display,"Change the masked area • " + result.size + " points",MaskChange.Draw(i,cameraPolygonCoordinates(result)))
                }
            }
        } }
    }

    fun removal(reviewed: CameraMaskList, id: String) = work {
        val fresh = service.read(reviewed.camera,reviewed.target)
        if (!active()) return@work
        val mask = fresh.entries[id]
        if (mask == null || mask != reviewed.entries[id] || fresh.account != reviewed.account || fresh.activeMode != null) list(fresh,"The camera settings changed • Review the current mask")
        else review(fresh,id,mask.display,if (mask.inherited) "Remove the camera setting and use the inherited mask"
            else if (fresh.target is CameraMaskTarget.Objects) "Allow matching detections in this area again"
            else "Frigate will check this area for motion again",MaskChange.Remove)
    }

    private fun review(data: CameraMaskList, id: String, name: String, detail: String, change: MaskChange) {
        choose((if (change == MaskChange.Remove) "Remove " else "Save ") + data.target.noun + "?",
            listOfNotNull(cameraName(data.camera),data.target.objectScope,name,detail,"Applies to this camera now").joinToString("\n"),
            listOf(Triple("back","Go back",""),Triple("apply",if (change == MaskChange.Remove) "Remove mask" else "Save changes",""))) { key ->
            if (key == "back") data.entries[id]?.let { show(data,it) } ?: list(data)
            else work {
                val (result,message) = service.save(data,id,change)
                if (active()) result.entries[id]?.let { show(result,it,message) } ?: list(result,message)
            }
        }
    }
}
