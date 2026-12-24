package com.collintfr.reorgz.core.thoughty

import kotlinx.serialization.json.JsonObject

enum class Look { NOTEBOOKS, NOTEBOOK, NOTE, SEARCH, AGENDA, HELP, STOPS }

/** Something that Thoughty looked at. [what] is a name, a title or a search. */
data class Step(val look: Look, val what: String)

/**
 * What the user said and everything that Thoughty did about it. The cards belong to the turn that
 * made them, so they always show below its text.
 */
data class Turn(val said: Message?, val replies: List<Message>, val steps: List<Step>, val cards: List<Card>, val key: Int) {
    val reasoning: String get() = replies.mapNotNull { it.reasoning.ifBlank { null } }.joinToString("\n\n")
}

object Turns {
    fun of(chat: Chat): List<Turn> {
        val groups = mutableListOf<MutableList<IndexedValue<Message>>>()
        var fresh = true
        for (m in chat.messages.withIndex()) {
            val v = m.value
            if (v.role == Role.USER) {
                // An answer or a reason starts a new part too, so new cards never land above older text.
                if (v.hidden) { fresh = true; continue }
                groups += mutableListOf(m)
                fresh = false
            } else {
                if (fresh || groups.isEmpty()) groups += mutableListOf<IndexedValue<Message>>()
                fresh = false
                groups.last() += m
            }
        }
        val cards = chat.cards.groupBy { it.callId }
        return groups.filter { it.isNotEmpty() }.map { g ->
            val all = g.map { it.value }
            val calls = all.flatMap { it.calls }
            Turn(
                all.first().takeIf { it.role == Role.USER }, all.filter { it.role == Role.ASSISTANT && (it.text.isNotBlank() || it.reasoning.isNotBlank()) },
                calls.mapNotNull { step(it, chat.ids) }, calls.flatMap { cards[it.id].orEmpty() }.distinct(), g.first().index,
            )
        }.filter { it.said != null || it.replies.isNotEmpty() || it.steps.isNotEmpty() || it.cards.isNotEmpty() }
    }

    fun step(call: ToolCall, ids: List<KnownId>): Step? {
        val a = runCatching { Wire.json.parseToJsonElement(call.arguments) as? JsonObject }.getOrNull()
        fun arg(name: String) = a?.get(name).text().orEmpty()
        return when (call.name) {
            "list_notebooks" -> Step(Look.NOTEBOOKS, "")
            "read_notebook" -> Step(Look.NOTEBOOK, arg("notebook"))
            "read_entry" -> Step(Look.NOTE, arg("id").trim('[', ']').let { id -> ids.firstOrNull { it.id == id }?.ref?.title.orEmpty() })
            "search" -> Step(Look.SEARCH, arg("query"))
            "agenda" -> Step(Look.AGENDA, "")
            "find_alarm_stop" -> Step(Look.STOPS, arg("query"))
            "app_help" -> Step(Look.HELP, arg("topic"))
            else -> null
        }
    }
}
