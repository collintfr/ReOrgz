package com.collintfr.reorgz.core.thoughty

import java.time.temporal.ChronoUnit
import com.collintfr.reorgz.core.recognition.ObjectCategories
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Merger
import com.collintfr.orgzly.Query
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.archive
import com.collintfr.orgzly.archiveTarget
import com.collintfr.orgzly.changeState
import com.collintfr.orgzly.repeatUntil
import com.collintfr.orgzly.withLevel
import com.collintfr.orgzly.withRepeatUntil
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Found
import com.collintfr.reorgz.core.Moment
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.StopMethod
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
    /** The date counts from the user's message, such as "in 5 min". It must still ring if the approval comes late. */
    val isTimer: Boolean = false,
)

sealed interface ToolResult {
    /** Text for the model. */
    data class Info(val text: String) : ToolResult
    data class Propose(val change: Change) : ToolResult
    /** [exact] means that the user counted from now, so quiet hours don't apply. */
    data class Remind(val text: String, val at: LocalDateTime, val exact: Boolean = false) : ToolResult
    data class Schedule(val change: TaskChange) : ToolResult
    data class Ask(val question: String, val choices: List<String>) : ToolResult
}

object Tools {
    private const val MAX_RESULT = 12_000
    private const val WHEN = "A date such as '2026-12-24' or '2026-12-24 10:00', or a time from now such as 'in 5 min' or 'in 2h'. Add a repeat with ' +1w', ' ++1m' or ' .+3d'. "
    private val FIELDS = listOf(
        Param("title", "The title."),
        Param("state", "A task word such as TODO or DONE. Use an empty string for a plain note."),
        Param("priority", "A, B or C. Use an empty string for none."),
        Param("tags", "The user's own tags. This replaces the old ones. For alarms and reminders, use 'reminder' instead.", type = "array"),
        Param("scheduled", "The day to start. ${WHEN}Use an empty string to remove it."),
        Param("deadline", "The day it is due. ${WHEN}Use an empty string to remove it."),
        Param("repeat_until", "The last day a repeating task may fall on, such as '2027-06-30'. Use an empty string to remove it."),
        Param("body", "The text under the title. This replaces the old text."),
        Param("reminder", "How to remind the user: ${Guide.REMINDERS.keys.joinToString()}. An alarm rings at the deadline, or else at the scheduled time."),
        Param("remind_before", "How early to remind, such as '10min', '1h' or '1d 1h'. Use '0' for on time."),
        Param("remind_days", "The only weekdays to remind on, such as 'mon tue wed thu fri'. Use an empty string for every day."),
        Param("alarm_stop", "What the user must do to stop the alarm: ${Guide.STOPS}. For example object:toothbrush makes the user take a photo of a toothbrush."),
        Param("alarm_sound", "One of: ${Guide.SOUNDS.joinToString()}."),
        Param("alarm_snooze", "Minutes to snooze, from 0 to 120. 0 turns snooze off.", type = "integer"),
        Param("alarm_at", "Which date rings: deadline, scheduled, event or all."),
    )

