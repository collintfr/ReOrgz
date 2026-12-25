package com.collintfr.reorgz.core.thoughty

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class Role { USER, ASSISTANT, TOOL }

@Serializable
data class ToolCall(val id: String, val name: String, val arguments: String)

/** [hidden] messages guide the model but don't show in the chat. */
@Serializable
data class Message(
    val role: Role, val text: String, val calls: List<ToolCall> = emptyList(), val callId: String? = null, val hidden: Boolean = false,
    /** What the model thought before it answered. It goes to the screen, never back to the model. */
    val reasoning: String = "",
    /** The first message of a turn. Long chats get cut only here. */
    val starts: Boolean = false,
)

/** [tokens] is the size of the request, as the server counts it, or 0 if it doesn't say. */
data class Reply(val text: String, val calls: List<ToolCall>, val reasoning: String = "", val tokens: Int = 0)

/** Turns messages into the OpenAI chat format and back. Most services and local servers accept it. */
object Wire {
    val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * [nativeTools] is false for models that can't call tools. Those get the tool list in the
     * instructions and answer with a JSON block. [count] asks a streaming server for the number of tokens.
     */
    fun request(model: String, system: String, messages: List<Message>, nativeTools: Boolean, stream: Boolean, count: Boolean = stream): String = buildJsonObject {
        put("model", model)
        if (stream) put("stream", true)
        if (stream && count) putJsonObject("stream_options") { put("include_usage", true) }
        putJsonArray("messages") {
            addJsonObject {
                put("role", "system")
                put("content", if (nativeTools) system else system + "\n\n" + textToolGuide())
            }
            messages.forEach { m ->
                addJsonObject {
                    if (m.role == Role.TOOL && !nativeTools) {
                        put("role", "user")
                        put("content", "Tool result:\n${m.text}")
                        return@addJsonObject
                    }
                    put("role", m.role.name.lowercase())
                    val inline = if (nativeTools) "" else m.calls.joinToString("") { "\n```json\n{\"tool\": \"${it.name}\", \"arguments\": ${it.arguments}}\n```" }
                    put("content", m.text + inline)
                    m.callId?.let { put("tool_call_id", it) }
                    if (nativeTools && m.calls.isNotEmpty()) putJsonArray("tool_calls") {
                        m.calls.forEach { c ->
                            addJsonObject {
                                put("id", c.id)
                                put("type", "function")
                                putJsonObject("function") { put("name", c.name); put("arguments", c.arguments) }
                            }
                        }
                    }
                }
            }
        }
        if (nativeTools) put("tools", buildJsonArray {
            Tools.all.forEach { tool ->
                addJsonObject {
                    put("type", "function")
                    putJsonObject("function") { put("name", tool.name); put("description", tool.about); put("parameters", tool.schema()) }
                }
            }
        })
    }.toString()

    private fun textToolGuide(): String = buildString {
        appendLine("To use a tool, reply with only this JSON block and nothing else:")
        appendLine("```json\n{\"tool\": \"tool_name\", \"arguments\": {}}\n```")
        appendLine("The next message gives you the result. When you finish, reply in plain text without a block.")
        appendLine("Tools:")
        Tools.all.forEach { t ->
            appendLine("- ${t.name}: ${t.about} Arguments: " + t.params.joinToString("; ") { "${it.name}${if (it.required) " (required)" else ""}: ${it.about}" }.ifEmpty { "none" })
        }
    }

    // Android refuses a pattern with a bare }, although Java accepts it.
    private val BLOCK = Regex("""```(?:json)?\s*(\{.*?\})\s*```""", RegexOption.DOT_MATCHES_ALL)

    /** Finds tool calls that a model wrote as text. */
    fun readTextCalls(text: String, firstId: Int): Reply {
        val calls = mutableListOf<ToolCall>()
        fun read(source: String): Boolean {
            val o = runCatching { json.parseToJsonElement(source) as? JsonObject }.getOrNull() ?: return false
            val name = o["tool"].text() ?: return false
            if (Tools.all.none { it.name == name }) return false
            calls += ToolCall("text-${firstId + calls.size}", name, (o["arguments"] as? JsonObject ?: JsonObject(emptyMap())).toString())
            return true
        }
        val rest = BLOCK.replace(text) { if (read(it.groupValues[1])) "" else it.value }
        if (calls.isEmpty() && text.trim().startsWith("{") && read(text.trim())) return Reply("", calls)
        return Reply(rest.trim(), calls)
    }

    // Some servers leave the reasoning in the text, between these marks. The last part may still be coming.
    private val THINK = Regex("""<think>(.*?)(?:</think>|\z)""", RegexOption.DOT_MATCHES_ALL)

    /** The text without any reasoning in it. */
    fun visible(text: String): String = text.replace(THINK, "").trim()

    /** Adds up the pieces of a streamed reply. Also accepts a reply that comes in one piece. */
    class Collector {
        private val text = StringBuilder()
        private val thoughts = StringBuilder()
        /** The model's reasoning so far, if the server sends it. */
        val reasoning: String get() = (thoughts.toString() + THINK.findAll(text).joinToString("\n") { it.groupValues[1] }).trim()
        private class Partial(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())
        private val calls = sortedMapOf<Int, Partial>()
        private var tokens = 0
        var error: String? = null
            private set

        /** Takes one line from the server. Returns new text to show, if any. */
        fun line(line: String): String {
            val data = line.trim().removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]" || !data.startsWith("{")) return ""
            val o = runCatching { json.parseToJsonElement(data) as JsonObject }.getOrNull() ?: return ""
            errorIn(o)?.let { error = it }
            // This often comes last, in a line with no text.
            ((o["usage"] as? JsonObject)?.get("prompt_tokens") as? JsonPrimitive)?.intOrNull?.let { tokens = it }
            val choice = (o["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
            errorIn(choice)?.let { error = it }
            val part = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject ?: return ""
            (part["tool_calls"] as? JsonArray)?.forEachIndexed { i, element ->
                val call = element as? JsonObject ?: return@forEachIndexed
                val slot = calls.getOrPut((call["index"] as? JsonPrimitive)?.intOrNull ?: i) { Partial() }
                call["id"].text()?.let { slot.id = it }
                val function = call["function"] as? JsonObject ?: return@forEachIndexed
                function["name"].text()?.let { if (slot.name.isEmpty()) slot.name = it }
                when (val a = function["arguments"]) {
                    is JsonPrimitive -> slot.arguments.append(a.contentOrNull.orEmpty())
                    is JsonObject -> slot.arguments.append(a.toString())
                    else -> Unit
                }
            }
            val added = part["content"].text().orEmpty()
            thoughts.append(part["reasoning_content"].text() ?: part["reasoning"].text().orEmpty())
            text.append(added)
            return added
        }

        fun reply(firstId: Int): Reply {
            val native = calls.values.filter { it.name.isNotEmpty() }.mapIndexed { i, c ->
                ToolCall(c.id.ifEmpty { "call-${firstId + i}" }, c.name, c.arguments.toString().ifBlank { "{}" })
            }
            val said = visible(text.toString())
            return (if (native.isNotEmpty()) Reply(said, native) else readTextCalls(said, firstId)).copy(reasoning = reasoning, tokens = tokens)
        }
    }

    fun errorIn(o: JsonObject): String? = when (val e = o["error"]) {
        is JsonObject -> ((e["metadata"] as? JsonObject)?.get("raw").text() ?: e["message"].text() ?: e.toString())
        is JsonPrimitive -> e.contentOrNull
        else -> null
    }
}

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull
internal fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
