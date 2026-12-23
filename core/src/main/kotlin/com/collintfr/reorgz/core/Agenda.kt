package com.collintfr.reorgz.core

import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Query
import com.collintfr.orgzly.TimeRange
import com.collintfr.orgzly.TimeUnit
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil
import java.time.LocalDate
import java.time.LocalTime

enum class DateKind { SCHEDULED, DEADLINE, EVENT }

/**
 * One line in the agenda. [due] is the real date, which differs from [day] for late tasks and
 * for deadlines that are coming up.
 */
data class AgendaItem(
    val ref: EntryRef, val entry: Entry, val tags: List<String>, val kind: DateKind,
    val day: LocalDate, val due: LocalDate, val time: LocalTime?, val endTime: LocalTime?,
    val repeats: Boolean, val isFuture: Boolean,
) {
    val daysLate: Long get() = if (isFuture) 0 else (day.toEpochDay() - due.toEpochDay()).coerceAtLeast(0)
    val daysLeft: Long get() = (due.toEpochDay() - day.toEpochDay()).coerceAtLeast(0)
}

object Agenda {
    const val WARNING_DAYS = 14L

    /**
     * Every date in this repeat from [from] to [to], up to the end date of the repeat. The date
     * in the file always counts, so a wrong end date never hides a task.
     */
    fun occurrences(stamp: Timestamp, from: LocalDate, to: LocalDate, until: LocalDate?): List<Timestamp> {
        val last = if (until != null && until < to) maxOf(until, stamp.date) else to
        val first = if (stamp.date >= from) stamp else {
            if ((stamp.repeater?.value ?: 0) <= 0) return emptyList()
            stamp.nextAfter(from.minusDays(1).atTime(LocalTime.MAX))
        }
        if ((stamp.repeater?.value ?: 0) <= 0) return listOf(first).filter { it.date <= to }
        // An hourly repeat shows once for each day.
        return generateSequence(first) { it.shift() }.takeWhile { it.date <= minOf(last, to) }
            .let { if (stamp.repeater?.unit == TimeUnit.HOUR) it.distinctBy { s -> s.date } else it }.toList()
    }

    /**
     * The agenda for [days] days from [from]. Late tasks and warnings appear on [today] only.
     * Set [everyDate] for the calendar, which shows each date on its own day and no warnings.
     */
    fun build(
        notebooks: List<Notebook>, from: LocalDate, days: Int, today: LocalDate,
        query: Query? = null, everyDate: Boolean = false, showDone: Boolean = false,
    ): Map<LocalDate, List<AgendaItem>> {
        val to = from.plusDays(days - 1L)
        val items = mutableListOf<AgendaItem>()
        for (n in notebooks) if (!n.isArchive) n.doc.entries.forEachIndexed { i, e ->
            if (e.scheduled == null && e.deadline == null && e.events.isEmpty()) return@forEachIndexed
            if (e.isDone && !showDone) return@forEachIndexed
            val tags = n.doc.allTags(i)
            if (Entry.ARCHIVE_TAG in tags || query?.matches(n.doc, i, n.name, today) == false) return@forEachIndexed
            val ref by lazy { n.ref(i) }
            val until = e.repeatUntil

            fun add(kind: DateKind, s: Timestamp, day: LocalDate, future: Boolean = false) {
                items += AgendaItem(ref, e, tags, kind, day, s.date, s.time, s.endTime, s.repeater != null, future)
            }

            fun task(kind: DateKind, s: Timestamp) {
                val pinned = !everyDate && !e.isDone && today in from..to
                val warnFrom = if (kind == DateKind.DEADLINE) s.warningDate(WARNING_DAYS) else null
                if (pinned && s.date < today) add(kind, s, today)
                else if (pinned && s.date > today && warnFrom != null && warnFrom <= today) add(kind, s, today)
                // A repeat that is late shows today, and its next dates still show on their days.
                val shown = occurrences(if (e.isDone) s.copy(repeater = null) else s, from, to, until)
                shown.forEach { if (!(pinned && s.date < today && it.date == today)) add(kind, it, it.date, it.date > s.date) }
            }
            e.scheduled?.let { task(DateKind.SCHEDULED, it) }
            e.deadline?.let { task(DateKind.DEADLINE, it) }
            e.events.forEach { range: TimeRange ->
                val end = range.to
                if (end == null) occurrences(range.from, from, to, until).forEach { add(DateKind.EVENT, it, it.date, true) }
                else generateSequence(maxOf(from, range.from.date)) { it.plusDays(1) }.takeWhile { it <= minOf(to, end.date) }.forEach { day ->
                    val edge = if (day == range.from.date) range.from else if (day == end.date) end else range.from.copy(time = null, endTime = null)
                    add(DateKind.EVENT, edge.copy(date = day), day, true)
                }
            }
        }
        val order = compareBy<AgendaItem>(
            { it.time ?: LocalTime.MAX }, { -it.daysLate }, { it.daysLeft }, { it.entry.priority ?: 'B' }, { it.entry.title },
        )
        val byDay = items.groupBy { it.day }
        return generateSequence(from) { it.plusDays(1) }.take(days).associateWith { byDay[it].orEmpty().sortedWith(order) }
    }
}

/** What the "When" screen shows before you save. */
object Schedule {
    /** The next [count] dates if you finish each one on its day. */
    fun preview(stamp: Timestamp, until: LocalDate?, count: Int = 5): List<Timestamp> =
        if ((stamp.repeater?.value ?: 0) <= 0) listOf(stamp)
        else generateSequence(stamp) { it.shift() }.take(count).takeWhile { until == null || it.date <= until }.toList()
}

/** Puts recent and common words first. */
object Recent {
    const val LIMIT = 30

    fun use(recent: List<String>, name: String): List<String> = (listOf(name) + (recent - name)).take(LIMIT)

    /** Tags that match [typed]: recent ones first, then the most common. */
    fun rank(recent: List<String>, counts: Map<String, Int>, typed: String = ""): List<String> {
        val all = (recent.filter { it in counts || counts.isEmpty() } + counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() }
        ).map { it.key }).distinct()
        return all.filter { it.startsWith(typed, true) } + all.filter { !it.startsWith(typed, true) && it.contains(typed, true) }
    }

    fun countTags(notebooks: List<Notebook>): Map<String, Int> =
        notebooks.filterNot { it.isArchive }.flatMap { n -> n.doc.entries.flatMap { it.tags } + n.doc.fileTags }.groupingBy { it }.eachCount()
}