    val all = listOf(
        Tool("app_help", "Learn how a part of ReOrgz works.", listOf(Param("topic", "One of: ${Guide.TOPICS.keys.joinToString()}.", true))),
        Tool(
            "find_alarm_stop", "Find what the user can scan or show to the camera to stop an alarm. It searches every common thing, and the saved codes and items.",
            listOf(Param("query", "Words for the thing, its kind or its place, such as 'mug', 'fruit' or 'something in the kitchen'.", true)),
        ),
        Tool("list_notebooks", "List the notebooks and archives, and how many entries each one has.", emptyList()),
        Tool(
            "read_notebook", "Show the outline of a notebook or an archive, with the id of each entry.",
            listOf(Param("notebook", "The name of the notebook or archive, such as home.org or home.org_archive.", true), Param("skip", "How many entries to skip, to read on in a long one.", type = "integer")),
        ),
        Tool("read_entry", "Show the full text of an entry and the entries under it.", listOf(Param("id", "The entry id.", true))),
        Tool("search", "Find entries by words or with a search such as 'it.todo t.work' or 's.today'.", listOf(Param("query", "The search.", true), Param("archives", "true to look in the archives too, for finished and older notes.", type = "boolean"))),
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
            "move_entry", "Suggest moving one or more entries, with everything under them.",
            listOf(Param("ids", "The ids of all the entries, in one call.", true, type = "array"), Param("notebook", "The new notebook.", true), Param("parent_id", "The id of the new parent.")),
        ),
        Tool("archive_entry", "Suggest moving one or more entries to their notebook's archive.", listOf(Param("ids", "The ids of all the entries, in one call.", true, type = "array"))),
        Tool("delete_entry", "Suggest deleting one or more entries for good. Prefer archive_entry.", listOf(Param("ids", "The ids of all the entries, in one call.", true, type = "array"))),
        Tool("send_reminder", "Send the user a notification.", listOf(Param("text", "The message.", true), Param("at", "When, such as '2026-12-24 10:00' or 'in 20 min'. The default is now."))),
        Tool(
            "schedule_task", "Suggest something for you to do at set times, each time in a new chat. The same name changes an old one.",
            listOf(
                Param("name", "A short name, such as Morning plan.", true), Param("prompt", "What to do each time, in words that make sense on their own.", true),
                Param("at", "The first time, and a repeat if there is one: '2026-12-25 07:00 ++1d' for every day, ' ++1w' for every week.", true),
                Param("days", "The only weekdays to run on, such as 'mon tue wed thu fri'."),
            ),
        ),
        Tool("remove_task", "Suggest removing a scheduled task.", listOf(Param("name", "Its name.", true))),
        Tool("ask_user", "Ask the user one question that you need answered. Never use it to get approval, because every suggestion already waits for that.", listOf(Param("question", "The question.", true), Param("choices", "Up to four short answers to pick from.", type = "array"))),
    )

    /** Splits a call about several entries into one call for each, so each one gets its own card. */
    fun split(call: ToolCall): List<ToolCall> {
        if (all.firstOrNull { it.name == call.name }?.params?.any { it.name == "ids" } != true) return listOf(call)
        val a = runCatching { Wire.json.parseToJsonElement(call.arguments) as JsonObject }.getOrNull() ?: return listOf(call)
        val ids = (a.list("ids") + a.list("id")).map { it.trim(' ', '[', ']') }.filter { it.isNotEmpty() }.distinct()
        return ids.map { call.copy(arguments = JsonObject(a - "id" + ("ids" to JsonPrimitive(it))).toString()) }.ifEmpty { listOf(call) }
    }

    /** Runs a tool. [notebooks] must not include any that the user hides from the agent. */
    fun run(call: ToolCall, notebooks: List<Notebook>, now: LocalDateTime, setup: Setup = Setup(), ids: IdBook = IdBook(emptyList(), notebooks), asked: LocalDateTime = now): ToolResult {
        val a = runCatching { Wire.json.parseToJsonElement(call.arguments) as JsonObject }.getOrNull()
            ?: return ToolResult.Info("Error: the arguments aren't valid JSON.")
        fun problem(text: String) = ToolResult.Info("Error: $text")
        fun arg(name: String) = a[name].text()
        val missing = all.firstOrNull { it.name == call.name }?.params?.firstOrNull { it.required && arg(it.name).isNullOrBlank() }
        if (missing != null) return problem("'${missing.name}' is missing.")
        fun entry(name: String): Found? = arg(name)?.trim()?.trim('[', ']')?.let { ids.find(it) }
        fun notebook(): Notebook? = arg("notebook")?.trim()?.let { wanted ->
            notebooks.firstOrNull { it.name.equals(wanted, true) || it.name.removeSuffix(".org").equals(wanted, true) || it.label.equals(wanted, true) }
                // Small models also write "home archive" or "home_archive".
                ?: ARCHIVE_NAME.matchEntire(wanted)?.let { m -> notebooks.firstOrNull { it.name.equals(m.groupValues[1] + ".org" + Notebook.ARCHIVE_ENDING, true) } }
        }
        val noEntry = problem("no entry has this id. It may be deleted. Use search to find the entry.")
        val noNotebook = problem("no notebook has this name. The notebooks are: ${notebooks.filterNot { it.isArchive }.joinToString { it.name }}. The archives are: ${notebooks.filter { it.isArchive }.joinToString { it.name }.ifEmpty { "none" }}.")
        fun parent(): Result<EntryRef?> {
            if (arg("parent_id").isNullOrBlank()) return Result.success(null)
            return entry("parent_id")?.let { Result.success(it.notebook.ref(it.index)) } ?: Result.failure(NoSuchElementException())
        }

        return when (call.name) {
            "app_help" -> ToolResult.Info(Guide.help(arg("topic").orEmpty(), setup) ?: "Error: the topics are: ${Guide.TOPICS.keys.joinToString()}.")
            "find_alarm_stop" -> ToolResult.Info(findStops(arg("query").orEmpty(), setup))
            "list_notebooks" -> ToolResult.Info(
                notebooks.sortedBy { it.isArchive }.joinToString("\n") { n -> "${n.name}: ${n.doc.entries.size} entries, " + if (n.isArchive) "archive" else "${n.doc.entries.count { it.isOpen }} open tasks" }
                    .ifEmpty { "There are no notebooks yet." }
            )
            "read_notebook" -> notebook()?.let { n ->
                val size = n.doc.entries.size
                val from = (arg("skip")?.toDoubleOrNull()?.toInt() ?: 0).coerceIn(0, size)
                val lines = mutableListOf<String>()
                var length = 0
                while (from + lines.size < size && length < MAX_RESULT) lines += line(ids, n, from + lines.size, indent = true).also { length += it.length + 1 }
                val end = from + lines.size
                ToolResult.Info(if (size == 0) "This notebook is empty." else lines.joinToString("\n") + if (end < size) "\n(These are entries ${from + 1} to $end of $size. To read on, call this again with skip $end. To find something, use search.)" else "")
            } ?: noNotebook
            "read_entry" -> entry("id")?.let { f ->
                val children = f.notebook.doc.subtree(f.index).drop(1).joinToString("\n") { line(ids, f.notebook, it, indent = true) }
                ToolResult.Info(("Notebook: ${f.notebook.name}\n${f.entry.raw}" + if (children.isEmpty()) "" else "\nEntries under it:\n$children").short())
            } ?: noEntry
            "search" -> {
                val q = Query.parse(arg("query").orEmpty())
                val (old, current) = notebooks.flatMap { n ->
                    n.doc.entries.indices.filter { q.matches(n.doc, it, n.name, now.toLocalDate()) }.map { Query.Target(n.doc, it, n.name, now.toLocalDate()) to n }
                }.sortedWith { x, y -> q.comparator().compare(x.first, y.first) }.partition { it.second.isArchive }
                val withOld = arg("archives").toBoolean()
                val hits = if (withOld) current + old else current
                val more = if (!withOld && old.isNotEmpty()) "\n(The archives hold ${old.size} more. To see them, search again with archives set to true.)" else ""
                ToolResult.Info((if (hits.isEmpty()) "Nothing matches." else hits.joinToString("\n") { (t, n) -> line(ids, n, t.index) + " in ${n.name}" }).short() + more)
            }
            "agenda" -> {
                val from = arg("from")?.takeIf { it.isNotBlank() }?.let { parseWhen(it)?.date ?: return problem("'from' isn't a date.") } ?: now.toLocalDate()
                ToolResult.Info(agendaText(notebooks, from, (arg("days")?.toDoubleOrNull()?.toInt() ?: 7).coerceIn(1, 60), now.toLocalDate(), ids).short())
            }
            "create_entry" -> {
                val n = notebook() ?: return noNotebook
                val parent = parent().getOrElse { return noEntry }
                if (parent != null && parent.notebook != n.name) return problem("the parent is in ${parent.notebook}, not in ${n.name}.")
                edit(Entry.create(1, "", keywords = n.doc.keywords), a, now, setup, asked)
                    .fold({ ToolResult.Propose(Change(ChangeKind.CREATE, n.name, parent = parent, after = it.raw, isTimer = a.isTimer())) }, { problem(it.message.orEmpty()) })
            }
            "update_entry" -> {
                val f = entry("id") ?: return noEntry
                edit(f.entry, a, now, setup, asked).fold({
                    if (it.raw == f.entry.raw) problem("this changes nothing.")
                    else ToolResult.Propose(Change(ChangeKind.UPDATE, f.notebook.name, f.notebook.ref(f.index), before = f.entry.raw, after = it.raw, isTimer = a.isTimer()))
                }, { problem(it.message.orEmpty()) })
            }
            "move_entry" -> {
                val f = entry("ids") ?: return noEntry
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
                val f = entry("ids") ?: return noEntry
                if (f.notebook.isArchive && call.name == "archive_entry") return problem("this entry is already in the archive.")
                val kind = if (call.name == "archive_entry") ChangeKind.ARCHIVE else ChangeKind.DELETE
                ToolResult.Propose(Change(kind, f.notebook.name, f.notebook.ref(f.index), before = f.subtreeText()))
            }
            "send_reminder" -> {
                val at = arg("at")?.takeIf { it.isNotBlank() }?.let { parseWhen(it, asked) ?: return problem("'at' isn't a time.") }
                ToolResult.Remind(arg("text").orEmpty().trim(), at?.let { it.date.atTime(it.time ?: LocalTime.of(9, 0)) } ?: now, exact = arg("at").orEmpty().isFromNow())
            }
            "schedule_task" -> {
                val old = setup.tasks.firstOrNull { it.name.equals(arg("name")!!.trim(), true) }
                val at = parseWhen(arg("at")!!, asked) ?: return problem("'at' isn't a time. Use a form such as '2026-12-25 07:00 ++1d'.")
                val days = AlarmPlan.parseDays(arg("days"))
                if (days.isEmpty() && !arg("days").isNullOrBlank()) return problem("'days' must look like 'mon tue wed thu fri'.")
                val task = ScheduledTask(old?.id ?: "task-" + now.toString().filter { it.isLetterOrDigit() } + "-" + Integer.toHexString(arg("name").hashCode()), arg("name")!!.trim(), arg("prompt")!!.trim(), at.toString().trim('<', '>'), days, made = now)
                if (task.next == null) problem("this time has passed. It's $now now.") else ToolResult.Schedule(TaskChange(task, replaces = old != null))
            }
            "remove_task" -> setup.tasks.firstOrNull { it.name.equals(arg("name")!!.trim(), true) }?.let { ToolResult.Schedule(TaskChange(it, removes = true)) }
                ?: problem("no scheduled task has this name. The tasks are: ${setup.tasks.joinToString { it.name }.ifEmpty { "none" }}.")
            "ask_user" -> ToolResult.Ask(arg("question").orEmpty().trim(), a.list("choices").take(4))
            else -> problem("there is no tool named '${call.name}'.")
        }
    }

    private val WORD = Regex("""[\p{L}\p{N}]+""")
    private const val MAX_RELATED = 6
    private val ARCHIVE_NAME = Regex("""(.+?)(?:\.org)?[ _]archive""", RegexOption.IGNORE_CASE)

    /** Open notes whose titles share most of their words with [text], such as "Prune the roses" for "pruning roses". */
    fun related(text: String, notebooks: List<Notebook>, ids: IdBook): String {
        fun words(s: String) = WORD.findAll(s.lowercase()).map { it.value }.filter { it.length > 3 }.toSet()
        fun same(a: String, b: String): Boolean { val start = a.commonPrefixWith(b).length; return start == minOf(a.length, b.length) || start >= 4 && start * 3 >= maxOf(a.length, b.length) }
        val said = words(text)
        return notebooks.filterNot { it.isArchive }.flatMap { n -> n.doc.entries.indices.map { Found(n, it) } }.mapNotNull { f ->
            val title = if (f.entry.isDone) emptySet() else words(f.entry.title)
            val hits = title.count { t -> said.any { same(it, t) } }
            if (hits > 0 && hits * 2 >= title.size) f to hits.toDouble() / title.size + hits else null
        }.sortedByDescending { it.second }.take(MAX_RELATED).joinToString("\n") { (f, _) -> line(ids, f.notebook, f.index) + " in ${f.notebook.name}" }
    }

    private fun Found.subtreeText() = notebook.doc.subtreeEntries(index).joinToString("") { it.raw }

    private fun JsonObject.list(name: String): List<String> = when (val v = this[name]) {
        is JsonArray -> v.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> v.contentOrNull?.trim('[', ']')?.split(',', ':').orEmpty().map { it.trim(' ', '"') }
        else -> emptyList()
    }.filter { it.isNotBlank() }

    private val PART = Regex("""(\d+(?:\.\d+)?)\s*(s|sec|secs|seconds?|m|min|mins|minutes?|h|hr|hrs|hours?|d|days?|w|weeks?)(?![a-z])""")
    private val FROM_NOW = Regex("""(?:in\s+|\+\s*)?((?:(?:,|and)?\s*${PART.pattern}\s*)+)(?:from now|later)?(\s(?:\+\+|\.\+|\+)\d+[hdwmy])?""")
    private fun fromNow(text: String) = FROM_NOW.matchEntire(text.trim().trim('<', '>').lowercase())
    private fun String.isFromNow() = fromNow(this) != null
    private fun JsonObject.isTimer() = listOf("scheduled", "deadline").any { this[it].text().orEmpty().isFromNow() }

    /** The next whole minute, because org dates have no seconds. */
    fun wholeMinute(at: LocalDateTime): LocalDateTime = at.truncatedTo(ChronoUnit.MINUTES).let { if (it == at) it else it.plusMinutes(1) }

    /**
     * Accepts dates with or without org brackets and weekday names. With [asked], the time of the
     * user's message, it also accepts times such as "in 5 min", "+2h" and "in 3 days".
     */
    fun parseWhen(text: String, asked: LocalDateTime? = null): Timestamp? {
        if (asked != null) fromNow(text)?.let { m ->
            val parts = PART.findAll(m.groupValues[1]).map { it.groupValues[1].toDouble() to it.groupValues[2] }.toList()
            val seconds = parts.sumOf { (n, unit) -> n * when (unit[0]) { 's' -> 1; 'm' -> 60; 'h' -> 3600; 'd' -> 86_400; else -> 604_800 } }
            if (seconds > 3.2e9) return null
            val at = wholeMinute(asked.plusSeconds(seconds.toLong()))
            val whole = parts.all { (n, unit) -> unit[0] in "dw" && n % 1 == 0.0 }
            val plain = Timestamp(at.toLocalDate(), if (whole) null else at.toLocalTime())
            return m.groupValues.last().trim().ifEmpty { return plain }.let { Timestamp.parse(plain.toString().dropLast(1) + " $it>") }
        }
        val plain = text.trim().trim('<', '>', '[', ']').replace(Regex("""^(\d{4}-\d{2}-\d{2})T"""), "$1 ")
            .replace(Regex("""(\d{1,2}:\d{2}):\d{2}(?:\.\d+)?Z?"""), "$1")
        return Timestamp.parse("<$plain>")
    }

    private fun edit(entry: Entry, a: JsonObject, now: LocalDateTime, setup: Setup, asked: LocalDateTime): Result<Entry> = runCatching {
        fun arg(name: String) = a[name].text()
        fun date(name: String): Timestamp? = arg(name)?.takeIf { it.isNotBlank() }?.let {
            requireNotNull(parseWhen(it, asked)) { "'$name' isn't a date. Use a form such as '2026-12-24 10:00 +1w', or 'in 5 min'." }
        }
        var e = entry
        arg("title")?.let { require(it.isNotBlank()) { "'title' is empty." }; e = e.withHeadline(title = it) }
        arg("priority")?.let { p ->
            require(p.isBlank() || p.trim().length == 1 && p.trim()[0].uppercaseChar() in 'A'..'Z') { "'priority' must be one letter." }
            e = e.withHeadline(priority = p.trim().firstOrNull()?.uppercaseChar())
        }
        // Only 'reminder' turns a reminder off, so new tags never drop an alarm by accident.
        if ("tags" in a) e = e.withHeadline(tags = (a.list("tags").mapNotNull { Entry.cleanTag(it) } + entry.tags.filter { it in AppTags.all }).distinct())
        if (arg("scheduled") != null) e = e.withPlan("SCHEDULED", date("scheduled"))
        if (arg("deadline") != null) e = e.withPlan("DEADLINE", date("deadline"))
        if (arg("repeat_until") != null) e = e.withRepeatUntil(date("repeat_until")?.date)
        require(arg("repeat_until").isNullOrBlank() || (listOf(e.scheduled, e.deadline) + e.events.map { it.from }).any { it?.repeater != null }) {
            "'repeat_until' needs a date that repeats. Add the repeat to the date, such as '2026-12-24 08:00 ++1d' for every day."
        }
        arg("body")?.let { e = e.withText(it) }
        arg("state")?.trim()?.let { s ->
            val word = e.keywords.all.firstOrNull { it.equals(s, true) }
            require(s.isEmpty() || word != null) { "'state' must be one of: ${e.keywords.all.joinToString()}." }
            e = if (entry.title.isEmpty()) e.withHeadline(state = word) else e.changeState(word, now).entry
        }
        e = reminder(e, setup, entry.title.isEmpty()) { arg(it)?.trim() }
        // A small model often gets the clock wrong, and an alarm in the past would never ring.
        val setsAlarm = AppTags.ALARM in e.tags && !e.isDone && listOf("scheduled", "deadline", "reminder", "remind_before", "alarm_at").any { !arg(it).isNullOrBlank() }
        val due = listOfNotNull(e.scheduled, e.deadline).filter { it.repeater == null }
        if (setsAlarm && !a.isTimer() && due.isNotEmpty() && AlarmPlan.build(listOf(Notebook("x.org", Document.parse(e.raw))), now, setup.reminders, ahead = 1).isEmpty()) {
            error("this alarm would never ring, because its time has passed. It's ${now.toLocalDate()} ${Timestamp.clock(now.toLocalTime())} now. For a time from now, write 'in 5 min'.")
        }
        e
    }

    /** The values for 'alarm_stop' that fit the user's words. If nothing fits, the model gets every value. */
    private fun findStops(query: String, setup: Setup): String {
        val words = WORD.findAll(query.lowercase()).map { it.value }.filter { it.length > 2 }.toList()
        fun fits(name: String) = words.any { it in name.lowercase() } || name.lowercase() in query.lowercase()
        val saved = setup.codes.filter(::fits).map { "code:$it" } + setup.items.filter(::fits).map { "item:$it" }
        val things = ObjectCategories.search(query).map { "object:$it" }
        return if (saved.isEmpty() && things.isEmpty()) "Nothing fits these words. ${setup.saved()} Every common thing: ${ObjectCategories.ids.joinToString { "object:$it" }}."
        else "Values for 'alarm_stop', the closest first: ${(saved + things).joinToString()}. If the user left the choice to you, choose one that they have at home. Don't ask."
    }

    /** Models mix up saved items and common things, and leave the first word out. The name says which one it is. */
    private fun stopFrom(text: String, setup: Setup): StopMethod? {
        if (text.equals("button", true)) return StopMethod.Button
        val kind = text.substringBefore(':').trim().lowercase()
        val name = text.substringAfter(':').trim()
        val item = setup.items.firstOrNull { it.equals(name, true) }
        val thing = ObjectCategories.find(name)
        return when {
            kind == "code" -> StopMethod.parse(text)
            kind == "object" && thing == null && item != null -> StopMethod.Items(listOf(item))
            kind == "item" && item == null && thing != null -> StopMethod.Thing(thing)
            else -> if (kind != "item" && thing != null) StopMethod.Thing(thing) else StopMethod.parse(text)
        }
    }

    /** Sets the tags and properties that make ReOrgz remind the user. */
    private fun reminder(entry: Entry, setup: Setup, isNew: Boolean, arg: (String) -> String?): Entry {
        var e = entry
        fun set(name: String, value: String?) { e = e.withProperty(name, value) }
        val forAlarm = listOf("alarm_stop", "alarm_sound", "alarm_snooze", "alarm_at").any { !arg(it).isNullOrEmpty() }
        val style = arg("reminder")?.lowercase()?.trim(':') ?: if (forAlarm && AppTags.ALARM !in e.tags) "alarm" else null
        if (style != null) {
            require(style.isEmpty() || style in Guide.REMINDERS) { "'reminder' must be one of: ${Guide.REMINDERS.keys.joinToString()}." }
            val tag = Guide.REMINDERS[style]
            e = e.withHeadline(tags = e.tags.filter { it !in AppTags.all } + listOfNotNull(tag))
            set(AppTags.ALARM_OFF, null)
            if (tag == null) listOf(AppTags.ALARM_AT, AppTags.ALARM_LEAD, AppTags.ALARM_DISMISS, AppTags.ALARM_SOUND, AppTags.ALARM_SNOOZE, AppTags.ALARM_DAYS).forEach { set(it, null) }
        }
        arg("remind_before")?.let { v ->
            val lead = AlarmPlan.parseLead(v)
            require(v.isEmpty() || lead.isNotEmpty()) { "'remind_before' must look like '10min', '1h' or '1d 1h'." }
            // A new note with no early reminder needs no property.
            set(AppTags.ALARM_LEAD, if (lead.isEmpty() || isNew && lead == listOf(0)) null else AlarmPlan.formatLead(lead))
        }
        arg("remind_days")?.let { v ->
            val days = AlarmPlan.parseDays(v)
            require(v.isEmpty() || days.isNotEmpty()) { "'remind_days' must look like 'mon tue wed thu fri'." }
            set(AppTags.ALARM_DAYS, AlarmPlan.formatDays(days))
        }
        arg("alarm_stop")?.let { v ->
            val stop = stopFrom(v, setup)
            requireNotNull(stop) { "'alarm_stop' must be one of: ${Guide.STOPS}. To see which things work, call find_alarm_stop." }
            val missing = when (stop) {
                is StopMethod.Code -> listOf(stop.name).filter { n -> setup.codes.none { it.equals(n, true) } }
                is StopMethod.Items -> stop.names.filter { n -> setup.items.none { it.equals(n, true) } }
                else -> emptyList()
            }
            require(missing.isEmpty()) { "the user hasn't saved ${missing.joinToString()}. ${setup.saved()} The user can add one in Settings > Ways to stop alarms." }
            set(AppTags.ALARM_DISMISS, if (stop == StopMethod.Button) null else stop.text)
        }
        arg("alarm_sound")?.let { v ->
            val sound = v.lowercase().replace(' ', '_')
            require(v.isEmpty() || sound in Guide.SOUNDS) { "'alarm_sound' must be one of: ${Guide.SOUNDS.joinToString()}." }
            set(AppTags.ALARM_SOUND, sound.ifEmpty { null })
        }
        arg("alarm_snooze")?.let { v ->
            val minutes = v.toDoubleOrNull()?.toInt()
            require(v.isEmpty() || minutes != null && minutes in 0..120) { "'alarm_snooze' must be a number from 0 to 120." }
            set(AppTags.ALARM_SNOOZE, minutes?.toString())
        }
        arg("alarm_at")?.lowercase()?.let { v ->
            require(v.isEmpty() || v in listOf("deadline", "scheduled", "event", "all")) { "'alarm_at' must be deadline, scheduled, event or all." }
            set(AppTags.ALARM_AT, v.ifEmpty { null })
        }
        val asked = (Guide.REMINDERS[style] != null || AppTags.ALARM in e.tags && AppTags.ALARM !in entry.tags)
        require(!asked || e.scheduled != null || e.deadline != null || e.events.isNotEmpty()) { "a reminder needs a date. Give 'scheduled' or 'deadline' too." }
        return e
    }

    private fun line(ids: IdBook, n: Notebook, i: Int, indent: Boolean = false): String {
        val e = n.doc.entries[i]
        return buildString {
            if (indent) append("  ".repeat(e.level - 1))
            append("[").append(ids.of(n, i)).append("] ")
            e.state?.let { append(it).append(' ') }
            e.priority?.let { append("[#$it] ") }
            append(e.title)
            if (e.tags.isNotEmpty()) append(e.tags.joinToString(":", " :", ":"))
            e.scheduled?.let { append(" SCHEDULED: ").append(it) }
            e.deadline?.let { append(" DEADLINE: ").append(it) }
            e.repeatUntil?.let { append(" repeats until ").append(it) }
            // In an archive, what matters is when something happened.
            if (n.isArchive) { e.closed?.let { append(" CLOSED: ").append(it) }; e.property("ARCHIVE_TIME")?.let { append(" archived ").append(it) } }
        }
    }

    fun agendaText(notebooks: List<Notebook>, from: LocalDate, days: Int, today: LocalDate, ids: IdBook = IdBook(emptyList(), notebooks)): String =
        Agenda.build(notebooks, from, days, today).filterValues { it.isNotEmpty() }.entries.joinToString("\n") { (day, items) ->
            "$day ${day.dayOfWeek.name.take(3)}${if (day == today) " (today)" else ""}\n" + items.joinToString("\n") { i ->
                val late = if (i.daysLate > 0) " (${i.daysLate} days late)" else if (i.daysLeft > 0) " (due in ${i.daysLeft} days)" else ""
                "  [${ids.of(i.ref)}] ${i.time?.let { Timestamp.clock(it) + " " } ?: ""}${i.kind.name.lowercase()}: ${i.entry.state?.let { "$it " } ?: ""}${i.entry.title}$late in ${i.ref.notebook}"
            }
        }.ifEmpty { "Nothing is planned for these days." }

    private fun String.short() = if (length <= MAX_RESULT) this else take(MAX_RESULT) + "\n(The rest is cut. Use search or read_entry to see more.)"
}

