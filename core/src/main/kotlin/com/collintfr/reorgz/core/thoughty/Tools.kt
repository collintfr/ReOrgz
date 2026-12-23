package com.collintfr.reorgz.core.thoughty

import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Query
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.archive
import com.collintfr.orgzly.archiveTarget
import com.collintfr.orgzly.changeState
import com.collintfr.orgzly.repeatUntil
import com.collintfr.orgzly.withRepeatUntil
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Found
import com.collintfr.reorgz.core.Moment
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

data class Param(val name: String, val about: String, val required: Boolean = false, val type: String = "string")

data class Tool(val name: String, val about: String, val params: List<Param>) {
    fun schema(): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            params.forEach { p ->
                putJsonObject(p.name) {
                    put("type", p.type)
                    if (p.type == "array") putJsonObject("items") { put("type", "string") }
                    put("description", p.about)
                }
            }
        }
        putJsonArray("required") { params.filter { it.required }.forEach { add(it.name) } }
    }
}

enum class ChangeKind { CREATE, UPDATE, MOVE, ARCHIVE, DELETE }

/**
 * A change that waits for approval. [before] is the entry's text when Thoughty suggested the
 * change. If the entry differs later, the change no longer applies.
 */
@Serializable
data class Change(
    val kind: ChangeKind, val notebook: String, val target: EntryRef? = null, val parent: EntryRef? = null,
    val before: String = "", val after: String = "",
)

sealed interface ToolResult {
    /** Text for the model. */
    data class Info(val text: String) : ToolResult
    data class Propose(val change: Change) : ToolResult
    data class Remind(val text: String, val at: LocalDateTime) : ToolResult
    data class Ask(val question: String, val choices: List<String>) : ToolResult
}

object Tools {
    private const val MAX_RESULT = 12_000
    private const val WHEN = "A date such as '2026-12-24' or '2026-12-24 10:00'. Add a repeat with ' +1w', ' ++1m' or ' .+3d'. "
    private val FIELDS = listOf(
        Param("title", "The title."),
        Param("state", "A task word such as TODO or DONE. Use an empty string for a plain note."),
        Param("priority", "A, B or C. Use an empty string for none."),
        Param("tags", "All tags for the entry. This replaces the old tags. Add 'alarm' to ring at the deadline.", type = "array"),
        Param("scheduled", "The day to start. ${WHEN}Use an empty string to remove it."),
        Param("deadline", "The day it is due. ${WHEN}Use an empty string to remove it."),
        Param("repeat_until", "The last day a repeating task may fall on, such as '2027-06-30'. Use an empty string to remove it."),
        Param("body", "The text under the title. This replaces the old text."),
    )

    val all = listOf(
        Tool("list_notebooks", "List the notebooks and how many entries each one has.", emptyList()),
        Tool("read_notebook", "Show the outline of a notebook, with the id of each entry.", listOf(Param("notebook", "The notebook name.", true))),
        Tool("read_entry", "Show the full text of an entry and the entries under it.", listOf(Param("id", "The entry id.", true))),
        Tool("search", "Find entries by words or with a search such as 'it.todo t.work' or 's.today'.", listOf(Param("query", "The search.", true))),
        Tool(
            "agenda", "List tasks and events by day. Late tasks appear on today.",
            listOf(Param("from", "The first day, such as '2026-12-24'. The default is today."), Param("days", "How many days, from 1 to 60. The default is 7.", type = "integer")),
        ),
        Tool(
            "create_entry", "Suggest a new entry. The user approves or rejects it.",
            listOf(Param("notebook", "The notebook name.", true), Param("parent_id", "The id of the entry to put it under.")) +
                FIELDS.map { if (it.name == "title") it.copy(required = true) else it },
        ),
        Tool("update_entry", "Suggest a change to an entry. Give only the fields that change.", listOf(Param("id", "The entry id.", true)) + FIELDS),
        Tool(
            "move_entry", "Suggest moving an entry, with everything under it.",
            listOf(Param("id", "The entry id.", true), Param("notebook", "The new notebook.", true), Param("parent_id", "The id of the new parent.")),
        ),
        Tool("archive_entry", "Suggest moving an entry to its notebook's archive.", listOf(Param("id", "The entry id.", true))),
        Tool("delete_entry", "Suggest deleting an entry for good. Prefer archive_entry.", listOf(Param("id", "The entry id.", true))),
        Tool("send_reminder", "Send the user a notification.", listOf(Param("text", "The message.", true), Param("at", "When, such as '2026-12-24 10:00'. The default is now."))),
        Tool("ask_user", "Ask the user one question.", listOf(Param("question", "The question.", true), Param("choices", "Up to four short answers to pick from.", type = "array"))),
    )

