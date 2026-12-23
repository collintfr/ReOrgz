package com.collintfr.orgzly

import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The search language from Orgzly: "s.today", "it.todo t.work", ".t.home", "(p.a or p.b) o.d".
 * A search with an "ad.7" part shows an agenda for that many days.
 */
data class Query(val condition: Condition?, val order: List<Order>, val agendaDays: Int?) {

    fun matches(doc: Document, index: Int, notebook: String, today: LocalDate): Boolean =
        condition?.test(Target(doc, index, notebook, today)) ?: true

    class Target(val doc: Document, val index: Int, val notebook: String, val today: LocalDate) {
        val entry: Entry get() = doc.entries[index]
    }

    sealed interface Condition {
        fun test(t: Target): Boolean
    }

    data class And(val parts: List<Condition>) : Condition {
        override fun test(t: Target) = parts.all { it.test(t) }
    }

    data class Or(val parts: List<Condition>) : Condition {
        override fun test(t: Target) = parts.any { it.test(t) }
    }

    data class Not(val part: Condition) : Condition {
        override fun test(t: Target) = !part.test(t)
    }

    data class Text(val text: String) : Condition {
        override fun test(t: Target) = t.entry.title.contains(text, true) || t.entry.body.contains(text, true)
    }

    data class Notebook(val name: String) : Condition {
        override fun test(t: Target) = t.notebook.removeSuffix(".org").equals(name, true)
    }

    data class State(val state: String) : Condition {
        override fun test(t: Target) = t.entry.state.equals(state, true)
    }

    data class StateType(val type: String) : Condition {
        override fun test(t: Target) = when (type) {
            "todo" -> t.entry.isOpen
            "done" -> t.entry.isDone
            else -> t.entry.state == null
        }
    }

    data class Priority(val priority: Char?) : Condition {
        override fun test(t: Target) = t.entry.priority == priority
    }

    data class Tag(val tag: String, val own: Boolean) : Condition {
        override fun test(t: Target) =
            (if (own) t.entry.tags else t.doc.allTags(t.index)).any { it.contains(tag, true) }
    }

    enum class Field { SCHEDULED, DEADLINE, CLOSED, CREATED, EVENT }
    enum class Relation(val word: String) { EQ("eq"), NE("ne"), LT("lt"), LE("le"), GT("gt"), GE("ge") }

    /** [days] counts from today. Null means the entry has no such date. */
    data class Date(val field: Field, val relation: Relation, val days: Long?, val unit: TimeUnit = TimeUnit.DAY) : Condition {
        override fun test(t: Target): Boolean {
            val dates = when (field) {
                Field.SCHEDULED -> listOfNotNull(t.entry.scheduled?.date)
                Field.DEADLINE -> listOfNotNull(t.entry.deadline?.date)
                Field.CLOSED -> listOfNotNull(t.entry.closed?.date)
                Field.CREATED -> listOfNotNull(t.entry.property("CREATED")?.let { Timestamp.parse(it) }?.date)
                Field.EVENT -> t.entry.events.flatMap { listOfNotNull(it.from.date, it.to?.date) }
            }
            if (days == null) return dates.isEmpty() == (relation != Relation.NE)
            val limit = t.today.atStartOfDay().add(days, unit).toLocalDate()
            return dates.any {
                when (relation) {
                    Relation.EQ -> it == limit
                    Relation.NE -> it != limit
                    Relation.LT -> it < limit
                    Relation.LE -> it <= limit
                    Relation.GT -> it > limit
                    Relation.GE -> it >= limit
                }
            }
        }
    }

    enum class SortBy { NOTEBOOK, TITLE, SCHEDULED, DEADLINE, EVENT, CREATED, CLOSED, PRIORITY, STATE, POSITION }
    data class Order(val by: SortBy, val descending: Boolean)

    fun comparator(): Comparator<Target> {
        fun date(get: (Entry) -> Timestamp?): (Target) -> LocalDateTime = { get(it.entry)?.start ?: LocalDateTime.MAX }
        val chosen = order.map { o ->
            val c: Comparator<Target> = when (o.by) {
                SortBy.NOTEBOOK -> compareBy { it.notebook.lowercase() }
                SortBy.TITLE -> compareBy { it.entry.title.lowercase() }
                SortBy.SCHEDULED -> compareBy(date { it.scheduled })
                SortBy.DEADLINE -> compareBy(date { it.deadline })
                SortBy.CLOSED -> compareBy(date { it.closed })
                SortBy.CREATED -> compareBy(date { e -> e.property("CREATED")?.let { Timestamp.parse(it) } })
                SortBy.EVENT -> compareBy(date { e -> e.events.minByOrNull { it.from.start }?.from })
                SortBy.PRIORITY -> compareBy { it.entry.priority ?: 'B' }
                SortBy.STATE -> compareBy { t -> t.entry.keywords.all.indexOf(t.entry.state).let { if (it < 0) Int.MAX_VALUE else it } }
                SortBy.POSITION -> compareBy { it.index }
            }
            if (o.descending) c.reversed() else c
        }
        return (chosen + compareBy<Target> { it.notebook.lowercase() } + compareBy<Target> { it.index }).reduce { a, b -> a.then(b) }
    }

