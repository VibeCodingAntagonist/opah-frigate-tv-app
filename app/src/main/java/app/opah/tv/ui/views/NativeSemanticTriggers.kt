package app.opah.tv.ui.views

import app.opah.tv.data.SemanticTriggerEntry
import app.opah.tv.data.SemanticTriggers
import app.opah.tv.data.editableTriggerId
import app.opah.tv.data.semanticTriggerActions
import app.opah.tv.data.triggerActionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class NativeSemanticTriggers(
    private val service: SemanticTriggers, private val camera: String, private val scope: CoroutineScope,
    private val active: () -> Boolean,
    private val choose: (String, String, List<Triple<String,String,String>>, (String) -> Unit) -> Unit,
    private val enter: (String, String, String, (String) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    private val pending: () -> Unit,
    private val remove: (SemanticTriggerEntry?) -> Unit,
    private val matching: (SemanticTriggerEntry?) -> Unit,
) {
    private fun work(task: suspend () -> Unit) {
        scope.launch {
            try { if (active()) task() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (active()) note("Could not check the triggers on Frigate") }
        }
    }

    fun open(message: String = "") = work {
        val entries = service.entries()
        if (!active()) return@work
        choose("Activity triggers", listOf(camera, message,
            if (entries.isEmpty()) "No triggers on this camera" else "").filter(String::isNotEmpty).joinToString("\n"),
            listOf(Triple("done","Done",""), Triple("pending","Check pending save",""),
                Triple("removal","Check pending removal",""),Triple("matching","Check pending matching change","")) + entries.mapIndexed { i, item ->
                Triple(i.toString(), item.name, item.status)
            }) { key -> when (key) {
                "pending" -> pending()
                "removal" -> remove(null)
                "matching" -> matching(null)
                else -> key.toIntOrNull()?.let { show(entries[it]) }
            } }
    }

    private fun show(item: SemanticTriggerEntry, message: String = "") {
        if (!active()) return
        val current = item.active ?: item.saved
        val actions = triggerActionSummary(current?.actions.orEmpty(), item.id, current?.displayName)
        val detail = listOfNotNull(camera, message.takeIf(String::isNotBlank), item.status,
            current?.let { if (it.type == "thumbnail") "Matches a reference image" else "Matches text • " + it.data.take(240) },
            current?.let { "Minimum similarity • " + it.threshold.movePointRight(2).stripTrailingZeros().toPlainString() + "%" },
            current?.let { actions }).joinToString("\n")
        val rows = buildList {
            add(Triple("back","Back to triggers",""))
            if (item.verified && editableTriggerId(item.id)) {
                add(Triple("toggle", if (current?.enabled == true) "Turn off" else "Turn on", ""))
                add(Triple("name","Rename",""))
                if (semanticTriggerActions.keys.containsAll(current?.actions.orEmpty())) add(Triple("actions","Edit actions",""))
                if (current?.enabled == false) add(Triple("match","Edit matching settings",""))
                add(Triple("remove","Remove trigger",""))
            }
            if (item.pendingMatch) add(Triple("match","Check matching change",""))
            add(Triple("check","Check again",""))
        }
        choose(item.name, detail, rows) { key ->
            when (key) {
                "back" -> open()
                "remove" -> remove(item)
                "match" -> matching(item)
                "actions" -> editActions(item,current?.actions.orEmpty())
                "check" -> work {
                    val updated = service.entries().singleOrNull { it.id == item.id }
                    if (updated == null) open("Frigate removed this trigger") else show(updated)
                }
                "toggle" -> {
                    val enabled = current?.enabled != true
                    val review = if (enabled) "Future matches on $camera can take this action\n$actions" else "Future matches on $camera will stop taking this action\n$actions"
                    choose(if (enabled) "Turn on this trigger?" else "Turn off this trigger?", item.name + "\n" + review,
                        listOf(Triple("back","Go back",""),Triple("apply",if (enabled) "Turn on" else "Turn off",""))) {
                        if (it == "apply") change(item, enabled = enabled) else show(item)
                    }
                }
                "name" -> enter("Trigger name", "Frigate uses this name for future matches", item.name) { name ->
                    if (name.isBlank() || name.length > 80 || name.any(Char::isISOControl)) show(item, "Enter a name of 1 to 80 characters")
                    else choose("Rename trigger?", camera + "\n" + item.name + " → " + name.trim(),
                        listOf(Triple("back","Go back",""),Triple("apply","Save name",""))) {
                        if (it == "apply") change(item, name = name.trim()) else show(item)
                    }
                }
            }
        }
    }

    private fun editActions(item: SemanticTriggerEntry, selected: Set<String>) {
        if (!active()) return
        val choices = semanticTriggerActions.map { (key,label) -> Triple(key,label,if (key in selected) "On" else "Off") } +
            listOf(Triple("review","Review change",""),Triple("back","Go back",""))
        choose("When activity matches",camera + "\n" + item.name,choices) { key -> when (key) {
            "back" -> show(item)
            "review" -> {
                val actions = triggerActionSummary(selected,item.id,item.active?.displayName)
                val state = if (item.active?.enabled == true) "Applies to future matches" else "The trigger is off"
                choose("Save trigger actions?",listOf(camera,item.name,actions,state).joinToString("\n"),
                    listOf(Triple("back","Go back",""),Triple("apply","Save actions",""))) {
                    if (it == "apply") change(item,actions = selected) else editActions(item, selected)
                }
            }
            else -> if (key in semanticTriggerActions) editActions(item,if (key in selected) selected - key else selected + key)
        } }
    }

    private fun change(item: SemanticTriggerEntry, name: String? = null, enabled: Boolean? = null, actions: Set<String>? = null) = work {
        val result = service.update(item, name, enabled, actions)
        if (!active()) return@work
        if (result.current == null) open(result.message) else show(result.current, result.message)
    }
}
