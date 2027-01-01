package com.collintfr.reorgz

import com.collintfr.orgzly.*
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import kotlin.test.assertFalse
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.data.SavedSearch
import com.collintfr.reorgz.data.ThemeMode
import com.collintfr.reorgz.ui.Place
import org.junit.Test

/** Opens every screen, so a screen that crashes can't ship. Also takes pictures for review. */
class ScreensTest : Scenario() {
    private val home get() = """
        |#+TITLE: Home
        |#+REORGZ_COLOR: blue
        |#+REORGZ_ICON: home
        |* Bills
        |** TODO [#A] Pay rent :money:alarm:
        |DEADLINE: ${stamp(today.minusDays(2), " 09:00 ++1m")}
        |:PROPERTIES:
        |:REPEAT_UNTIL: ${today.plusYears(1)}
        |:END:
        |Send it to the *new* account. See [[https://example.com][the lease]].
        |- [X] Check the amount
        |- [ ] Save the receipt
        |** TODO Renew passport :errand:
        |DEADLINE: ${stamp(today.plusDays(9))}
        |* Garden
        |** TODO Water the plants :outside:
        |SCHEDULED: ${stamp(today, " ++3d")}
        |** TODO Pay the water bill
        |DEADLINE: ${stamp(today.minusDays(2))}
        |The number is on the last letter.
        |** TODO Prune the roses
        |SCHEDULED: ${stamp(today)}
        |Cut above a bud. Take off anything dead first, then shape the plant.
        |** DONE Order seeds
        |CLOSED: [${today.minusDays(1)} Tue 10:00]
        |** Ideas for spring
        |""".trimMargin()
    private val work get() = "#+REORGZ_COLOR: orange\n#+REORGZ_ICON: work\n#+TODO: TODO WAITING | DONE\n* WAITING Ask for the new badge\nSCHEDULED: ${stamp(today)}\n* TODO Call Sam about the plan :call:\nSCHEDULED: ${stamp(today, " 14:00-14:30")}\n* TODO Send the report\nDEADLINE: ${stamp(today.plusDays(1), " 17:00")}\n* Team lunch\n${stamp(today.plusDays(2), " 12:30")}\n"

    private fun tour(theme: ThemeMode, name: String) {
        graph.settings.update { it.copy(theme = theme, searches = listOf(SavedSearch("Errands", "t.errand"))) }
        open("home.org" to home, "work.org" to work)
        val rent = EntryRef("home.org", listOf("Bills", "Pay rent"), 0)
        listOf(
            "agenda" to Place.Agenda, "calendar" to Place.Calendar(), "notebooks" to Place.Notebooks, "outline" to Place.Outline("home.org"), "note" to Place.Note(rent),
            "editor" to Place.Editor("home.org"), "search" to Place.Search("it.todo"), "thoughty" to Place.Thoughty, "sync" to Place.Sync, "webdav" to Place.WebDavSetup,
            "git" to Place.GitSetup, "syncthing" to Place.SyncthingSetup, "settings" to Place.Settings, "reminders" to Place.ReminderSetup, "thoughty-settings" to Place.ThoughtySetup,
            "stop-ways" to Place.StopWays, "folder" to Place.PickFolder, "setup" to Place.Setup, "updates" to Place.Updates, "encoding" to Place.Encoding("home.org"), "history" to Place.History("home.org"), "conflict" to Place.Conflict("gone"), "learn" to Place.Learn(true), "alarms" to Place.Alarms, "tasks" to Place.Tasks,
        ).forEach { (id, place) ->
            screen.runOnIdle { ui.root(place) }
            screen.waitForIdle()
            picture("$name-$id")
            if (id == "agenda") {
                listOf("Late", "No time", "With a time").forEach { scrollTo(it); see(it) }
                assertFalse(sees("Renew passport"))
                // The switch on top and the group have the same name.
                screen.onAllNodesWithText("Repeating").onFirst().performClick()
                see("Water the plants")
                assertFalse(sees("Call Sam about the plan"))
                picture("$name-agenda-repeating")
                tap("Upcoming")
                see("Renew passport")
                assertFalse(sees("Water the plants"))
                picture("$name-agenda-upcoming")
                tapIcon("Hide this group")
                until("The group didn't close") { !sees("Renew passport") }
                tapIcon("Show this group")
                see("Renew passport")
            }
        }
    }

    @Test fun `every screen opens in dark mode`() = tour(ThemeMode.DARK, "dark")
    @Test fun `every screen opens in light mode`() = tour(ThemeMode.LIGHT, "light")
}