    /** Runs a tool. [notebooks] must not include any that the user hides from the agent. */
    fun run(call: ToolCall, notebooks: List<Notebook>, now: LocalDateTime): ToolResult {
        val a = runCatching { Wire.json.parseToJsonElement(call.arguments) as JsonObject }.getOrNull()
            ?: return ToolResult.Info("Error: the arguments aren't valid JSON.")
        fun problem(text: String) = ToolResult.Info("Error: $text")
        fun arg(name: String) = a[name].text()
        val missing = all.firstOrNull { it.name == call.name }?.params?.firstOrNull { it.required && arg(it.name).isNullOrBlank() }
        if (missing != null) return problem("'${missing.name}' is missing.")
        fun entry(name: String): Found? = arg(name)?.trim()?.trim('[', ']')?.let { notebooks.find(it) }
        fun notebook(): Notebook? = arg("notebook")?.trim()?.let { wanted ->
            notebooks.firstOrNull { it.name.equals(wanted, true) || it.name.removeSuffix(".org").equals(wanted, true) || it.label.equals(wanted, true) }
        }
        val noEntry = problem("no entry has this id. Read the notebook or search again to get current ids.")
        val noNotebook = problem("no notebook has this name. The notebooks are: ${notebooks.filterNot { it.isArchive }.joinToString { it.name }}.")
        fun parent(): Result<EntryRef?> {
            if (arg("parent_id").isNullOrBlank()) return Result.success(null)
            return entry("parent_id")?.let { Result.success(it.notebook.ref(it.index)) } ?: Result.failure(NoSuchElementException())
        }

        return when (call.name) {
            "list_notebooks" -> ToolResult.Info(
                notebooks.filterNot { it.isArchive }.joinToString("\n") { n -> "${n.name}: ${n.doc.entries.size} entries, ${n.doc.entries.count { it.isOpen }} open tasks" }
                    .ifEmpty { "There are no notebooks yet." }
            )
            "read_notebook" -> notebook()?.let { n -> ToolResult.Info(n.doc.entries.indices.joinToString("\n") { line(n, it, indent = true) }.ifEmpty { "This notebook is empty." }.short()) } ?: noNotebook
            "read_entry" -> entry("id")?.let { f ->
                val children = f.notebook.doc.subtree(f.index).drop(1).joinToString("\n") { line(f.notebook, it, indent = true) }
                ToolResult.Info(("Notebook: ${f.notebook.name}\n${f.entry.raw}" + if (children.isEmpty()) "" else "\nEntries under it:\n$children").short())
            } ?: noEntry
            "search" -> {
                val q = Query.parse(arg("query").orEmpty())
                val hits = notebooks.filterNot { it.isArchive }.flatMap { n ->
                    n.doc.entries.indices.filter { q.matches(n.doc, it, n.name, now.toLocalDate()) }.map { Query.Target(n.doc, it, n.name, now.toLocalDate()) to n }
                }.sortedWith { x, y -> q.comparator().compare(x.first, y.first) }
                ToolResult.Info((if (hits.isEmpty()) "Nothing matches." else hits.joinToString("\n") { (t, n) -> line(n, t.index) + " in ${n.name}" }).short())
            }
            "agenda" -> {
                val from = arg("from")?.takeIf { it.isNotBlank() }?.let { parseWhen(it)?.date ?: return problem("'from' isn't a date.") } ?: now.toLocalDate()
                ToolResult.Info(agendaText(notebooks, from, (arg("days")?.toDoubleOrNull()?.toInt() ?: 7).coerceIn(1, 60), now.toLocalDate()).short())
            }
            "create_entry" -> {
                val n = notebook() ?: return noNotebook
                val parent = parent().getOrElse { return noEntry }
                if (parent != null && parent.notebook != n.name) return problem("the parent is in ${parent.notebook}, not in ${n.name}.")
                edit(Entry.create(1, "", keywords = n.doc.keywords), a, now)
                    .fold({ ToolResult.Propose(Change(ChangeKind.CREATE, n.name, parent = parent, after = it.raw)) }, { problem(it.message.orEmpty()) })
            }
            "update_entry" -> {
                val f = entry("id") ?: return noEntry
                edit(f.entry, a, now).fold({
                    if (it.raw == f.entry.raw) problem("this changes nothing.")
                    else ToolResult.Propose(Change(ChangeKind.UPDATE, f.notebook.name, f.notebook.ref(f.index), before = f.entry.raw, after = it.raw))
                }, { problem(it.message.orEmpty()) })
            }
            "move_entry" -> {
                val f = entry("id") ?: return noEntry
                val n = notebook() ?: return noNotebook
                val parent = parent().getOrElse { return noEntry }
                val me = f.notebook.ref(f.index)
                if (parent != null && parent.notebook != n.name) return problem("the parent is in ${parent.notebook}, not in ${n.name}.")
                if (parent != null && notebooks.find(parent)!!.let { it.notebook.name == me.notebook && it.index in f.notebook.doc.subtree(f.index) }) {
                    return problem("an entry can't move into itself.")
                }
                ToolResult.Propose(Change(ChangeKind.MOVE, n.name, me, parent, before = f.subtreeText()))
            }
            "archive_entry", "delete_entry" -> {
                val f = entry("id") ?: return noEntry
                if (f.notebook.isArchive && call.name == "archive_entry") return problem("this entry is already in the archive.")
                val kind = if (call.name == "archive_entry") ChangeKind.ARCHIVE else ChangeKind.DELETE
                ToolResult.Propose(Change(kind, f.notebook.name, f.notebook.ref(f.index), before = f.subtreeText()))
            }
            "send_reminder" -> {
                val at = arg("at")?.takeIf { it.isNotBlank() }?.let { parseWhen(it) ?: return problem("'at' isn't a time.") }
                ToolResult.Remind(arg("text").orEmpty().trim(), at?.let { it.date.atTime(it.time ?: LocalTime.of(9, 0)) } ?: now)
            }
            "ask_user" -> ToolResult.Ask(arg("question").orEmpty().trim(), a.list("choices").take(4))
            else -> problem("there is no tool named '${call.name}'.")
        }
    }

