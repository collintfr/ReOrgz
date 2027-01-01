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
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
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

    /** Every kind of card, on a chat from a pretend server. */
    @Test fun `every card shows in light and dark mode`() = MockWebServer().use { server ->
        val rent = EntryRef("home.org", listOf("Bills", "Pay rent"), 0)
        val old = com.collintfr.orgzly.Document.parse(home).let { d -> (0 until d.size()).first { d.entry(it).title == "Pay rent" }.let { d.entry(it).raw } }
        fun note(kind: ChangeKind, after: String = "", target: EntryRef? = rent, before: String = old) = Change(kind, "home.org", target, EntryRef("home.org", listOf(if (kind == ChangeKind.MOVE) "Garden" else "Bills"), 0).takeIf { kind == ChangeKind.CREATE || kind == ChangeKind.MOVE }, before, after, false)
        val day = today.plusDays(5)
        val asks = listOf(
            "new" to Asks.Edit(note(ChangeKind.CREATE, "* TODO Compare the prices :work:alarm:\nDEADLINE: ${stamp(day, " 09:00 +1m")}\n:PROPERTIES:\n:ALARM_LEAD: 1h\n:END:\nAna sent two lists.\nThe second one has the discount.\n", null, "")),
            "change" to Asks.Edit(note(ChangeKind.UPDATE, old.replace("Pay rent :money:", "Pay the rent :bills:").replace("[#A] ", "").replace("new* account", "old* account"))),
            "move" to Asks.Edit(note(ChangeKind.MOVE)), "delete" to Asks.Edit(note(ChangeKind.DELETE)),
            "notebook" to Asks.Edit(Change(ChangeKind.CREATE_NOTEBOOK, "Trips/Lisbon.org", null, null, "", "#+TITLE: Lisbon\n\n* Plan\n** TODO Book the train\nDEADLINE: ${stamp(day)}\n* What to pack\n", false)),
            "draft" to Asks.Draft(Draft("School", "Ana Lopez <ana@example.com>", "Re: Prices for the spring order", "Hi Ana,\n\nthanks for the lists. I compare them this week and write to you on Friday.\n\nBest", null)),
            "mail" to Asks.Mail(MailChange("School", listOf(MailName("a", "Ana Lopez", "Prices for the spring order")), true, "Work/Suppliers")),
            "email" to Asks.Email(EmailPlan(
                "School", MailName("b", "Ana Lopez <ana@example.com>", "Prices for the spring order"), "ana@example.com", today.atTime(9, 12), "Hi,\n\nhere are both lists. Can you tell me by Friday which one you want?\n\nAna", true, "Work/Suppliers", true,
                Draft("School", "Ana Lopez <ana@example.com>", "Re: Prices for the spring order", "Hi Ana,\n\nthanks for the lists. I write to you on Friday.\n\nBest", "b"),
                note(ChangeKind.CREATE, "* TODO Compare the prices\nDEADLINE: ${stamp(day)}\n", null, ""), note(ChangeKind.CREATE, "* TODO Ask Ana about the order\nSCHEDULED: ${stamp(day.plusDays(7))}\n", null, ""), emptyList(),
            )),
            "trash" to Asks.Email(EmailPlan("School", MailName("c", "Garden shop <news@shop.example>", "Only today: all pots half price"), "news@shop.example", today.atTime(7, 0), "All pots, today only.", false, "Trash", true, null, null, null, emptyList())),
            "task" to Asks.Task(TaskChange(ScheduledTask("t", "Morning plan", "Look at my day and suggest an order.", "$day 07:00 ++1d", emptySet(), true, today.atStartOfDay(), null), false, false)),
            "question" to Asks.Question("Which trip do you mean?", listOf("Lisbon in May", "Oslo in June", "The long one, by train through France and Spain, if we find the time")),
            "open-question" to Asks.Question("What should I call the new list of prices from Ana, and do you want it next to the old one or in its place?", emptyList()),
        )
        val words = listOf(Message(Role.USER, "Get my week in order", emptyList(), null, false, "", true, listOf(About.Note(rent))), Message(Role.ASSISTANT, "Here is what I suggest. The rent comes first, because it is late.", emptyList(), null, false, "", false, emptyList()))
        var at = 1L
        fun state(first: Int): ServerState {
            val cards = (asks.drop(first) + asks.take(first)).mapIndexed { i, (_, a) -> Card(i + 1, "c", a, CardStatus.OPEN, "", today.atStartOfDay(), 1, "The bill came on Monday.") }
            return newServerState().copy(at = at++, chat = newChat().copy(id = "c$first", messages = words, cards = cards, nextId = 13))
        }
        var now = state(0)
        server.dispatcher = object : Dispatcher() {
            // The app asks again when the live connection ends, so it gets each new state.
            override fun dispatch(request: RecordedRequest) = if (request.url.encodedPath.endsWith("live")) MockResponse.Builder().setHeader("Content-Type", "text/event-stream").body("event: state\ndata: ${writeServerState(now)}\n\n" + ": \n".repeat(200)).throttleBody(writeServerState(now).length.toLong() + 40, 500, java.util.concurrent.TimeUnit.MILLISECONDS).build()
            else MockResponse.Builder().body(writeServerState(now)).build()
        }
        server.start()
        graph.settings.update { it.copy(server = server.url("/").toString()) }
        open("home.org" to home, "work.org" to work)
        screen.runOnIdle { ui.root(Place.Thoughty) }
        for ((theme, name) in listOf(ThemeMode.DARK to "dark", ThemeMode.LIGHT to "light")) {
            graph.settings.update { it.copy(theme = theme) }
            asks.forEachIndexed { i, (kind, _) ->
                now = state(i)
                runBlocking { graph.thoughty.act(Act.Stop) }
                see("1 of 12")
                until("The $kind card isn't there") { graph.thoughty.state.chat.id == "c$i" }
                if (kind == "draft") { screen.onAllNodesWithText("Draft: Hi Ana,", substring = true).onFirst().performClick(); see("write to you on Friday") }
                picture("$name-card-$kind")
                if (kind == "email") { screen.onAllNodesWithText("Reply: Hi Ana,", substring = true).onFirst().performClick(); tap("Details"); picture("$name-card-email-open") }
                if (kind == "trash") { tapIcon("More actions"); tap("Approve all 10"); until("No warning about the trash") { screen.onAllNodesWithText("1 email goes to Trash.", substring = true).fetchSemanticsNodes().isNotEmpty() }; tap("Cancel") }
                if (kind == "move") { tapIcon("More actions"); tap("Reject and say why"); type("Why? (optional)", "It belongs in Bills"); picture("$name-card-reject") }
            }
            tapIcon("Fold the cards away")
            see("12 suggestions wait for you")
            picture("$name-card-folded")
            tapIcon("Show the cards")
        }
    }
    @Test fun `every screen opens in dark mode`() = tour(ThemeMode.DARK, "dark")
    @Test fun `every screen opens in light mode`() = tour(ThemeMode.LIGHT, "light")
}
