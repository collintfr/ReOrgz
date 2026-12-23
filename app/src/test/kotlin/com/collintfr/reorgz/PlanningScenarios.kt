package com.collintfr.reorgz

import android.app.AlarmManager
import com.collintfr.orgzly.Document
import com.collintfr.reorgz.core.AlarmEvent
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.Proof
import com.collintfr.reorgz.alarm.RingScreen
import com.collintfr.reorgz.alarm.SavedCode
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.ui.Place
import com.collintfr.reorgz.ui.ReOrgzTheme
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PlanningScenarios : Scenario() {
    @Test
    fun `you finish a repeating bill late, then change your mind`() {
        val start = "* TODO Pay rent\nDEADLINE: ${stamp(today.minusDays(3), " ++1m")}\n"
        open("home.org" to start)
        see("3 days late")
        tapIcon("Mark done")
        until("The next date isn't in the file") { Document.parse(file()).entries[0].deadline!!.date > today }
        see("Done. The next one is")
        assertTrue(Document.parse(file()).entries[0].isOpen)
        tap("Undo")
        until("Undo didn't bring back the old text") { file() == start }
    }

    @Test
    fun `you plan a weekly task that ends`() {
        open("home.org" to "* TODO Water plants\nKeep me\n")
        screen.runOnIdle { ui.go(Place.Outline("home.org")) }
        tap("Water plants")
        tap("Set dates")
        tap("Tomorrow")
        tap("Every week")
        see("If you finish late, when is the next one?")
        see("Next dates")
        picture("sheet-when", sheet = true)
        tap("Save dates")
        until("The date isn't in the file") { "SCHEDULED: ${stamp(today.plusDays(1), " ++1w")}" in file() }
        assertTrue(file().endsWith("Keep me\n"))
    }

    @Test
    fun `you drag a task to another day`() {
        open("home.org" to "* TODO Paint the fence\nSCHEDULED: ${stamp(today, " 10:00 +1y")}\n")
        val to = today.withDayOfMonth(if (today.dayOfMonth == 15) 16 else 15)
        screen.runOnIdle { ui.root(Place.Calendar()) }
        val task = screen.onAllNodesWithText("Paint the fence", useUnmergedTree = true).onLast()
        val from = task.fetchSemanticsNode().boundsInRoot.center
        val target = screen.onAllNodesWithText(to.dayOfMonth.toString(), useUnmergedTree = true).onFirst().fetchSemanticsNode().boundsInRoot.center
        task.performTouchInput {
            down(center)
            advanceEventTime(1000)
            repeat(10) { moveBy((target - from) / 10f) }
            up()
        }
        until("The date didn't change") { "SCHEDULED: ${stamp(to, " 10:00 +1y")}" in file() }
    }

    @Test
    fun `adding the alarm tag asks how the alarm should ring`() {
        open("home.org" to "* TODO Fly to Rome\nDEADLINE: ${stamp(today.plusDays(2), " 06:30")}\n")
        screen.runOnIdle { ui.go(Place.Outline("home.org")) }
        tap("Fly to Rome")
        tap("Set tags")
        picture("sheet-tags", sheet = true)
        tap("alarm")
        tap("Save tags")
        see("How to stop the alarm")
        picture("sheet-alarm", sheet = true)
        tap("Save alarm")
        until("The tag isn't in the file") { ":alarm:" in file() }
        val manager = context.getSystemService(AlarmManager::class.java)
        until("Android has no alarm") { manager.nextAlarmClock != null }
        val rings = java.time.Instant.ofEpochMilli(manager.nextAlarmClock.triggerTime).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        assertEquals(today.plusDays(2).atTime(6, 30), rings)
    }

    @Test
    fun `you can archive a task and bring it back`() {
        val start = "* Work\n** TODO Old idea\ntext\n** Next idea\n"
        open("home.org" to start)
        screen.runOnIdle { ui.go(Place.Outline("home.org")) }
        tap("Old idea")
        tapIcon("More actions")
        tap("Archive")
        until("The archive file is missing") { "Old idea" in file("home.org_archive") }
        assertEquals("* Work\n** Next idea\n", file())
        tapIcon("Open archive")
        tap("Old idea")
        tapIcon("More actions")
        tap("Restore")
        until("The task isn't back") { "Old idea" in file() }
        assertTrue("** TODO Old idea\ntext\n" in file())
    }

    @Test
    fun `the editor warns you about a bad date and saves your text`() {
        open("home.org" to "* One\n")
        screen.runOnIdle { ui.go(Place.Editor("home.org")) }
        retype("* One", "* One\nDEADLINE: <2026-13-45>\n")
        see("Line 2: This date isn't valid.")
        retype("* One", "* One\nDEADLINE: ${stamp(today)}")
        tapIcon("Save note")
        until("The file didn't change") { file() == "* One\nDEADLINE: ${stamp(today)}\n" }
    }

    @Test
    fun `quick notes go to the inbox with the tag you add`() {
        open("home.org" to "* One\n")
        tapIcon("New note")
        type("Title", "Buy milk")
        tap("Set tags")
        type("Find or add a tag", "shop")
        tap("Add tag \"shop\"")
        tap("Save tags")
        tap("Save note")
        until("The note isn't in the inbox") { "* TODO Buy milk :shop:\n" in file(graph.settings.value.inbox).replace(Regex(" +:"), " :") }
        assertEquals("shop", graph.settings.value.recentTags.first())
    }

    @Test
    fun `an alarm that needs a code doesn't offer a stop button`() {
        val at = LocalDateTime.now().minusMinutes(1)
        graph.alarms.saveCode(SavedCode("Kitchen", "123"))
        File(temp.root, "home.org").writeText("* TODO Wake up :alarm:\nDEADLINE: ${stamp(at.toLocalDate(), " %02d:%02d".format(at.hour, at.minute))}\n:PROPERTIES:\n:ALARM_DISMISS: code:Kitchen\n:END:\n")
        val book = Notebook("home.org", Document.parse(file()))
        val ring = assertNotNull(AlarmPlan.build(listOf(book), at.minusMinutes(5), graph.settings.value.reminders).firstOrNull())
        assertEquals(StopMethod.Code("Kitchen"), ring.stop)
        var stopped: Proof? = null
        var snoozed = false
        screen.setContent { ReOrgzTheme(graph.settings.value) { RingScreen(ring, graph.alarms.data, { p, _ -> stopped = p }) { snoozed = true } } }
        see("To stop the alarm, show this to the camera: Kitchen")
        assertFalse(sees("Stop alarm"))
        picture("alarm")
        tap("Snooze 10 min")
        assertTrue(snoozed)
        assertEquals(null, stopped)
    }

    @Test
    fun `an alarm rings, you stop it, and the task is done`() {
        val at = LocalDateTime.now().minusMinutes(1).withSecond(0).withNano(0)
        open("home.org" to "* TODO Wake up :alarm:\nDEADLINE: ${stamp(at.toLocalDate(), " %02d:%02d".format(at.hour, at.minute))}\n")
        val book = graph.notes.notebooks.value
        graph.alarms.send(AlarmEvent.Changed { handled -> AlarmPlan.build(book, at.minusMinutes(1), graph.settings.value.reminders).map { it.copy(at = handled.plusNanos(1)) } })
        val ring = assertNotNull(graph.alarms.data.state.ringing)
        assertEquals("Wake up", ring.ref.title)
        assertTrue(ring.hasTask)
        graph.alarms.send(AlarmEvent.Stop(Proof.Pressed))
        assertEquals(null, graph.alarms.data.state.ringing)
        graph.alarms.finishLater(ring.ref)
        kotlinx.coroutines.runBlocking { graph.applyFinished() }
        until("The task isn't done") { "* DONE Wake up" in file() }
    }
}