    private fun Found.subtreeText() = notebook.doc.subtreeEntries(index).joinToString("") { it.raw }

    private fun JsonObject.list(name: String): List<String> = when (val v = this[name]) {
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> v.contentOrNull?.trim('[', ']')?.split(',', ':').orEmpty().map { it.trim(' ', '"') }
        else -> emptyList()
    }.filter { it.isNotBlank() }

    /** Accepts dates with or without org brackets and weekday names. */
    fun parseWhen(text: String): Timestamp? {
        val plain = text.trim().trim('<', '>', '[', ']').replace(Regex("""^(\d{4}-\d{2}-\d{2})T"""), "$1 ")
            .replace(Regex("""(\d{1,2}:\d{2}):\d{2}(?:\.\d+)?Z?"""), "$1")
        return Timestamp.parse("<$plain>")
    }

    private fun edit(entry: Entry, a: JsonObject, now: LocalDateTime): Result<Entry> = runCatching {
        fun arg(name: String) = a[name].text()
        fun date(name: String): Timestamp? = arg(name)?.takeIf { it.isNotBlank() }?.let {
            requireNotNull(parseWhen(it)) { "'$name' isn't a date. Use a form such as '2026-12-24 10:00 +1w'." }
        }
        var e = entry
        arg("title")?.let { require(it.isNotBlank()) { "'title' is empty." }; e = e.withHeadline(title = it) }
        arg("priority")?.let { p ->
            require(p.isBlank() || p.trim().length == 1 && p.trim()[0].uppercaseChar() in 'A'..'Z') { "'priority' must be one letter." }
            e = e.withHeadline(priority = p.trim().firstOrNull()?.uppercaseChar())
        }
        if ("tags" in a) e = e.withHeadline(tags = a.list("tags").mapNotNull { Entry.cleanTag(it) }.distinct())
        if (arg("scheduled") != null) e = e.withPlan("SCHEDULED", date("scheduled"))
        if (arg("deadline") != null) e = e.withPlan("DEADLINE", date("deadline"))
        if (arg("repeat_until") != null) e = e.withRepeatUntil(date("repeat_until")?.date)
        arg("body")?.let { e = e.withText(it) }
        arg("state")?.trim()?.let { s ->
            val word = e.keywords.all.firstOrNull { it.equals(s, true) }
            require(s.isEmpty() || word != null) { "'state' must be one of: ${e.keywords.all.joinToString()}." }
            e = if (entry.title.isEmpty()) e.withHeadline(state = word) else e.changeState(word, now).entry
        }
        e
    }

