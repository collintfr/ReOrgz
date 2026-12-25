package com.collintfr.reorgz.core

import com.collintfr.orgzly.Query
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgendaTest {
    private fun titles(text: String, days: Int = 3, from: LocalDate = TODAY, everyDate: Boolean = false, query: String? = null) =
        Agenda.build(listOf(book(text)), from, days, TODAY, query?.let { Query.parse(it) }, everyDate)
            .mapValues { (_, items) -> items.map { it.entry.title } }.filterValues { it.isNotEmpty() }

    @Test
    fun `every open task with a date shows, and none shows after its repeat ends`() = forAll(make = { notebook() }) { n ->
        val agenda = Agenda.build(listOf(n), TODAY, 60, TODAY)
        val shown = agenda.values.flatten()
        n.doc.entries.forEachIndexed { i, e ->
            val open = !e.isDone && (e.scheduled != null || e.deadline != null)
            assertEquals(open && listOfNotNull(e.scheduled, e.deadline).any { it.date <= TODAY.plusDays(59) }, shown.any { it.ref == n.ref(i) })
        }
        shown.filter { it.isFuture }.forEach { item -> assertTrue(item.entry.repeatUntil == null || item.day <= item.entry.repeatUntil!!) }
        // One date never shows twice on the same day.
        agenda.values.forEach { items -> assertEquals(items.size, items.distinctBy { listOf(it.ref, it.kind) }.size) }
    }

    @Test
    fun `an hourly repeat without a time shows once and doesn't freeze the agenda`() {
        assertEquals(mapOf(TODAY to listOf("Stretch")), titles("* TODO Stretch\nSCHEDULED: <$TODAY +1h>"))
        assertEquals(1, Schedule.preview(Timestamp.parse("<$TODAY +1h>")!!, null).size)
    }

    @Test
    fun `late tasks and warnings show today`() {
        val text = """
            * TODO Late
            SCHEDULED: <2026-12-20 Sun>
            * TODO Soon
            DEADLINE: <2026-12-30 Wed>
            * TODO Far
            DEADLINE: <2027-01-30 Sat>
            * TODO Short warning
            DEADLINE: <2026-12-25 Fri -1d>
            * DONE Finished
            SCHEDULED: <2026-12-23 Wed>
        """
        assertEquals(mapOf(TODAY to listOf("Late", "Soon"), TODAY.plusDays(2) to listOf("Short warning")), titles(text))
        val today = Agenda.build(listOf(book(text)), TODAY, 1, TODAY).getValue(TODAY)
        assertEquals(listOf(3L to 0L, 0L to 7L), today.map { it.daysLate to it.daysLeft })
    }

    @Test
    fun `each task has exactly one group on a day, and only one-time tasks count as late`() = forAll(make = { Triple(notebook(), notebook("work.org"), of(0, 3, 14, 40)) }) { (a, b, coming) ->
        val books = listOf(a, b)
        val page = Agenda.page(books, 7, TODAY, coming)
        val all = Agenda.build(books, TODAY, 7, TODAY, warningDays = coming.toLong())
        val today = page.coming + page.late + page.days.getValue(TODAY).values.flatten()
        assertEquals(today.size, today.distinctBy { it.ref to it.kind }.size)
        val hidden = all.getValue(TODAY).toSet() - today.toSet()
        assertTrue(hidden.all { it.daysLeft > 0 && (coming == 0 || it.repeats) })
        all.filterKeys { it != TODAY }.forEach { (day, items) -> assertEquals(items.toSet(), page.days.getValue(day).values.flatten().toSet()) }
        assertTrue(page.late.none { it.repeats } && page.late.all { it.daysLate > 0 } && page.coming.all { it.daysLeft in 1..maxOf(coming, 0).toLong() })
        for (parts in page.days.values) {
            assertEquals(parts.keys.sorted(), parts.keys.toList())
            parts[DayPart.WITH_TIME].orEmpty().let { items -> assertEquals(items.sortedBy { it.time }.map { it.time }, items.map { it.time }) }
        }
    }

    @Test
    fun `a late repeat shows today and on its next dates`() {
        val text = "* TODO Water\nSCHEDULED: <2026-12-21 Mon +2d>"
        assertEquals(setOf(TODAY, TODAY.plusDays(2)), titles(text).keys)
        assertEquals(setOf(TODAY.minusDays(2), TODAY, TODAY.plusDays(2)), titles(text, 5, TODAY.minusDays(2), everyDate = true).keys)
    }

    @Test
    fun `events, ranges and searches`() {
        val text = "* Trip <2026-12-24 Thu>--<2026-12-26 Sat>\n* Party <2026-12-23 Wed 20:00> :fun:\n* Old :ARCHIVE:\n<2026-12-23 Wed>"
        assertEquals(mapOf(TODAY to listOf("Party <2026-12-23 Wed 20:00>")), titles(text, query = "t.fun"))
        assertEquals(setOf(TODAY, TODAY.plusDays(1), TODAY.plusDays(2)), titles(text).keys)
    }

    @Test
    fun `the preview stops at the end date`() {
        val monthly = Timestamp.parse("<2026-12-01 Tue +1m>")!!
        assertEquals(listOf(12, 1, 2), Schedule.preview(monthly, LocalDate.of(2027, 2, 1)).map { it.date.monthValue })
        assertEquals(5, Schedule.preview(monthly, null).size)
        assertEquals(1, Schedule.preview(monthly.copy(repeater = null), null).size)
    }

    @Test
    fun `recent tags come first`() {
        val counts = mapOf("work" to 9, "home" to 2, "walk" to 1)
        assertEquals(listOf("walk", "work", "home"), Recent.rank(Recent.use(listOf("gone"), "walk"), counts))
        assertEquals(listOf("walk", "work"), Recent.rank(listOf("walk"), counts, "w"))
        assertEquals(listOf("a", "b"), Recent.use(listOf("b", "a"), "a"))
        assertEquals(mapOf("x" to 2, "f" to 1), Recent.countTags(listOf(book("#+FILETAGS: :f:\n* A :x:\n* B :x:"))))
    }

    @Test
    fun `a reference finds its entry among copies`() = forAll(make = { notebook() }) { n ->
        n.doc.entries.indices.forEach { i ->
            assertEquals(i, n.find(n.ref(i)))
            assertEquals(i, listOf(n).find(n.ref(i).handle)!!.index)
        }
    }
}
