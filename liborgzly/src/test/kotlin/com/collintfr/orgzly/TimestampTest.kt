package com.collintfr.orgzly

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimestampTest {
    private val now = LocalDateTime.of(2026, 12, 23, 10, 0)

    @Test
    fun `a printed date reads back the same`() = forAll(gen {
        stamp().let { s -> s.copy(active = chance(50), endTime = if (s.time != null && chance(40)) time() else null) }
    }) { assertEquals(it, Timestamp.parse(it.toString())) }

    @Test
    fun `finishing a task moves its date by the rule`() = forAll(gen { stamp(100) to moment() }, 1000) { (s, at) ->
        val next = s.afterDone(at)
        val kind = s.repeater!!.kind
        if (kind == RepeatKind.FROM_DATE) assertEquals(s.shift(), next)
        else if (s.repeater!!.unit != TimeUnit.HOUR || kind == RepeatKind.NEXT_FUTURE) assertTrue(next.start > at, "$s at $at gave $next")
        if (kind != RepeatKind.FROM_DONE) assertTrue(next.start > s.start)
        assertEquals(s.repeater, next.repeater)
        assertEquals(s.time == null, next.time == null)
    }

    @Test
    fun `the next date is the first one that is not past`() = forAll(gen { stamp(100) to moment() }) { (s, at) ->
        val next = s.nextAfter(at)
        assertTrue(next.start > at)
        val steps = generateSequence(s) { it.shift() }
        assertEquals(steps.first { it.start > at }, next)
    }

    @Test
    fun `a repeat stops at its end date`() = forAll(gen { Triple(stamp(100), moment(), date()) }) { (s, at, until) ->
        val entry = Entry.create(1, "Rent", "TODO").withPlan("SCHEDULED", s).withRepeatUntil(until)
        assertEquals(until, entry.repeatUntil)
        val (after, repeated) = entry.changeState("DONE", at)
        if (repeated) assertTrue(after.scheduled!!.date <= until) else assertTrue(after.isDone && s.afterDone(at).date > until)
        assertEquals(repeated, after.isOpen)
    }

    @Test
    fun `finishing and reopening a plain task`() {
        val e = Entry.parse("* TODO A\nDEADLINE: <2026-12-20 Sun>\n")
        val done = e.changeState("DONE", now).entry
        assertEquals("* DONE A\nCLOSED: [2026-12-23 Wed 10:00] DEADLINE: <2026-12-20 Sun>\n", done.raw)
        assertEquals(e.raw, done.changeState("TODO", now).entry.raw)
    }

    @Test
    fun `dates that do not exist are not dates`() {
        assertNull(Timestamp.parse("<2026-02-30 Mon>"))
        assertNull(Timestamp.parse("<2026-02-20 Fri 25:00>"))
        assertEquals(LocalDate.of(2026, 2, 1), Timestamp.parse("<2026-02-01>")!!.date)
        assertEquals("<2026-02-01 Sun 09:05>", Timestamp.parse("<2026-02-01 dim. 9:05>").toString())
    }

    @Test
    fun `finds dates and ranges in text`() {
        val found = TimeRange.findActive("a <2026-01-01 Thu>--<2026-01-03 Sat> b [2026-01-02 Fri] c <2026-01-05 Mon>")
        assertEquals(2, found.size)
        assertTrue(LocalDate.of(2026, 1, 2) in found[0])
        assertTrue(LocalDate.of(2026, 1, 4) !in found[0])
    }

    @Test
    fun `an hourly repeat without a time stops at today`() =
        assertEquals("<2026-12-23 Wed ++1h>", Timestamp.parse("<2026-12-20 Sun ++1h>")!!.afterDone(now).toString())

    @Test
    fun `a warning starts before the date`() {
        val day = LocalDate.of(2026, 1, 15)
        assertEquals(day.minusDays(14), Timestamp(day).warningDate(14))
        assertEquals(day.minusDays(3), Timestamp.parse("<2026-01-15 Thu -3d>")!!.warningDate(14))
        assertEquals(LocalDate.of(2025, 12, 15), Timestamp.parse("<2026-01-15 Thu -1m>")!!.warningDate(14))
    }

    @Test
    fun `an end time moves with an hourly repeat`() =
        assertEquals("<2026-01-01 Thu 12:00-13:30 +2h>", Timestamp.parse("<2026-01-01 Thu 10:00-11:30 +2h>")!!.shift().toString())
}
