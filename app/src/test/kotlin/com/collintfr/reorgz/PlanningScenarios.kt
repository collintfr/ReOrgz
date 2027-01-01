package com.collintfr.reorgz

import androidx.compose.ui.test.longClick
import android.app.AlarmManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.alarm.RingScreen
import com.collintfr.reorgz.alarm.SavedCode
import com.collintfr.reorgz.ui.Place
import com.collintfr.reorgz.ui.ReOrgzTheme
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import com.collintfr.reorgz.data.AppSettings
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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
        until("The next date isn't in the file") { Document.parse(file()).entries()[0].deadline!!.date > today }
        see("Done. The next one is")
        assertTrue(Document.parse(file()).entries()[0].isOpen)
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
        screen.onAllNodesWithText("Count from the day you finish").onFirst().performScrollTo()
        picture("sheet-repeat", sheet = true)
        tap("Save dates")
        until("The date isn't in the file") { "SCHEDULED: ${stamp(today.plusDays(1), " ++1w")}" in file() }
        assertTrue(file().endsWith("Keep me\n"))
    }

    @Test
    fun `you hide and show done tasks, and drag a task to another day`() {
        open("home.org" to "* TODO Paint the fence\nSCHEDULED: ${stamp(today, " 10:00 +1y")}\n* DONE Buy a brush\nSCHEDULED: ${stamp(today)}\n")
        for (place in listOf(Place.Agenda, Place.Calendar())) {
            screen.runOnIdle { ui.root(place) }
            see("Paint the fence")
            assertTrue(!sees("Buy a brush"), "$place")
            if (place == Place.Agenda) tapIcon("Choose what to show")
            tap("Show done")
            see("Buy a brush")
            tap("Show done")
            until("The done task still shows") { !sees("Buy a brush") }
        }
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

        // The next month slides in beside this one and follows the finger.
        fun month(n: Long) = java.time.YearMonth.from(today).plusMonths(n).format(java.time.format.DateTimeFormatter.ofPattern("MMMM yyyy"))
        val grid = screen.onAllNodesWithText("15", useUnmergedTree = true).onFirst()
        grid.performTouchInput { down(center); repeat(8) { moveBy(Offset(-40f, 0f)) } }
        see(month(0))
        picture("calendar-slide")
        val places = screen.onAllNodesWithText("15", useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot.left }
        assertTrue(places.size >= 2, "Only one month shows during the swipe: $places")
        grid.performTouchInput { repeat(8) { moveBy(Offset(-40f, 0f)) }; up() }
        see(month(1))
        tapIcon("Earlier")
        see(month(0))
        tapIcon("Earlier")
        see(month(-1))
        tap("Today")
        see(month(0))
    }

    @Test
    fun `you select notes and move them together with the arrows`() {
        open("home.org" to "* Bills\n** TODO Rent\n** TODO Water\n* Garden\n** Dig\n* TODO Call Ana\n* TODO Buy paint\n")
        screen.runOnIdle { ui.go(Place.Outline("home.org")) }
        see("Call Ana")
        picture("outline-dense")
        screen.onAllNodesWithText("Call Ana").onFirst().performTouchInput { longClick() }
        see("1 selected")
        tap("Buy paint")
        see("2 selected")
        picture("select")
        tapIcon("Move notes up or down")
        tapIcon("Move up")
        until("The notes didn't move up") { file() == "* Bills\n** TODO Rent\n** TODO Water\n* TODO Call Ana\n* TODO Buy paint\n* Garden\n** Dig\n" }
        // Two quick taps count as two moves, and the notes stay selected with their new place.
        tapIcon("Move in")
        until("The notes didn't move in") { "** TODO Water\n** TODO Call Ana\n** TODO Buy paint\n" in file() }
        tapIcon("Move up")
        tapIcon("Move up")
        until("The notes didn't move up") { file().startsWith("* Bills\n** TODO Call Ana\n** TODO Buy paint\n** TODO Rent\n") }
        see("2 selected")
        picture("select-move")
        tapIcon("Finish moving")
        tapIcon("Archive")
        until("The notes aren't in the archive") { "Call Ana" !in file() && "Buy paint" !in file() && "Call Ana" in file("home.org_archive") }
        see("Archived 2 notes")
        tap("Undo")
        until("Undo didn't bring them back") { "Buy paint" in file() }
        // The file changes just before the list on the screen does.
        see("Buy paint")
        screen.onAllNodesWithText("Garden").onFirst().performTouchInput { longClick() }
        picture("select-inside")
        tapIcon("Delete")
        see("Delete 1 note?")
        tap("Delete")
        until("The note is still there") { "Garden" !in file() && "Dig" !in file() }
        // The message goes away by itself after three seconds.
        see("Undo")
        screen.mainClock.advanceTimeBy(3_500)
        screen.waitForIdle()
        assertFalse(sees("Undo"))
    }

    @Test
    fun `you see every alarm in one place, and turn one off and on`() {
        val soon = LocalDateTime.now().plusHours(30)
        val at = " %02d:%02d".format(soon.hour, soon.minute)
        open(
            "home.org" to "* TODO Wake up :alarm:\nSCHEDULED: ${stamp(soon.toLocalDate(), "$at ++1d")}\n:PROPERTIES:\n:ALARM_DISMISS: object:toothbrush\n:END:\n* TODO No alarm\nSCHEDULED: ${stamp(today)}\n",
            "work.org" to "* TODO Old meeting :alarm:\nDEADLINE: ${stamp(today.minusDays(3), " 09:00")}\n* TODO Leave for the train :alarm:\nDEADLINE: ${stamp(soon.toLocalDate().plusDays(3), " 06:15")}\n",
        )
        tap("Alarms")
        listOf("Wake up", "Show: Toothbrush", "Leave for the train", "These won't ring", "Its time has passed").forEach { see(it) }
        assertFalse(sees("No alarm"))
        val manager = context.getSystemService(AlarmManager::class.java)
        until("Android has no alarm") { manager.nextAlarmClock != null }
        val first = manager.nextAlarmClock.triggerTime
        picture("alarms")
        tapIcon("Alarm for Wake up")
        until("The file doesn't say that it's off") { ":ALARM_OFF: t" in file() && "object:toothbrush" in file() }
        until("The alarm still rings") { manager.nextAlarmClock.triggerTime > first }
        tapIcon("Alarm for Wake up")
        until("The alarm is still off") { "ALARM_OFF" !in file() && manager.nextAlarmClock.triggerTime == first }
        // You finished early, so skip only the next ring.
        tap("Leave for the train")
        tap("Skip next ring")
        until("The file doesn't name the skipped ring") { ":ALARM_SKIP: ${soon.toLocalDate().plusDays(3)}T06:15" in file("work.org") }
        see("Skips")
        picture("alarm-skipped")
        tap("Ring again")
        until("The alarm is still skipped") { "ALARM_SKIP" !in file("work.org") }
        tap("Wake up")
        see("Open note")
        picture("alarm-menu", sheet = true)
        tap("Set alarm")
        see("Show a common object")
        picture("alarm-objects", sheet = true)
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
    fun `you clear out a notebook with swipes and one sweep, and undo each step`() {
        val start = "* TODO Garden\n** DONE Rake\n** TODO Dig\n* DONE Trip\n** TODO Pack\n* DONE Paint\n** Notes\n* Junk\n"
        open("home.org" to start)
        screen.runOnIdle { ui.go(Place.Outline("home.org")) }
        fun swipe(text: String, way: TouchInjectionScope.() -> Unit) { see(text); screen.onAllNodesWithText(text).onFirst().performTouchInput(way); screen.waitForIdle() }
        swipe("Junk") { swipeRight(startX = left, endX = left + 700f) }
        until("The note is still there") { "Junk" !in file() }
        tap("Undo")
        until("Undo didn't work") { file() == start }
        see("Junk")
        swipe("Paint") { swipeLeft(startX = left + 700f, endX = left) }
        until("The note isn't in the archive") { "Paint" in file("home.org_archive") && "Paint" !in file() }
        see("Archived, with 1 note inside")
        tap("Undo")
        until("Undo didn't work") { file() == start }
        // The file comes back before the row does.
        see("Paint")
        screen.waitForIdle()
        // The color shows what happens if the finger lets go now. Going back cancels it.
        val row = screen.onAllNodesWithText("Paint").onFirst()
        for ((name, x) in listOf("swipe-delete" to 380f, "swipe-archive" to -380f)) {
            row.performTouchInput { down(center); moveBy(Offset(x / 2, 0f)); moveBy(Offset(x / 2, 0f)) }
            picture(name)
            row.performTouchInput { moveBy(Offset(-x, 0f)); up() }
            screen.waitForIdle()
        }
        // A small move is not a swipe.
        swipe("Junk") { swipeRight(startX = left, endX = left + 60f) }
        assertEquals(start, file())
        tapIcon("Archive all done tasks")
        see("Archived 2 done tasks. 1 stays because it holds open tasks.")
        assertEquals("* TODO Garden\n** TODO Dig\n* DONE Trip\n** TODO Pack\n* Junk\n", file())
        assertTrue(listOf("Rake", "Paint", "Notes").all { it in file("home.org_archive") })
        picture("sweep")
        tap("Undo")
        until("Undo didn't work") { file() == start && file("home.org_archive").isEmpty() }

        // The notebook also gets a new icon, found by name.
        screen.runOnIdle { ui.root(Place.Notebooks) }
        tapIcon("More actions")
        tap("Color and icon")
        see("Find an icon")
        picture("sheet-icons", sheet = true)
        type("Find an icon", "piz")
        tapIcon("Pizza")
        tap("Save color and icon")
        until("The icon isn't in the file") { file().startsWith("#+REORGZ_ICON: pizza\n") }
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
        until("The tag isn't in the recent ones") { graph.settings.value.recentTags.firstOrNull() == "shop" }
    }

    @Test
    fun `an alarm that needs a code doesn't offer a stop button`() {
        val at = LocalDateTime.now().minusMinutes(1)
        graph.alarms.saveCode(SavedCode("Kitchen", "123"))
        File(temp.root, "home.org").writeText("* TODO Wake up :alarm:\nDEADLINE: ${stamp(at.toLocalDate(), " %02d:%02d".format(at.hour, at.minute))}\n:PROPERTIES:\n:ALARM_DISMISS: code:Kitchen\n:END:\n")
        val book = Notebook("home.org", Document.parse(file()))
        val ring = assertNotNull(alarmPlan(listOf(book), at.minusMinutes(5), graph.settings.value.reminders).firstOrNull())
        assertEquals(StopMethod.Code("Kitchen"), ring.stop)
        var stopped: Proof? = null
        var snoozed = false
        screen.setContent { ReOrgzTheme(graph.device, graph.settings.value) { RingScreen(ring, graph.alarms.data, { p, _ -> stopped = p }) { snoozed = true } } }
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
        // The app also plans by itself. It must not do so between the two halves of this.
        synchronized(graph.alarms) {
            graph.alarms.send(AlarmEvent.Changed(alarmPlan(book, at.minusMinutes(1), graph.settings.value.reminders).map { it.copy(at = graph.alarms.data.state.handled.plusNanos(1)) }, emptyList()))
        }
        val ring = assertNotNull(graph.alarms.data.state.ringing)
        assertEquals("Wake up", ring.ref.title)
        assertTrue(ring.hasTask)
        graph.alarms.send(AlarmEvent.Stop(Proof.Pressed))
        assertEquals(null, graph.alarms.data.state.ringing)
        graph.alarms.finishLater(ring.ref)
        kotlinx.coroutines.runBlocking { graph.applyFinished() }
        until("The task isn't done") { "* DONE Wake up" in file() }
    }

    @Test
    fun `you can stop a camera alarm by tapping numbers, but only one that this phone allows`() {
        val at = LocalDateTime.now().minusMinutes(1)
        val book = Notebook("home.org", Document.parse("* TODO Wake up :alarm:\nDEADLINE: ${stamp(at.toLocalDate(), " %02d:%02d".format(at.hour, at.minute))}\n:PROPERTIES:\n:ALARM_DISMISS: code:Kitchen\n:END:\n"))
        val ring = alarmPlan(listOf(book), at.minusMinutes(5), graph.settings.value.reminders).first()
        var proof: Proof? = null
        val data = graph.alarms.data.copy(codes = emptyList(), waysOut = defaultWaysOut().copy(reason = false))
        screen.setContent { ReOrgzTheme(graph.device, graph.settings.value) { RingScreen(ring, data, { p, _ -> proof = p }) { } } }
        see("Choose another way to stop it")
        assertFalse(sees("Write a reason"))
        tap("Match a slider")
        see("10 more matches")
        picture("alarm-slider")
        tap("Back")
        tap("Tap numbers in order")
        tap("5")
        see("Next: 1")
        (1..12).forEach { tap("$it") }
        picture("alarm-numbers")
        (13..25).forEach { assertFalse(sees("Stop and mark done")); tap("$it") }
        tap("Stop and mark done")
        assertEquals(Proof.NumbersTapped, proof)
    }

    @Test
    fun `you set up ReOrgz for the first time`() {
        graph.settings.update { AppSettings(phoneColors = false) }
        File(temp.root, "home.org").writeText("* TODO Buy milk\nSCHEDULED: ${stamp(today)}\n")
        val picker = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                    if (contract is ActivityResultContracts.OpenDocumentTree) dispatchResult(requestCode, "content://test${temp.root.path}".toUri())
                }
            }
        }
        open { content -> CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker, content = content) }
        see("Step 1 of 4")
        tap("Next")
        see("Step 1 of 4")
        tap("Choose a folder")
        see("This folder has 1 org file.")
        picture("setup-1")
        (2..4).forEach { tap("Next"); see("Step $it of 4"); picture("setup-$it") }
        tap("Start using ReOrgz")
        see("Buy milk")
        assertTrue(graph.settings.value.ready)
    }

    @Test
    fun `a link opens the note it names`() {
        open("home.org" to "* Plan\n[[*Pay rent][the bill]]\n* Pay rent\nAsk about the *deposit*.\n")
        screen.runOnIdle { ui.go(Place.Note(EntryRef("home.org", listOf("Plan"), 0))) }
        see("the bill")
        screen.onNode(hasText("the bill", substring = true)).performFirstLinkClick()
        see("Ask about the")
    }

    @Test
    fun `you press a calendar link in a note, and its events show up and stay as they are`() {
        MockWebServer().use { server ->
            server.start()
            // The simulated phone starts without the internet.
            val network = org.robolectric.RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java)
            val internet = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
            shadowOf(network).setNetworkCapabilities(network.activeNetwork, internet)
            fun event(title: String) = MockResponse.Builder().body("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:a\r\nSUMMARY:$title\r\nDTSTART;VALUE=DATE:${today.toString().replace("-", "")}\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n").build()
            val link = server.url("/school.ics").toString()
            open("home.org" to "* School\nSee [[$link][the calendar]].\n")
            screen.runOnIdle { ui.open(link, "home.org") }
            type("Name", "School")
            server.enqueue(MockResponse.Builder().code(404).build())
            tap("Add calendar", last = true)
            see("ReOrgz couldn't get this calendar")
            server.enqueue(event("Algebra"))
            tap("Add calendar", last = true)
            until("The calendar isn't there") { "* Algebra" in file("School.org") }
            see("Refresh calendars")
            picture("calendars")
            screen.runOnIdle { ui.root(Place.Agenda) }
            see("Algebra")
            picture("calendar-agenda")

            // Your own look stays when the events change, and an edit to an event changes nothing.
            runBlocking { graph.actions.setLook("School.org", "blue", "calendar") }
            val ref = graph.notes.notebooks.value.single { it.name == "School.org" }.entryRef(0)
            screen.runOnIdle { ui.run { graph.actions.setState(ref, "DONE") } }
            see("This note comes from a calendar")
            server.enqueue(event("Geometry"))
            runBlocking { graph.syncer.run(Trigger.YOU); graph.syncer.run(Trigger.TIMER) }
            assertTrue(file("School.org").let { "* Geometry" in it && "Algebra" !in it && "REORGZ_COLOR: blue" in it }, file("School.org"))
            assertEquals(3, server.requestCount, "A regular sync asks too often")
        }
    }
}
