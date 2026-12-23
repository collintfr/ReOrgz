package com.collintfr.orgzly

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class QueryTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val doc = Document.parse(
        """
        * TODO [#A] Pay rent :home:
        DEADLINE: <2026-12-24 Thu>
        * DONE Call Ann
        CLOSED: [2026-12-22 Tue 10:00]
        * Notes :work:
        ** TODO Write plan
        SCHEDULED: <2026-12-20 Sun>
        Draft (first)
        ** Trip <2026-12-30 Wed>--<2027-01-02 Sat>
        """.trimIndent()
    )

    private fun search(text: String): List<String> {
        val q = Query.parse(text)
        return doc.entries.indices.filter { q.matches(doc, it, "home.org", today) }
            .map { Query.Target(doc, it, "home.org", today) }.sortedWith(q.comparator()).map { it.entry.title.substringBefore(" <") }
    }

    @Test
    fun `finds entries by each kind of rule`() {
        val expected = mapOf(
            "i.todo" to listOf("Pay rent", "Write plan"),
            "it.done" to listOf("Call Ann"),
            "it.none" to listOf("Notes", "Trip"),
            "p.a" to listOf("Pay rent"),
            "t.work" to listOf("Notes", "Write plan", "Trip"),
            "tn.work" to listOf("Notes"),
            "t.work .tn.work" to listOf("Write plan", "Trip"),
            "b.home it.todo" to listOf("Pay rent", "Write plan"),
            "b.other" to emptyList(),
            "s.today" to listOf("Write plan"),
            "s.eq.today" to emptyList(),
            "s.ge.-3d" to listOf("Write plan"),
            "s.gt.-3d" to emptyList(),
            "d.tomorrow" to listOf("Pay rent"),
            "d.lt.1d" to emptyList(),
            "d.ne.1d" to emptyList(),
            "s.none it.todo" to listOf("Pay rent"),
            "s.ne.none" to listOf("Write plan"),
            "c.yesterday" to listOf("Call Ann"),
            "e.ge.1w" to listOf("Trip"),
            "\"(first)\"" to listOf("Write plan"),
            "p.a or it.done" to listOf("Pay rent", "Call Ann"),
            "(p.a or it.none) t.work" to listOf("Notes", "Trip"),
            "it.todo o.s" to listOf("Write plan", "Pay rent"),
            "it.todo .o.t" to listOf("Write plan", "Pay rent"),
            "x.y" to emptyList(),
        )
        assertEquals(expected, expected.mapValues { search(it.key) })
    }

    @Test
    fun `an agenda search has a number of days`() = assertEquals(7, Query.parse("it.todo ad.7").agendaDays)

    @Test
    fun `any text is a valid search`() = forAll(gen {
        List(nextInt(8)) { of("(", ")", "or", "and", ".", "s.", "o.", "\"", "t.a", ".", "s.le.9999999999d", "ad.0", words()) }.joinToString(of(" ", ""))
    }) { assertNotNull(search(it)) }
}