sealed interface Applied {
    /**
     * New text for each notebook that changed. [shift] says where notes went, and [added] is how
     * many new ones came in at that place.
     */
    data class Done(val documents: Map<String, Document>, val shift: Shift, val added: Int = 0) : Applied
    /** Both sides changed the same part, or the entry is gone. */
    data object Expired : Applied
    /** The edited text isn't one org entry. */
    data object NotAnEntry : Applied
}

private fun nowhere(name: String) = Shift(name, IntRange.EMPTY, name)
private fun List<Entry>.sameAs(text: String): Boolean {
    fun plain(entries: List<Entry>) = entries.joinToString("") { it.withLevel(it.level - entries.first().level + 1).terminated().raw }.trimEnd()
    val old = Document.parse(text, first().keywords).entries
    return old.isNotEmpty() && plain(old) == plain(this)
}

/** A timer that ran out before the user approved it rings at the next minute. */
private fun Change.onTime(now: LocalDateTime): Change {
    if (!isTimer) return this
    val e = Document.parse(after).entries.singleOrNull() ?: return this
    val soon = Tools.wholeMinute(now.plusSeconds(1))
    var next = e
    fun late(t: Timestamp?) = t?.takeIf { it.time != null && it.start <= now }?.copy(date = soon.toLocalDate(), time = soon.toLocalTime())
    late(e.scheduled)?.let { next = next.withPlan("SCHEDULED", it) }
    late(e.deadline)?.let { next = next.withPlan("DEADLINE", it) }
    return if (next === e) this else copy(after = next.raw)
}