    private fun line(n: Notebook, i: Int, indent: Boolean = false): String {
        val e = n.doc.entries[i]
        return buildString {
            if (indent) append("  ".repeat(e.level - 1))
            append("[").append(n.ref(i).handle).append("] ")
            e.state?.let { append(it).append(' ') }
            e.priority?.let { append("[#$it] ") }
            append(e.title)
            if (e.tags.isNotEmpty()) append(e.tags.joinToString(":", " :", ":"))
            e.scheduled?.let { append(" SCHEDULED: ").append(it) }
            e.deadline?.let { append(" DEADLINE: ").append(it) }
            e.repeatUntil?.let { append(" repeats until ").append(it) }
        }
    }

    fun agendaText(notebooks: List<Notebook>, from: LocalDate, days: Int, today: LocalDate): String =
        Agenda.build(notebooks, from, days, today).filterValues { it.isNotEmpty() }.entries.joinToString("\n") { (day, items) ->
            "$day ${day.dayOfWeek.name.take(3)}${if (day == today) " (today)" else ""}\n" + items.joinToString("\n") { i ->
                val late = if (i.daysLate > 0) " (${i.daysLate} days late)" else if (i.daysLeft > 0) " (due in ${i.daysLeft} days)" else ""
                "  [${i.ref.handle}] ${i.time?.let { Timestamp.clock(it) + " " } ?: ""}${i.kind.name.lowercase()}: ${i.entry.state?.let { "$it " } ?: ""}${i.entry.title}$late in ${i.ref.notebook}"
            }
        }.ifEmpty { "Nothing is planned for these days." }

    private fun String.short() = if (length <= MAX_RESULT) this else take(MAX_RESULT) + "\n(The rest is cut. Use search or read_entry to see more.)"
}

sealed interface Applied {
    /** New text for each notebook that changed. */
    data class Done(val documents: Map<String, Document>) : Applied
    /** The entry changed or is gone, so the suggestion no longer fits. */
    data object Expired : Applied
    /** The edited text isn't one org entry. */
    data object NotAnEntry : Applied
}

/** Makes an approved change. */
fun Change.apply(notebooks: List<Notebook>, now: LocalDateTime): Applied {
    val home = notebooks.firstOrNull { it.name == notebook } ?: return Applied.Expired
    if (kind == ChangeKind.CREATE) {
        val added = Document.parse(after, home.doc.keywords)
        if (added.entries.isEmpty() || added.preamble.isNotBlank()) return Applied.NotAnEntry
        val at = parent?.let { home.find(it) ?: return Applied.Expired }
        return Applied.Done(mapOf(home.name to home.doc.append(at, added.entries)))
    }
    val found = target?.let { notebooks.find(it) } ?: return Applied.Expired
    val doc = found.notebook.doc
    val current = if (kind == ChangeKind.UPDATE) found.entry.raw else doc.subtreeEntries(found.index).joinToString("") { it.raw }
    if (current.trimEnd() != before.trimEnd()) return Applied.Expired
    return when (kind) {
        ChangeKind.UPDATE -> {
            val edited = Document.parse(after, doc.keywords)
            if (edited.entries.size != 1 || edited.preamble.isNotBlank()) return Applied.NotAnEntry
            Applied.Done(mapOf(found.notebook.name to doc.replace(found.index, edited.entries.single())))
        }
        ChangeKind.DELETE -> Applied.Done(mapOf(found.notebook.name to doc.remove(found.index)))
        ChangeKind.ARCHIVE -> {
            val target = doc.archiveTarget(found.index, found.notebook.name).fileName
            val done = doc.archive(found.index, found.notebook.name, notebooks.firstOrNull { it.name == target }?.doc, now)
            Applied.Done(mapOf(target to done.archive, found.notebook.name to done.source))
        }
        ChangeKind.MOVE -> {
            val moved = doc.subtreeEntries(found.index)
            val left = Notebook(found.notebook.name, doc.remove(found.index))
            val into = if (home.name == left.name) left else home
            val at = parent?.let { into.find(it) ?: return Applied.Expired }
            Applied.Done(mapOf(left.name to left.doc, into.name to into.doc.append(at, moved)))
        }
        ChangeKind.CREATE -> error("handled above")
    }
}
