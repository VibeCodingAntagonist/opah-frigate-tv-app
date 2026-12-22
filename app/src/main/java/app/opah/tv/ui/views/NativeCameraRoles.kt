package app.opah.tv.ui.views

import app.opah.tv.data.CameraRoleReview
import app.opah.tv.data.CameraRoles
import app.opah.tv.data.RoleDirectory
import app.opah.tv.data.editableCameraRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeCameraRoles(
    private val service: CameraRoles, private val scope: CoroutineScope, private val active: () -> Boolean,
    private val choose: (String,String,List<Triple<String,String,String>>,(String) -> Unit) -> Unit,
    private val enter: (String,String,String,(String) -> Unit) -> Unit,
    private val protect: (CameraRoleReview,Boolean) -> Unit,
    private val name: (String) -> String, private val note: (String) -> Unit,
) {
    private fun work(action: suspend () -> Unit) {
        scope.launch {
            try { if (active()) action() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not verify the current camera access • Check again before making changes") }
        }
    }

    fun open(message: String = ""): Unit = work {
        val directory = service.read()
        if (!active()) return@work
        val roles = directory.entries.values.toList()
        choose("Camera access roles",message.ifBlank { "Administrator and Viewer can use every camera\nCustom roles limit camera access" },
            listOf(Triple("done","Done",""),Triple("add","Add role",""),Triple("refresh","Check again","")) + roles.mapIndexed { i,role ->
                Triple(i.toString(),role.name,if (role.consistent && role.exists) cameraCount(role.running.orEmpty().size) else "Check settings")
            }) { key ->
            if (key == "refresh") open()
            else if (key == "add") add(directory)
            else key.toIntOrNull()?.let { show(roles[it]) }
        }
    }

    private fun cameraCount(n: Int) = if (n == 1) "1 camera" else "$n cameras"

    private fun add(directory: RoleDirectory) {
        enter("Role name","Use letters, numbers or underscores","") { raw ->
            val role = directory.review(raw.trim())
            when {
                !editableCameraRole(role.name) -> open("Choose a custom name using letters, numbers or underscores")
                role.exists || role.similarName || role.members.isNotEmpty() -> open("This role name is already in use")
                else -> protect(role,false)
            }
        }
    }

    private fun show(role: CameraRoleReview) {
        if (!active()) return
        val current = role.running.orEmpty()
        val lines = buildList {
            add(if (role.consistent) cameraCount(current.size) else "Saved and current camera access differ")
            add(if (role.members.size == 1) "1 local account" else "${role.members.size} local accounts")
            if (role.usesProxy) add("External sign-in may assign this role")
        }
        val rows = buildList {
            add(Triple("back","Back to roles",""))
            add(Triple("cameras","View camera access",""))
            if (role.members.isNotEmpty()) add(Triple("members","View local accounts",""))
            if (role.exists && role.consistent && editableCameraRole(role.name) && role.cameras.containsAll(current)) {
                add(Triple("edit","Edit camera access",""))
                if (role.canRemove) add(Triple("remove","Remove unused role",""))
            }
        }
        choose(role.name,lines.joinToString("\n"),rows) { key -> when (key) {
            "back" -> open()
            "edit","remove" -> protect(role,key == "remove")
            "members" -> choose("Local accounts",role.name,
                listOf(Triple("back","Back","")) + role.members.sorted().mapIndexed { i,user -> Triple(i.toString(),user,"") }) { show(role) }
            "cameras" -> {
                val ids = role.saved.orEmpty() + current
                choose("Camera access",role.name,listOf(Triple("back","Back","")) + ids.sorted().mapIndexed { i,id ->
                    Triple(i.toString(), if (id in role.cameras) name(id) else "Unavailable camera",
                        when { id !in current -> "Saved only"; id !in role.saved.orEmpty() -> "Current only"; else -> "Allowed" })
                }) { show(role) }
            }
        } }
    }

    fun edit(reviewed: CameraRoleReview, remove: Boolean) = work {
        val fresh = service.read().review(reviewed.name)
        if (!active()) return@work
        if (fresh != reviewed || !fresh.consistent) { open("This role changed • Review it again"); return@work }
        if (remove) {
            if (!fresh.canRemove) { open("Move assigned accounts and sign-in mappings before removing this role"); return@work }
            choose("Remove unused role?",fresh.name + "\nNo local accounts use this role",
                listOf(Triple("back","Go back",""),Triple("apply","Remove role",""))) {
                if (it == "apply") apply(fresh,null) else show(fresh)
            }
        } else select(fresh,fresh.saved.orEmpty(),0)
    }

    private fun select(role: CameraRoleReview, selected: Set<String>, page: Int) {
        if (!active()) return
        val cameras = role.cameras.sortedBy { name(it).lowercase() }.chunked(8)
        if (cameras.isEmpty()) { note("No cameras are available"); return }
        val rows = buildList {
            if (page > 0) add(Triple("previous","Previous cameras",""))
            for (id in cameras[page]) add(Triple("camera:"+id,name(id),if (id in selected) "Allowed" else "Off"))
            if (page + 1 < cameras.size) add(Triple("next","More cameras",""))
            if (selected.isNotEmpty()) add(Triple("review","Review camera access",""))
            add(Triple("cancel","Cancel",""))
        }
        choose("Choose cameras",role.name + " • " + cameraCount(selected.size),rows) { key -> when (key) {
            "previous" -> select(role,selected,page-1)
            "next" -> select(role,selected,page+1)
            "review" -> review(role,selected,page)
            "cancel" -> open()
            else -> key.removePrefix("camera:").let { id -> if (id in role.cameras)
                select(role,if (id in selected) selected-id else selected+id,page) }
        } }
    }

    private fun review(role: CameraRoleReview, selected: Set<String>, page: Int) {
        if (!active()) return
        val old = role.saved.orEmpty()
        val changes = (selected-old).sorted().map { name(it) to "Allow access" } + (old-selected).sorted().map { name(it) to "Remove access" }
        val detail = listOf(role.name, "Applies to accounts using this role as soon as Frigate saves it",
            "Local accounts affected • ${role.members.size}",
            if (role.usesProxy) "External sign-in accounts may also be affected" else "",
            "Add access to ${cameraCount((selected-old).size)} • Remove access from ${cameraCount((old-selected).size)}").filter(String::isNotBlank).joinToString("\n")
        choose("Save camera access?",detail,buildList {
            add(Triple("back","Go back",""))
            if (changes.isNotEmpty()) {
                add(Triple("changes","View camera changes",""))
                add(Triple("apply","Save camera access",""))
            }
        }) { key -> when (key) {
            "back" -> select(role,selected,page)
            "apply" -> apply(role,selected)
            "changes" -> choose("Camera changes",role.name,listOf(Triple("back","Back","")) +
                changes.mapIndexed { i,(camera,change) -> Triple(i.toString(),camera,change) }) { review(role,selected,page) }
        } }
    }

    private fun apply(role: CameraRoleReview, selected: Set<String>?) = work {
        val result = service.save(role,selected)
        if (active()) open(result)
    }
}