/** Makes an approved change. */
fun Change.apply(notebooks: List<Notebook>, now: LocalDateTime): Applied = onTime(now).applyNow(notebooks, now)

private fun Change.applyNow(notebooks: List<Notebook>, now: LocalDateTime): Applied {
    val home = notebooks.firstOrNull { it.name == notebook } ?: return Applied.Expired
    if (kind == ChangeKind.CREATE) {
        val added = Document.parse(after, home.doc.keywords)
        if (added.entries.isEmpty() || added.preamble.isNotBlank()) return Applied.NotAnEntry
        val under = parent?.let { home.find(it) ?: return Applied.Expired }
        val at = if (under == null) home.doc.entries.size else home.doc.subtree(under).last + 1
        return Applied.Done(mapOf(home.name to home.doc.append(under, added.entries)), Shift(home.name, IntRange.EMPTY, home.name, at), added.entries.size)
    }
    val found = target?.let { notebooks.find(it) } ?: return Applied.Expired
    val doc = found.notebook.doc
    val run = doc.subtree(found.index)
    return when (kind) {
        ChangeKind.UPDATE -> {
            val edited = Document.parse(after, doc.keywords)
            if (edited.entries.size != 1 || edited.preamble.isNotBlank()) return Applied.NotAnEntry
            val mine = edited.entries.single()
            val old = Document.parse(before, doc.keywords).entries.singleOrNull()
            val entry = if (old == null || listOf(found.entry).sameAs(before)) {
                if (old != null && mine.level == old.level) mine.withLevel(found.entry.level) else mine
            } else {
                // The note changed since the suggestion, so keep both changes if they fit together.
                fun level(e: Entry) = e.withLevel(1).terminated().raw
                val merged = Merger.merge(level(old), level(mine), level(found.entry), defaults = doc.keywords)
                val one = Document.parse(merged.text, doc.keywords).entries.singleOrNull()
                if (merged.conflicts.isNotEmpty() || one == null) return Applied.Expired
                one.withLevel(found.entry.level)
            }
            Applied.Done(mapOf(found.notebook.name to doc.replace(found.index, entry)), nowhere(found.notebook.name))
        }
        ChangeKind.DELETE -> {
            if (!doc.subtreeEntries(found.index).sameAs(before)) return Applied.Expired
            Applied.Done(mapOf(found.notebook.name to doc.remove(found.index)), Shift(found.notebook.name, run, null))
        }
        ChangeKind.ARCHIVE -> {
            val target = doc.archiveTarget(found.index, found.notebook.name).fileName
            val done = doc.archive(found.index, found.notebook.name, notebooks.firstOrNull { it.name == target }?.doc, now)
            // The archive can add a heading of its own, so look for the note from the end.
            val at = done.archive.entries.indexOfLast { it.title == found.entry.title && it.property("ARCHIVE_TIME") != null }
            Applied.Done(mapOf(target to done.archive, found.notebook.name to done.source), Shift(found.notebook.name, run, target, at))
        }
        ChangeKind.MOVE -> {
            if (parent != null && parent.notebook == found.notebook.name && found.notebook.find(parent)?.let { it in run } == true) return Applied.Expired
            val moved = doc.subtreeEntries(found.index)
            val left = Notebook(found.notebook.name, doc.remove(found.index))
            val into = if (home.name == left.name) left else home
            // Taking the note out can change which of two equal parents this is, so find it by its place.
            val under = parent?.let { p ->
                val i = home.find(p) ?: return Applied.Expired
                if (home.name == left.name && i > run.last) i - moved.size else i
            }
            val at = if (under == null) into.doc.entries.size else into.doc.subtree(under).last + 1
            Applied.Done(mapOf(left.name to left.doc, into.name to into.doc.append(under, moved)), Shift(left.name, run, into.name, at))
        }
        ChangeKind.CREATE -> error("handled above")
    }
}