    companion object {
        private val TOKEN = Regex("""\(|\)|"(?:\\.|[^"\\])*"|(?:[^\s()"]|"(?:\\.|[^"\\])*")+""")
        private val INTERVAL = Regex("""^([+-]?)(\d+)([hdwmy])$""")
        private val DATE_KEYS = mapOf(
            "s" to Field.SCHEDULED, "d" to Field.DEADLINE, "c" to Field.CLOSED, "cr" to Field.CREATED, "e" to Field.EVENT,
        )
        private val SORT_KEYS = mapOf(
            "b" to SortBy.NOTEBOOK, "book" to SortBy.NOTEBOOK, "notebook" to SortBy.NOTEBOOK, "t" to SortBy.TITLE, "title" to SortBy.TITLE,
            "s" to SortBy.SCHEDULED, "sched" to SortBy.SCHEDULED, "scheduled" to SortBy.SCHEDULED,
            "d" to SortBy.DEADLINE, "dead" to SortBy.DEADLINE, "deadline" to SortBy.DEADLINE,
            "e" to SortBy.EVENT, "event" to SortBy.EVENT, "cr" to SortBy.CREATED, "created" to SortBy.CREATED,
            "c" to SortBy.CLOSED, "close" to SortBy.CLOSED, "closed" to SortBy.CLOSED,
            "p" to SortBy.PRIORITY, "pri" to SortBy.PRIORITY, "prio" to SortBy.PRIORITY, "priority" to SortBy.PRIORITY,
            "state" to SortBy.STATE, "st" to SortBy.STATE, "pos" to SortBy.POSITION, "position" to SortBy.POSITION,
        )

        fun parse(text: String): Query {
            val order = mutableListOf<Order>()
            var agenda: Int? = null
            val tokens = TOKEN.findAll(text).map { it.value }.filter { token ->
                val sort = Regex("""^(\.?)o\.(\w+)$""").find(token)?.let { m -> SORT_KEYS[m.groupValues[2]]?.let { Order(it, m.groupValues[1] == ".") } }
                val days = Regex("""^ad\.(\d+)$""").find(token)?.groupValues?.get(1)?.toIntOrNull()
                if (sort != null) order += sort
                if (days != null) agenda = days.coerceIn(1, 366)
                sort == null && days == null
            }.toList()
            var at = 0
            fun any(): Condition? {
                val groups = mutableListOf<Condition>()
                var all = mutableListOf<Condition>()
                fun close() {
                    if (all.isNotEmpty()) groups += all.singleOrNull() ?: And(all)
                    all = mutableListOf()
                }
                while (at < tokens.size) {
                    when (val token = tokens[at++]) {
                        ")" -> break
                        "(" -> any()?.let { all += it }
                        "or" -> close()
                        "and" -> Unit
                        else -> all += term(token)
                    }
                }
                close()
                return if (groups.size > 1) Or(groups) else groups.firstOrNull()
            }
            val parts = mutableListOf<Condition>()
            while (at < tokens.size) any()?.let { parts += it }
            return Query(parts.singleOrNull() ?: parts.takeIf { it.isNotEmpty() }?.let { And(it) }, order, agenda)
        }

        private fun unquote(text: String) = if (text.length >= 2 && text.startsWith('"') && text.endsWith('"'))
            text.substring(1, text.length - 1).replace("\\\"", "\"").replace("\\\\", "\\") else text

        private fun term(token: String): Condition {
            if (token.startsWith('"')) return Text(unquote(token))
            val negated = token.startsWith('.')
            val body = if (negated) token.drop(1) else token
            val key = body.substringBefore('.', "")
            val value = unquote(body.substringAfter('.', ""))
            val found: Condition? = if (value.isEmpty()) null else when (key) {
                "b" -> Notebook(value)
                "i" -> State(value)
                "it" -> value.lowercase().takeIf { it in setOf("todo", "done", "none") }?.let(::StateType)
                "p", "ps" -> value.singleOrNull()?.let { Priority(it.uppercaseChar()) }
                "t" -> Tag(value, own = false)
                "tn" -> Tag(value, own = true)
                in DATE_KEYS -> date(DATE_KEYS.getValue(key), value)
                else -> null
            }
            return when {
                found == null -> Text(token)
                negated -> Not(found)
                else -> found
            }
        }

        private fun date(field: Field, value: String): Condition? {
            val relation = Relation.entries.firstOrNull { value.startsWith(it.word + ".") }
            val span = if (relation == null) value else value.substringAfter('.')
            // Orgzly reads "s.today" as "today or earlier" and "c.today" as "today or later".
            val default = if (field == Field.CLOSED || field == Field.CREATED) Relation.GE else Relation.LE
            val r = relation ?: default
            return when (span.lowercase()) {
                "none", "no" -> Date(field, if (r == Relation.NE) r else Relation.EQ, null)
                "today", "tod" -> Date(field, r, 0)
                "tomorrow", "tmrw", "tom" -> Date(field, r, 1)
                "yesterday" -> Date(field, r, -1)
                else -> INTERVAL.find(span)?.let { m ->
                    val (sign, count, unit) = m.destructured
                    count.toLongOrNull()?.takeIf { it <= 100_000 }?.let {
                        Date(field, r, if (sign == "-") -it else it, TimeUnit.of(unit[0]))
                    }
                }
            }
        }
    }
}
