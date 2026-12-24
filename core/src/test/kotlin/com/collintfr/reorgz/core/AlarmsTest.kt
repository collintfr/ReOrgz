package com.collintfr.reorgz.core

import com.collintfr.orgzly.repeatUntil
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlarmsTest {
    private val settings = ReminderSettings()
    private fun plan(text: String, s: ReminderSettings = settings) = AlarmPlan.build(listOf(book(text)), NOW, s)

    @Test
    fun `rings are in the future, in order, and stop when the repeat ends`() = forAll(make = { notebook() }) { n ->
        val rings = AlarmPlan.build(listOf(n), NOW, settings)
        assertEquals(rings.sortedBy { it.at }, rings)
        rings.forEach { r ->
            val e = n.doc.entries[n.find(r.ref)!!]
            assertTrue(r.at > NOW && !e.isDone)
            assertTrue(e.repeatUntil == null || r.due.toLocalDate() <= e.repeatUntil!! || r.due.toLocalDate() in listOf(e.scheduled?.date, e.deadline?.date))
            assertEquals("alarm" in e.tags, r.style == NotifyStyle.ALARM)
            if (e.property("ALARM_DAYS") != null) assertTrue(r.due.dayOfWeek in setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))
        }
        // The list of alarms shows every open note with an alarm, and the time when each one really rings next.
        val lines = AlarmPlan.list(listOf(n), NOW, settings)
        assertEquals(n.doc.entries.count { "alarm" in it.tags && !it.isDone }, lines.size)
        assertEquals(rings.filter { it.style == NotifyStyle.ALARM }.groupBy { it.ref }.mapValues { it.value.first().at }, lines.mapNotNull { l -> l.next?.let { l.ref to it.at } }.toMap())
        // Turned off, an alarm keeps its settings and stays quiet.
        val off = Notebook(n.name, com.collintfr.orgzly.Document.parse(n.doc.entries.joinToString("") { it.withProperty("ALARM_OFF", "t").raw }))
        assertTrue(AlarmPlan.build(listOf(off), NOW, settings).none { it.style == NotifyStyle.ALARM })
        assertEquals(lines.size, AlarmPlan.list(listOf(off), NOW, settings).count { it.isOff && it.next == null })
    }

    @Test
    fun `an alarm rings at the deadline, then the scheduled time, then the event`() {
        fun due(text: String) = plan(text).map { it.due }.distinct()
        val s = "SCHEDULED: <2026-12-24 Thu 08:00>"
        val d = "DEADLINE: <2026-12-25 Fri 09:00>"
        val e = "<2026-12-26 Sat 10:00>"
        assertEquals(listOf(TODAY.plusDays(2).atTime(9, 0)), due("* TODO A :alarm:\n$s $d\n$e"))
        assertEquals(listOf(TODAY.plusDays(1).atTime(8, 0)), due("* TODO A :alarm:\n$s\n$e"))
        assertEquals(listOf(TODAY.plusDays(3).atTime(10, 0)), due("* TODO A :alarm:\n$e"))
        fun at(where: String) = due("* TODO A :alarm:\n$s $d\n:PROPERTIES:\n:ALARM_AT: $where\n:END:\n$e").size
        assertEquals(listOf(1, 1, 1, 3), listOf("scheduled", "deadline", "event", "all").map(::at))
    }

    @Test
    fun `styles come from tags, then rules, then the default`() {
        val rules = settings.copy(rules = listOf(NotifyRule(tag = "work", style = NotifyStyle.PERSISTENT, leadMinutes = listOf(30)), NotifyRule(notebook = "home", style = NotifyStyle.SILENT)))
        fun ring(tags: String) = plan("* TODO A $tags\nDEADLINE: <2026-12-24 Thu>", rules).single()
        assertEquals(NotifyStyle.NAG, ring(":work:nag:").style)
        assertEquals(NotifyStyle.PERSISTENT, ring(":work:").style)
        assertEquals(TODAY.plusDays(1).atTime(8, 30), ring(":work:").at)
        assertEquals(NotifyStyle.SILENT, ring("").style)
        assertEquals(NotifyStyle.STANDARD, ring(":notify:").style)
        assertTrue(plan("* A :alarm:\n** TODO B\nDEADLINE: <2026-12-24 Thu>").single().style == NotifyStyle.STANDARD)
    }

    @Test
    fun `stop methods read back as written and accept only their own proof`() {
        val all = listOf(StopMethod.Button, StopMethod.Code("Kitchen"), StopMethod.Thing("toothbrush"), StopMethod.Items(listOf("Pills", "Tea")), StopMethod.Slider, StopMethod.Numbers, StopMethod.WrittenReason)
        all.forEach { assertEquals(it, StopMethod.parse(it.text)) }
        listOf("code:", "object:spaceship", "item: ,", "magic").forEach { assertNull(StopMethod.parse(it)) }
        val proofs = listOf(Proof.Pressed, Proof.Scanned("kitchen"), Proof.Seen("toothbrush"), Proof.SeenItems(setOf("pills", "TEA", "x")), Proof.SliderMatched, Proof.NumbersTapped, Proof.ReasonWritten)
        all.forEachIndexed { i, method ->
            // Only an alarm that needs the camera has another way out, and only one that the user allows.
            assertEquals(List(7) { it == i || method.usesCamera && it == 5 }, proofs.map { method.accepts(it, WaysOut(slider = false, reason = false)) })
            assertEquals(List(7) { it == i || method.usesCamera && it >= 4 }, proofs.map { method.accepts(it, WaysOut(slider = false, numbers = false, reason = false)) })
        }
        assertEquals(false, all[3].accepts(Proof.SeenItems(setOf("Pills"))))
        assertEquals(listOf(false, true, false), listOf(all[1].isOnPhone(emptyList(), emptyList()), all[1].isOnPhone(listOf("kitchen"), emptyList()), all[3].isOnPhone(emptyList(), listOf("tea"))))
    }

    @Test
    fun `the slider and numbers end only after every correct step`() = forAll(make = { Random(nextInt()) }) { random ->
        var slider = SliderTask(random.nextInt(1, 101), random.nextInt(1, 12))
        var numbers = NumbersTask(NumbersTask.NUMBERS.shuffled(random))
        val matches = slider.left
        var good = 0
        var right = 0
        repeat(120) {
            val value = if (random.chance(50)) slider.target else random.nextInt(1, 101)
            if (value == slider.target && !slider.isDone) good++
            slider = slider.release(value, random.nextInt(1, 101))
            assertEquals(good >= matches, slider.isDone)
            val number = if (random.chance(50)) numbers.next else random.nextInt(1, 26)
            if (number == right + 1 && right < 25) right++
            numbers = numbers.tap(number)
            assertEquals(right == 25, numbers.isDone)
        }
    }

    @Test
    fun `early warnings and weekdays read back as written`() {
        listOf(listOf(0), listOf(10, 60), listOf(1440, 90)).forEach { assertEquals(it, AlarmPlan.parseLead(AlarmPlan.formatLead(it))) }
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)
        assertEquals(days, AlarmPlan.parseDays(AlarmPlan.formatDays(days)))
        assertNull(AlarmPlan.formatDays(DayOfWeek.entries.toSet()))
    }

    /** Lives through many days with random events and checks that no alarm is lost. */
    @Test
    fun `every alarm rings once or shows as missed`() = forAll(200, { Random(nextInt()) }) { random ->
        val n = random.notebook()
        fun rebuild(after: LocalDateTime) = AlarmPlan.build(listOf(n), after, settings)
        val expected = AlarmPlan.build(listOf(n), NOW, settings, ahead = 500).filter { it.style == NotifyStyle.ALARM && it.at <= NOW.plusDays(20) }
        var now = NOW
        var state = AlarmState(NOW, rebuild(NOW))
        val rang = mutableListOf<Ring>()
        val missed = mutableListOf<Ring>()
        while (now < NOW.plusDays(20)) {
            val (alarmAt, noteAt) = Alarms.nextWake(state)
            now = minOf(listOfNotNull(alarmAt, noteAt).minOrNull() ?: NOW.plusDays(20), NOW.plusDays(20))
            if (random.chance(10)) now = now.plusMinutes(random.nextLong(200))
            val event = if (random.chance(60)) AlarmEvent.Changed(::rebuild) else AlarmEvent.Tick
            for (e in listOf(event, AlarmEvent.Changed(::rebuild)) + List(8) { listOf(AlarmEvent.Stop(Proof.ReasonWritten), AlarmEvent.Stop(Proof.Pressed)) }.flatten()) {
                val (next, effects) = Alarms.step(state, e, now)
                state = Json.decodeFromString(Json.encodeToString(AlarmState.serializer(), next))
                rang += effects.filterIsInstance<AlarmEffect.StartRinging>().map { it.ring }
                missed += effects.filterIsInstance<AlarmEffect.ShowMissed>().map { it.ring }
            }
            assertNull(state.ringing)
        }
        val seen = (rang + missed).filter { it.at <= NOW.plusDays(20) }
        assertEquals(expected.sortedBy { it.toString() }, seen.sortedBy { it.toString() })
    }

    private val pills = "* TODO Pills :alarm:\nDEADLINE: <2026-12-23 Wed 11:00>\n:PROPERTIES:\n:ALARM_DISMISS: code:Kitchen\n:END:"
    private fun ringing(): AlarmState = Alarms.step(AlarmState(NOW, plan(pills)), AlarmEvent.Tick, NOW.plusHours(1)).first

    @Test
    fun `an alarm stops only with the right proof`() {
        val state = ringing()
        assertEquals(state to emptyList(), Alarms.step(state, AlarmEvent.Stop(Proof.Pressed), NOW))
        val (after, effects) = Alarms.step(state, AlarmEvent.Stop(Proof.Scanned("Kitchen")), NOW)
        assertNull(after.ringing)
        assertEquals(listOf<AlarmEffect>(AlarmEffect.StopRinging), effects)
    }

    @Test
    fun `snooze rings again, and quiet works once for each ring`() {
        val at = NOW.plusHours(1)
        val (quiet, first) = Alarms.step(ringing(), AlarmEvent.AskQuiet, at)
        assertEquals(1, first.size)
        assertTrue(Alarms.step(quiet, AlarmEvent.AskQuiet, at).second.isEmpty())
        val (snoozed, _) = Alarms.step(quiet, AlarmEvent.Snooze, at)
        assertNull(snoozed.ringing)
        assertEquals(at.plusMinutes(10), Alarms.nextWake(snoozed).first)
        val (again, effects) = Alarms.step(snoozed, AlarmEvent.Tick, at.plusMinutes(10))
        assertTrue(effects.single() is AlarmEffect.StartRinging && !again.quietUsed)
    }

    @Test
    fun `a second alarm waits for the first`() {
        val two = plan(pills + "\n* TODO Tea :alarm:\nDEADLINE: <2026-12-23 Wed 11:00>")
        val (state, effects) = Alarms.step(AlarmState(NOW, two), AlarmEvent.Tick, NOW.plusHours(1))
        assertEquals(1, effects.size)
        assertEquals(1, state.waiting.size)
        val (next, more) = Alarms.step(state, AlarmEvent.Stop(if (state.ringing!!.stop == StopMethod.Button) Proof.Pressed else Proof.ReasonWritten), NOW.plusHours(1))
        assertEquals(state.waiting.first(), next.ringing)
        assertEquals(2, more.size)
    }

    @Test
    fun `a repeating notification comes back until you act or finish the task`() {
        val text = "* TODO Call :nag:\nDEADLINE: <2026-12-23 Wed 11:00>"
        var (state, _) = Alarms.step(AlarmState(NOW, plan(text)), AlarmEvent.Tick, NOW.plusHours(1))
        repeat(3) { i ->
            val (next, effects) = Alarms.step(state, AlarmEvent.Tick, NOW.plusHours(1).plusMinutes(10L * (i + 1)))
            assertTrue(effects.single() is AlarmEffect.Notify)
            state = next
        }
        val key = state.nagging.single().ring.key
        assertTrue(Alarms.step(state, AlarmEvent.Seen(key), NOW).first.nagging.isEmpty())
        val (snoozed, _) = Alarms.step(state, AlarmEvent.SnoozeNotification(key, 30), NOW.plusHours(2))
        assertEquals(NOW.plusHours(2).plusMinutes(30), Alarms.nextWake(snoozed).second)
        assertTrue(snoozed.nagging.isEmpty())
    }
}
