package app.opah.tv.ui.views

import app.opah.tv.data.CameraZone
import app.opah.tv.data.CameraZones
import app.opah.tv.data.ZoneEdit
import app.opah.tv.data.ZoneList
import app.opah.tv.data.editableConfigCamera
import app.opah.tv.data.model.MotionSearchPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraZones(
    private val service: CameraZones, private val scope: CoroutineScope, private val active: () -> Boolean,
    private val choose: (String,String,List<Triple<String,String,String>>,(String)->Unit)->Unit,
    private val enter: (String,String,String,(String)->Unit)->Unit,
    private val draw: (String,List<MotionSearchPoint>,(List<MotionSearchPoint>)->Unit)->Unit,
    private val protect: (ZoneList,String)->Unit, private val name: (String)->String, private val note: (String)->Unit,
) {
    private fun work(block: suspend ()->Unit) {
        scope.launch {
            try { if (active()) block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not confirm the zone settings • Check again before editing") }
        }
    }

    fun open(camera: String) = work { val data=service.read(camera); if (active()) list(data) }

    private fun list(data: ZoneList, message: String = "") {
        val rows=data.zones.values.sortedBy { it.display.lowercase() }
        choose("Zones",listOf(name(data.camera),message,if (data.mode==null) "Name parts of the picture where activity matters"
            else "Choose Default on Home before editing zones").filter(String::isNotBlank).joinToString("\n"),buildList {
            add(Triple("done","Done",""))
            if (data.mode==null) add(Triple("add","Add zone",""))
            add(Triple("refresh","Check again",""))
            rows.forEachIndexed { i,z -> add(Triple(i.toString(),z.display,if (z.enabled) "On" else "Off")) }
        }) { key -> when (key) {
            "refresh" -> open(data.camera)
            "add" -> enter("Zone name","Choose a name for this part of the picture","") { value ->
                val title=value.trim()
                if (!validName(title)) list(data,"Enter a name of 1 to 100 characters") else
                    enter("Zone ID","Frigate uses this ID in camera settings",title.lowercase().replace(Regex("[^a-z0-9_-]+"),"_").trim('_')) { id ->
                        if (id.length>100 || !editableConfigCamera(id) || id in data.cameraIds || id in data.zones)
                            list(data,"Choose an unused ID with letters, numbers, hyphens or underscores")
                        else draw(data.camera, emptyList()) { points ->
                            review(data,id,title,"Add a zone for all tracked objects • " + points.size + " points",ZoneEdit.Add(title,points))
                        }
                    }
            }
            else -> key.toIntOrNull()?.let(rows::getOrNull)?.let { zone(data,it) }
        } }
    }

    private fun validName(s: String) = s.isNotBlank() && s.length<=100 && s.none(Char::isISOControl)

    private fun zone(data: ZoneList, z: CameraZone, message: String = "") {
        val editable = z.agrees && z.savedSignature!=null && data.mode==null && editableConfigCamera(z.id)
        val objects = if (z.labels.isEmpty()) "All tracked objects" else z.labels.sorted().joinToString(", ")
        val uses = z.references.sorted().joinToString(", ")
        val detail=listOf(name(data.camera),message,"ID • " + z.id,if (z.enabled) "On" else "Off",objects,
            if (uses.isNotEmpty()) "Used by " + uses else "",
            if (data.mode!=null) "Choose Default on Home to edit" else if (!z.agrees) "Saved and current settings differ" else ""
        ).filter(String::isNotBlank).joinToString("\n")
        choose(z.display,detail,buildList {
            add(Triple("back","Back to zones",""))
            if (editable) {
                if (z.points.isNotEmpty()) add(Triple("shape","Edit shape",if (z.calibrated) "Moving the boundary affects speed estimates" else "Move points on the picture"))
                add(Triple("name","Rename zone",""))
                add(Triple("enabled",if (z.enabled) "Turn off" else "Turn on",""))
                add(Triple("objects","Tracked objects",objects))
                add(Triple("inertia","Detections before entry",z.inertia.toString() + " consecutive frames"))
                if (!z.calibrated) add(Triple("time","Minimum time inside",z.loiteringSeconds.toString() + " seconds"))
                if (z.references.isEmpty()) add(Triple("remove","Remove zone",""))
            }
        }) { key -> when (key) {
            "back" -> list(data)
            "shape" -> draw(data.camera,z.points) { points ->
                if (z.calibrated && points.size!=4) zone(data,z,"A zone with distance measurements needs four corners")
                else review(data,z.id,z.display,"Change the boundary • " + points.size + " points" +
                    if (z.calibrated) "\nSaved distances will apply to the new edges" else "",ZoneEdit.Shape(points))
            }
            "name" -> enter("Zone name","Choose the name shown for this zone",z.display) { raw ->
                val value=raw.trim()
                if (!validName(value)) zone(data,z,"Enter a name of 1 to 100 characters")
                else review(data,z.id,z.display,z.display+" → "+value,ZoneEdit.Rename(value))
            }
            "enabled" -> review(data,z.id,z.display,(if (z.enabled) "Turn off this zone" else "Turn on this zone") +
                if (uses.isEmpty()) "" else "\nUsed by "+uses,ZoneEdit.Enabled(!z.enabled))
            "objects" -> labels(data,z,z.labels)
            "inertia","time" -> {
                val frames=key=="inertia"
                enter(if (frames) "Detections before entry" else "Minimum time inside",
                    if (frames) "Enter the number of consecutive frames" else "Enter seconds • Use 0 for immediate entry",
                    (if (frames) z.inertia else z.loiteringSeconds).toString()) { raw ->
                    val value=raw.trim().toIntOrNull()
                    if (value==null || value < (if (frames) 1 else 0)) zone(data,z,"Enter a valid whole number")
                    else review(data,z.id,z.display,if (frames) "Enter after " + value + " consecutive frames" else "Wait " + value + " seconds before entry",
                        if (frames) ZoneEdit.Frames(value) else ZoneEdit.Dwell(value))
                }
            }
            "remove" -> protect(data,z.id)
        } }
    }

    private fun labels(data: ZoneList,z: CameraZone,selected: Set<String>) {
        val options=data.labels.sorted()
        choose("Tracked objects",if (selected.isEmpty()) "All tracked objects" else selected.sorted().joinToString(", "),buildList {
            add(Triple("save","Review changes",""))
            add(Triple("all","All tracked objects",""))
            add(Triple("back","Cancel",""))
            options.forEachIndexed { i,label -> add(Triple(i.toString(),label,if (label in selected) "Selected" else "")) }
        }) { key -> when (key) {
            "save" -> review(data,z.id,z.display,"Track " + if (selected.isEmpty()) "all objects" else selected.sorted().joinToString(", "),ZoneEdit.Labels(selected))
            "all" -> labels(data,z,emptySet())
            "back" -> zone(data,z)
            else -> key.toIntOrNull()?.let(options::getOrNull)?.let { label -> labels(data,z,if (label in selected) selected-label else selected+label) }
        } }
    }

    fun removal(reviewed: ZoneList,id: String) = work {
        val fresh=service.read(reviewed.camera)
        if (!active()) return@work
        val z=fresh.zones[id]
        if (z==null || z!=reviewed.zones[id] || fresh.account!=reviewed.account || fresh.mode!=null || z.references.isNotEmpty())
            list(fresh,"The zone settings changed • Review the current zone")
        else review(fresh,id,z.display,"Future activity will no longer enter this zone",ZoneEdit.Remove)
    }

    private fun review(data: ZoneList,id: String,title: String,detail: String,change: ZoneEdit) {
        choose(if (change==ZoneEdit.Remove) "Remove zone?" else "Save zone?",
            listOf(name(data.camera),title,detail,"Applies to this camera now").joinToString("\n"),
            listOf(Triple("back","Go back",""),Triple("apply",if (change==ZoneEdit.Remove) "Remove zone" else "Save changes",""))) { key ->
            if (key=="back") data.zones[id]?.let { zone(data,it) } ?: list(data)
            else work {
                val (result,message)=service.save(data,id,change)
                if (active()) result.zones[id]?.let { zone(result,it,message) } ?: list(result,message)
            }
        }
    }
}
