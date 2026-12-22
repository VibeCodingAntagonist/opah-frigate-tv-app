package app.opah.tv.data

import app.opah.tv.data.network.FrigateGateway
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.*
import okio.BufferedSource

internal data class ChatTurn(val question: String, val answer: String)
internal data class ChatTarget(val id: String, val camera: String, val time: Double)
internal data class ChatSetup(val provider: String, val tools: List<String>) {
    val consentKey: String get() = Json.encodeToString(listOf(provider) + tools)
}

internal val supportedChatTools = setOf("search_objects", "find_similar_objects", "set_camera_state",
    "get_live_context", "start_camera_watch", "stop_camera_watch", "get_profile_status", "get_recap")

internal fun readChatLines(source: BufferedSource, consume: (String) -> Unit) {
    var bytes = 0L
    while (true) {
        val size = source.indexOf('\n'.code.toByte(), 0, 2_097_153)
        if (size < 0) {
            check(source.exhausted()) { "Incomplete or oversized Frigate response" }
            return
        }
        bytes += size + 1
        check(bytes <= 8_388_608)
        val line = source.readUtf8(size)
        source.skip(1)
        if (line.isNotBlank()) consume(line)
    }
}

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal class ChatAnswer {
    private val text = StringBuilder()
    private var visibleFrom: Int? = null
    private var markerEnd: Int? = null
    private var closingSearchFrom: Int? = null
    val answer: String get() = visibleFrom?.let { text.substring(it) }.orEmpty()

    // Some providers put a leading thinking block (or just its closing tag) in content.
    // Resolve that prefix once, even when it spans several deltas. Later markup is literal.
    private fun findVisibleStart() {
        if (visibleFrom != null) return
        if (markerEnd == null && closingSearchFrom == null) {
            val start = text.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return
            when {
                text.startsWith(OPEN_THINK, start) -> closingSearchFrom = start + OPEN_THINK.length
                text.startsWith(CLOSE_THINK, start) -> markerEnd = start + CLOSE_THINK.length
                !done && (OPEN_THINK.startsWith(text.substring(start)) ||
                    CLOSE_THINK.startsWith(text.substring(start))) -> return
                else -> { visibleFrom = 0; return }
            }
        }
        closingSearchFrom?.let { from ->
            val close = text.indexOf(CLOSE_THINK, from)
            if (close < 0) {
                closingSearchFrom = maxOf(from, text.length - CLOSE_THINK.length + 1)
                return
            }
            markerEnd = close + CLOSE_THINK.length
            closingSearchFrom = null
        }
        val end = requireNotNull(markerEnd)
        val start = (end until text.length).firstOrNull { !text[it].isWhitespace() }
        if (start == null) markerEnd = text.length else visibleFrom = start
    }
    val ids = linkedSetOf<String>()
    var done = false
        private set
    fun receive(line: String): Boolean {
        check(!done)
        val row = Json.parseToJsonElement(line).jsonObject
        when (row.string("type")) {
            "content" -> {
                val delta = requireNotNull(row.string("delta"))
                require(text.length + delta.length <= 32_768)
                text.append(delta)
                findVisibleStart()
                return delta.isNotEmpty() && visibleFrom != null
            }
            "messages" -> {
                val calls = mutableSetOf<String>()
                for (entry in row.getValue("messages").jsonArray) {
                    val message = entry as? JsonObject ?: continue
                    when (message.string("role")) {
                        "assistant" -> (message["tool_calls"] as? JsonArray).orEmpty().forEach { call ->
                            val obj = call as? JsonObject ?: return@forEach
                            if ((obj["function"] as? JsonObject)?.string("name") in setOf("search_objects", "find_similar_objects")) {
                                obj.string("id")?.let(calls::add)
                            }
                        }
                        "tool" -> if (message.string("tool_call_id") in calls) {
                            val rows = message.string("content")?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() }
                            for (event in (rows as? JsonArray).orEmpty()) {
                                val id = (event as? JsonObject)?.string("id") ?: continue
                                if (ids.size < 16 && EVENT_ID.matches(id)) ids.add(id)
                            }
                        }
                    }
                }
            }
            "done" -> {
                done = true
                if (visibleFrom == null) {
                    findVisibleStart()
                    return visibleFrom != null
                }
            }
            "error" -> error("Frigate ended the answer")
        }
        return false
    }

    private companion object {
        const val OPEN_THINK = "<think>"
        const val CLOSE_THINK = "</think>"
        val EVENT_ID = Regex("[a-zA-Z0-9_.-]{1,120}")
    }
}

internal class FrigateChat(
    private val api: FrigateGateway,
    private val access: ServerAdminAccess,
    private val authorized: Set<String>,
    private val approved: suspend (String) -> Boolean,
    private val optIn: suspend (String?) -> Unit,
) {
    suspend fun setup(): ChatSetup {
        access.confirmAccount()
        val config = Json.parseToJsonElement(api.getAccountConfiguration(access.profile)).jsonObject
        check(config.getValue("cameras").jsonObject.keys.all { it in authorized })
        val provider = checkNotNull(chatProvider(config))
        val definitions = Json.parseToJsonElement(api.getChatTools(access.profile)).jsonObject.getValue("tools").jsonArray
        val tools = definitions.map { it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content }.distinct().sorted()
        check(tools.isNotEmpty() && supportedChatTools.containsAll(tools))
        access.check(false)
        return ChatSetup(provider, tools)
    }

    suspend fun enabled(setup: ChatSetup): Boolean = approved(setup.consentKey)
    suspend fun enable(reviewed: ChatSetup) {
        check(setup() == reviewed)
        optIn(reviewed.consentKey)
    }
    suspend fun disable() = optIn(null)
    suspend fun verify() = access.confirmAccount()

    suspend fun ask(reviewed: ChatSetup, turns: List<ChatTurn>, question: String, changed: (String) -> Unit): ChatAnswer {
        require(question.isNotBlank() && question.length <= 500)
        check(setup() == reviewed && enabled(reviewed))
        val body = buildJsonObject {
            put("stream", true)
            put("enable_thinking", false)
            put("messages", buildJsonArray {
                fun message(role: String, value: String) = add(buildJsonObject { put("role", role); put("content", value) })
                turns.takeLast(4).forEach { message("user", it.question.take(500)); message("assistant", it.answer.take(8192)) }
                message("user", question)
            })
        }
        val result = ChatAnswer()
        access.check(false)
        api.chatLines(access.profile, body.toString()).collect { line ->
            access.check(false)
            if (result.receive(line)) changed(result.answer)
        }
        check(result.done)
        access.confirmAccount()
        return result
    }

    suspend fun targets(ids: Set<String>): List<ChatTarget> {
        if (ids.isEmpty()) return emptyList()
        access.confirmAccount()
        return ids.take(8).mapNotNull { id ->
            val rows = Json.parseToJsonElement(api.getEventForEdit(access.profile, id)).jsonArray
            val row = rows.singleOrNull()?.jsonObject ?: return@mapNotNull null
            val camera = row.string("camera")?.takeIf { it in authorized } ?: return@mapNotNull null
            val time = (row["start_time"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            if (row.string("id") != id || !time.isFinite() || time <= 0) return@mapNotNull null
            ChatTarget(id, camera, time)
        }.also { access.check(false) }
    }
}
