package com.collintfr.reorgz.core

import com.collintfr.reorgz.core.recognition.ObjectCategories
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Side
import com.collintfr.orgzly.Way
import com.collintfr.reorgz.core.thoughty.CardStatus
import com.collintfr.reorgz.core.thoughty.Change
import com.collintfr.reorgz.core.thoughty.ChangeKind
import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.core.thoughty.ChatEffect
import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Effect
import com.collintfr.reorgz.core.thoughty.Guide
import com.collintfr.reorgz.core.thoughty.Look
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.Preview
import com.collintfr.reorgz.core.thoughty.Reply
import com.collintfr.reorgz.core.thoughty.Role
import com.collintfr.reorgz.core.thoughty.ScheduledTask
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.with
import com.collintfr.reorgz.core.thoughty.Setup
import com.collintfr.reorgz.core.thoughty.Block
import com.collintfr.reorgz.core.thoughty.Prose
import com.collintfr.reorgz.core.thoughty.Step
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.core.thoughty.ToolCall
import com.collintfr.reorgz.core.thoughty.Tools
import com.collintfr.reorgz.core.thoughty.Turns
import com.collintfr.reorgz.core.thoughty.Wire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThoughtyTest {
    private val settings = ThoughtySettings(model = "test")

    /** Plays the part of the app: keeps the notebooks and carries out effects. */
    private inner class App(var books: List<Notebook>, val s: ThoughtySettings = settings, val setup: Setup = Setup(listOf("Kitchen"), listOf("Pills"))) {
        var chat = Chat()
        var now: LocalDateTime = NOW
        var tasks = emptyList<ScheduledTask>()
        val calls = mutableListOf<ChatEffect.CallModel>()
        val reminders = mutableListOf<SentReminder>()
        fun send(event: ChatEvent): List<ChatEffect> {
            val (next, effects) = Thoughty.step(chat, event, books, s, now, setup.copy(tasks = tasks))
            chat = Json.decodeFromString(Json.encodeToString(Chat.serializer(), next))
            effects.forEach { e ->
                when (e) {
                    is ChatEffect.CallModel -> calls += e
                    is ChatEffect.Remind -> reminders += e.reminder
                    is ChatEffect.Schedule -> tasks = tasks.with(e.change)
                    is ChatEffect.Write -> e.applied.documents.forEach { (name, doc) -> books = books.filter { it.name != name } + Notebook(name, doc) }
                }
            }
            return effects
        }
        fun say(text: String) = send(ChatEvent.Said(text))
        fun model(vararg calls: ToolCall, text: String = "") = send(ChatEvent.Replied(Reply(text, calls.toList())))
        fun toolAnswer() = chat.messages.last { it.role == Role.TOOL }.text
        fun id(title: String) = books.flatMap { n -> n.doc.entries.indices.map { n.ref(it) } }.first { it.title == title }.handle
        /** Another app changes the files. */
        fun outside(change: (Notebook) -> Document) { books = books.map { Notebook(it.name, change(it)) } }
        fun text(name: String = "home.org") = books.first { it.name == name }.doc.text
    }

    private var next = 0
    private fun call(name: String, vararg args: Pair<String, String>) =
        ToolCall("c${next++}", name, JsonObject(args.associate { it.first to JsonPrimitive(it.second) }).toString())

    private val home = "* TODO Pay rent\nDEADLINE: <2026-12-20 Sun +1m>\n* TODO Call Ann\n* Ideas\n** Garden"

    private fun Random.anyCall(app: App): ToolCall {
        val ids = app.books.flatMap { n -> n.doc.entries.indices.map { n.ref(it).handle } } + "nothere"
        return call(
            of(*Tools.all.map { it.name }.toTypedArray(), "no_such_tool"), "id" to of(*ids.toTypedArray()), "notebook" to of("home", "work.org", "none"),
            "parent_id" to of("", "", *ids.toTypedArray()), "title" to of("New", ""), "state" to of("TODO", "done", "HMM", ""),
            "deadline" to of("2026-12-30", "", "soon"), "body" to "text\n* line", "query" to of("it.todo", "Pay"), "text" to "Hello", "question" to "Why?",
            "name" to of("Plan", "Review"), "prompt" to "Plan", "at" to of("in 5 min", "2027-01-01 08:00 ++1d", "soon"),
        )
    }

    @Test
    fun `notes change only when you approve`() = forAll(400, { Random(nextInt()) }) { random ->
        val app = App(listOf(random.notebook(), random.notebook("work.org"), random.notebook("secret.org")), settings.copy(hiddenNotebooks = setOf("secret")))
        repeat(12) {
            val event = when (random.nextInt(9)) {
                0, 1 -> ChatEvent.Said("Hi")
                2, 3, 4 -> ChatEvent.Replied(Reply(random.of("", "ok"), List(random.nextInt(4)) { random.anyCall(app) }))
                5 -> random.of(ChatEvent.Approve(random.nextInt(1, 8)), ChatEvent.ApproveMany(List(3) { random.nextInt(1, 8) }.associateWith { null }, List(2) { random.nextInt(1, 8) }))
                6 -> ChatEvent.Reject(random.nextInt(1, 8), random.of("", "No"))
                7 -> random.of(ChatEvent.Stop, ChatEvent.Retry, ChatEvent.Failed("x"), ChatEvent.NoToolSupport, ChatEvent.Clear)
                else -> ChatEvent.Answer(random.nextInt(1, 8), "Because")
            }
            val before = app.chat
            val effects = app.send(event)
            effects.filterIsInstance<ChatEffect.Write>().forEach {
                val approved = when (event) { is ChatEvent.Approve -> setOf(event.card); is ChatEvent.ApproveMany -> event.approve.keys; else -> emptySet() }
                assertTrue(before.openCards.any { c -> c.id in approved && c.change != null })
                assertTrue(it.applied.documents.keys.none { name -> name.startsWith("secret") })
            }
            assertTrue(app.reminders.size <= settings.remindersPerDay)
            assertTrue(app.chat.steps < settings.maxSteps)
        }
        // The hidden notebook never reaches the model.
        assertTrue(app.calls.none { "secret" in it.system || it.messages.any { m -> "secret" in m.text } })
    }

    @Test
    fun `approving a batch does the same as approving each change alone`() = forAll(make = { Random(nextInt()) }) { random ->
        val app = App(listOf(random.notebook(), random.notebook("work.org")))
        app.say("Hi")
        app.model(*Array(5) { random.anyCall(app) })
        val start = app.chat to app.books
        val cards = app.chat.openCards.filter { it.question == null }.map { it.id }
        val (yes, no) = cards.shuffled(random).partition { random.chance(70) }
        val effects = app.send(ChatEvent.ApproveMany(yes.associateWith { null }, no))
        assertTrue(effects.count { it is ChatEffect.Write } <= 1)
        val together = app.books.associate { it.name to it.doc.text } to app.chat.cards
        app.chat = start.first; app.books = start.second
        yes.forEach { app.send(ChatEvent.Approve(it)) }
        no.forEach { app.send(ChatEvent.Reject(it)) }
        assertEquals(app.books.associate { it.name to it.doc.text } to app.chat.cards, together)
        // A card also closes if an approved one deleted its note.
        assertTrue(app.chat.cards.filter { it.id in no }.all { it.status == CardStatus.REJECTED || it.status == CardStatus.EXPIRED })
    }

    @Test
    fun `a preview shows every part of a change`() = forAll(make = { notebook().doc.entries[0] to notebook().doc.entries[0] }) { (a, b) ->
        val p = Preview.of(Change(ChangeKind.UPDATE, "home.org", before = a.raw, after = b.raw))!!
        assertTrue(Preview.of(a, a).isEmpty)
        assertEquals(listOf(a.title, a.state, a.scheduled, a.deadline), listOf(p.title.old, p.state.old, p.start.old, p.due.old))
        assertEquals(listOf(b.title, b.state, b.scheduled, b.deadline), listOf(p.title.new, p.state.new, p.start.new, p.due.new))
        assertEquals(a.tags to b.tags.toSet(), p.tags.filter { it.second != Side.ADDED }.map { it.first } to p.tags.filter { it.second != Side.REMOVED }.map { it.first }.toSet())
        assertEquals(b.text.trim(), p.text.filter { it.side != Side.REMOVED }.joinToString("\n") { it.text.trimEnd('\n') }.trim())
        for (x in listOf("ALARM_LEAD", "ALARM_DAYS")) assertEquals(a.property(x) != b.property(x), p.properties.any { it.first == x && it.second.changed })
    }

    @Test
    fun `three suggestions, one rejected with a reason`() {
        val app = App(listOf(book(home)))
        app.say("Move my tasks to Friday")
        app.model(
            call("update_entry", "id" to app.id("Pay rent"), "deadline" to "2026-12-25 +1m"),
            call("update_entry", "id" to app.id("Call Ann"), "scheduled" to "2026-12-25 10:00"),
            call("create_entry", "notebook" to "home", "parent_id" to app.id("Ideas"), "title" to "Trip", "state" to "TODO", "body" to "Ask Bo"),
        )
        assertEquals(home, app.text().trimEnd())
        app.model(text = "Here are three suggestions.")
        assertEquals(Phase.READY, app.chat.phase)
        app.send(ChatEvent.Approve(1))
        app.send(ChatEvent.Approve(3))
        val calls = app.calls.size
        app.send(ChatEvent.Reject(2, "Ann is away"))
        assertEquals(calls + 1, app.calls.size)
        assertTrue(app.calls.last().messages.last().text.contains("Ann is away"))
        assertEquals("* TODO Pay rent\nDEADLINE: <2026-12-25 Fri +1m>\n* TODO Call Ann\n* Ideas\n** Garden\n** TODO Trip\nAsk Bo\n", app.text())
    }

    @Test
    fun `a suggestion keeps your own change, and expires only if both changed the same part`() {
        val app = App(listOf(book(home)))
        app.say("Finish it")
        app.model(call("update_entry", "id" to app.id("Call Ann"), "state" to "DONE"))
        app.books = listOf(book(home.replace("** Garden", "** Garden\n** More")))
        assertTrue(app.chat.openCards.single().change!!.after.contains("CLOSED: [2026-12-23 Wed 10:00]"))
        app.books = listOf(book(home.replace("Call Ann", "Call Ann\nShe moved")))
        app.send(ChatEvent.Approve(1))
        assertTrue("* DONE Call Ann\nCLOSED: [2026-12-23 Wed 10:00]\nShe moved\n" in app.text(), app.text())

        app.model(call("update_entry", "id" to app.id("Pay rent"), "deadline" to "2026-12-30"), call("delete_entry", "id" to app.id("Ideas")))
        app.outside { Document.parse(it.doc.text.replace("12-20 Sun", "12-21 Mon").replace("Garden", "Garden\nNew plan")) }
        app.send(ChatEvent.ApproveMany(mapOf(2 to null, 3 to null)))
        assertEquals(listOf(CardStatus.EXPIRED, CardStatus.EXPIRED), app.chat.cards.takeLast(2).map { it.status })
        assertTrue("12-21 Mon" in app.text() && "New plan" in app.text())
    }

    @Test
    fun `you can edit a suggestion, but it must stay one entry`() {
        val app = App(listOf(book(home)))
        app.say("x")
        app.model(call("update_entry", "id" to app.id("Garden"), "title" to "Plants"))
        assertTrue(app.send(ChatEvent.Approve(1, "no heading")).isEmpty())
        app.send(ChatEvent.Approve(1, "** Roses\n"))
        assertTrue(app.text().endsWith("* Ideas\n** Roses\n"))
        assertTrue("after editing" in app.chat.messages.last().text)
    }

    @Test
    fun `move, archive and delete keep the rest of the file`() {
        val app = App(listOf(book(home), book("* Later", "work.org")))
        app.say("Tidy up")
        app.model(
            call("move_entry", "id" to app.id("Ideas"), "notebook" to "work", "parent_id" to app.id("Later")),
            // One call can name several entries, and each gets its own card.
            ToolCall("many", "archive_entry", """{"ids":["${app.id("Call Ann")}","zzz"]}"""), call("delete_entry", "id" to app.id("Pay rent")),
        )
        listOf(1, 2, 3).forEach { app.send(ChatEvent.Approve(it)) }
        assertEquals("* Later\n** Ideas\n*** Garden\n", app.text("work.org"))
        assertEquals("", app.text())
        assertTrue("* TODO Call Ann" in app.text("home.org_archive"))
        assertEquals(Phase.THINKING, app.chat.phase)
    }

    @Test
    fun `tools give the model useful answers and errors`() {
        val app = App(listOf(book(home)), settings.copy(hiddenNotebooks = setOf("secret")))
        fun answer(call: ToolCall): String { app.send(ChatEvent.Stop); app.say("x"); app.model(call); return app.toolAnswer() }
        assertTrue("Saved codes: Kitchen" in answer(call("app_help", "topic" to "Alarms")) && "the topics are" in answer(call("app_help", "topic" to "zzz")))
        assertEquals("home.org: 4 entries, 2 open tasks", answer(call("list_notebooks")))
        assertTrue("  [${app.id("Garden")}] Garden" in answer(call("read_notebook", "notebook" to "HOME.org")))
        assertTrue("(3 days late)" in answer(call("agenda")))
        assertTrue("Garden" in answer(call("read_entry", "id" to app.id("Ideas"))))
        assertTrue("Call Ann" in answer(call("search", "query" to "it.todo .d.today")))
        assertTrue("no entry has this id" in answer(call("read_entry", "id" to "zzz")))
        assertTrue("'title' is missing" in answer(call("create_entry", "notebook" to "home")))
        assertTrue("isn't a date" in answer(call("update_entry", "id" to app.id("Garden"), "deadline" to "soon")))
        assertTrue("must be one of: TODO, DONE" in answer(call("update_entry", "id" to app.id("Garden"), "state" to "WAIT")))
        assertTrue("changes nothing" in answer(call("update_entry", "id" to app.id("Garden"), "title" to "Garden")))
        assertTrue("into itself" in answer(call("move_entry", "id" to app.id("Ideas"), "notebook" to "home", "parent_id" to app.id("Garden"))))
        assertTrue("aren't valid JSON" in answer(ToolCall("1", "agenda", "{oops")))
        // Archives stay out of the way until someone asks for them. A long one comes in parts.
        app.books += book((1..900).joinToString("\n") { "* DONE Fix boiler $it\nCLOSED: [2025-03-04 Tue]" }, "home.org_archive")
        app.books += book("* DONE Boiler secret", "secret.org_archive")
        assertTrue("home.org_archive: 900 entries, archive" in answer(call("list_notebooks")))
        assertTrue("home.org_archive" in app.calls.last().system && "secret" !in app.calls.last().system)
        assertEquals("Nothing matches.\n(The archives hold 900 more. To see them, search again with archives set to true.)", answer(call("search", "query" to "boiler")))
        assertTrue("Fix boiler 1 CLOSED: [2025-03-04 Tue] in home.org_archive" in answer(call("search", "query" to "boiler", "archives" to "true")))
        var read = 0
        while (true) {
            val part = answer(call("read_notebook", "notebook" to "home archive", "skip" to "$read"))
            assertTrue("Fix boiler ${read + 1} " in part)
            read = Regex("with skip (\\d+)").find(part)?.groupValues?.get(1)?.toInt() ?: break
        }
        // A message brings the notes that it may be about.
        fun hint(text: String): String { app.send(ChatEvent.Stop); app.say(text); return app.chat.messages.dropLast(1).last().text }
        assertTrue("[${app.id("Garden")}] Garden in home.org" in hint("What about gardening?"))
        assertTrue("may be about" !in hint("Hello there"))
    }

    @Test
    fun `the model stops after too many steps, and you can always speak again`() {
        val app = App(listOf(book(home)), settings.copy(maxSteps = 7))
        app.say("Loop")
        repeat(40) { app.model(call("agenda")) }
        assertEquals(Phase.READY, app.chat.phase)
        assertEquals(7, app.calls.size)
        app.say("Again")
        assertEquals(Phase.THINKING, app.chat.phase)
        // New suggestions don't use up steps, so a large request gets done. A model that never ends still stops.
        repeat(60) { app.model(call("create_entry", "notebook" to "home", "title" to "Task $it")) }
        assertEquals(Phase.THINKING, app.chat.phase)
        assertEquals(60, app.chat.openCards.size)
        repeat(60) { app.model(call("create_entry", "notebook" to "home", "title" to "More $it")) }
        assertEquals(Phase.READY, app.chat.phase)
        // One turn has its own limit, however much the whole chat may hold.
        fun steps(turn: Int, context: Int) = App(listOf(book(home)), settings.copy(maxSteps = 50, turnTokens = turn, contextTokens = context)).run {
            say("x".repeat(3000)); model(text = "ok"); say("Loop")
            repeat(60) { model(call("agenda", "note" to "y".repeat(3000))) }
            assertEquals(Phase.READY, chat.phase)
            calls.size - 1
        }
        assertTrue(steps(5_000, 500_000) in 4..6)
        assertEquals(50, steps(400_000, 500_000))
        assertTrue(steps(400_000, 32_000) < 25)
    }

    @Test
    fun `questions wait for an answer, and failures allow a retry`() {
        val app = App(listOf(book(home)))
        app.say("Review")
        app.model(ToolCall("q", "ask_user", """{"question":"Still calling Ann?","choices":["Yes","No"]}"""), text = "One question.")
        app.model(text = "Done.")
        assertEquals(listOf("Yes", "No"), app.chat.openCards.single().choices)
        app.send(ChatEvent.Answer(1, "No"))
        assertTrue("\"Still calling Ann?\": No" in app.calls.last().messages.last().text)
        app.send(ChatEvent.Failed("offline"))
        assertEquals(Phase.FAILED to "offline", app.chat.phase to app.chat.error)
        app.send(ChatEvent.Retry)
        assertEquals(Phase.THINKING, app.chat.phase)
        app.send(ChatEvent.NoToolSupport)
        assertEquals(false, app.calls.last().nativeTools)
    }

    @Test
    fun `your next message cancels open cards, and each card stays with its own turn`() {
        val app = App(listOf(book(home)))
        app.say("Tidy up")
        app.model(call("archive_entry", "id" to app.id("Call Ann")), ToolCall("q", "ask_user", """{"question":"Which one?"}"""))
        app.model(call("read_notebook", "notebook" to "home"), text = "Two things.")
        app.model(text = "Done.")
        app.send(Thoughty.review(settings, app.books, NOW))
        assertEquals(2, app.chat.openCards.size)
        app.send(ChatEvent.Stop)
        app.say("The second one")
        assertTrue(app.chat.cards.all { it.status == CardStatus.CANCELED })
        assertTrue("suggestion 1, question 2" in app.calls.last().messages.dropLast(1).last().text)
        app.model(call("delete_entry", "id" to app.id("Garden")), text = "")
        app.model(text = "Here it is.")
        val turns = Turns.of(app.chat)
        assertEquals(listOf(listOf(1, 2), emptyList(), listOf(3)), turns.map { t -> t.cards.map { it.id } })
        assertEquals(listOf("Two things.", "Done."), turns[0].replies.map { it.text })
        assertEquals(listOf(Step(Look.NOTEBOOK, "home")), turns[0].steps)

        app.send(ChatEvent.Approve(3))
        app.send(ChatEvent.SayAgain("The first one"))
        assertEquals("The first one", app.calls.last().messages.last().text)
        assertTrue(app.calls.last().messages.none { it.text == "The second one" || it.text == "Here it is." })
        assertTrue(app.calls.last().messages.any { "approved suggestion 3" in it.text })
    }

    @Test
    fun `an id still finds its note after moves, new titles and approved changes`() = forAll(make = { Random(nextInt()) }) { random ->
        // Each note has its own words, so the test can tell which one it is.
        fun numbered(n: Notebook) = Notebook(n.name, Document.parse(n.doc.entries.mapIndexed { i, e -> e.withText("${n.name} note $i").terminated().raw }.joinToString("")))
        val app = App(listOf(numbered(random.notebook()), numbered(random.notebook("work.org"))))
        app.say("Hi")
        app.model(call("read_notebook", "notebook" to "home"), call("read_notebook", "notebook" to "work"))
        val wanted = app.chat.ids.associate { k -> k.id to app.books.find(k.ref)!!.entry.text }
        assertEquals(app.books.sumOf { it.doc.entries.size }, wanted.size)
        fun notes() = app.books.flatMap { it.doc.entries }.map { it.text }
        val asks = List(4) {
            val id = random.of(*wanted.keys.toTypedArray())
            when (random.nextInt(4)) {
                0 -> call("update_entry", "id" to id, "title" to random.of("Pay1", "Renamed", "Other"))
                1 -> call("create_entry", "notebook" to random.of("home", "work"), "title" to random.of("Pay1", "Call2"), "body" to "new $it")
                2 -> call("archive_entry", "id" to id)
                else -> call("move_entry", "id" to id, "notebook" to random.of("home", "work").let { n -> n }, "parent_id" to "")
            }
        }
        app.model(*asks.toTypedArray())
        // Another app renames and moves notes while the cards wait.
        app.outside { n ->
            val i = random.nextInt(n.doc.entries.size)
            if (random.chance(50)) n.doc.replace(i, n.doc.entries[i].withHeadline(title = "Outside ${n.name}")) else n.doc.arrange(listOf(i), random.of(Way.UP, Way.DOWN)).doc
        }
        for (card in app.chat.openCards.map { it.id }.shuffled(random)) {
            val before = notes().size
            app.send(ChatEvent.Approve(card))
            assertTrue(notes().size >= before)
            for ((id, text) in wanted) {
                val found = app.books.find(app.chat.ids.first { it.id == id }.ref)
                assertEquals(text, found?.entry?.text, "Lost $id after card $card of ${app.chat.cards.map { c -> c.change?.kind to c.status }}")
            }
        }
        // Only a title that both sides changed can stop a card.
        assertTrue(app.chat.cards.all { it.status == CardStatus.APPROVED || it.status == CardStatus.EXPIRED && it.change!!.kind == ChangeKind.UPDATE }, app.chat.cards.toString())
    }

    @Test
    fun `every reminder field reaches the file, and the card says what will ring`() = forAll(make = { Random(nextInt()) }) { random ->
        val app = App(listOf(book(home)))
        app.say("Hi")
        val style = random.of(*Guide.REMINDERS.keys.toTypedArray())
        val lead = random.of("10min", "1h", "1d 2h")
        val stop = random.of("code:kitchen", "item:Pills", "object:toothbrush", "slider", "numbers", "reason", "button")
        val sound = random.of(*Guide.SOUNDS.toTypedArray())
        val snooze = random.nextInt(0, 121)
        val args = listOf("reminder" to style, "remind_before" to lead, "remind_days" to "Mon, fri", "scheduled" to "2026-12-${random.nextInt(24, 31)} 07:30 ++1d")
        val more = if (style == "alarm") listOf("alarm_stop" to stop, "alarm_sound" to sound, "alarm_snooze" to "$snooze") else emptyList()
        val isNew = random.chance(50)
        app.model(if (isNew) call("create_entry", "notebook" to "home", "title" to "Up", *(args + more).toTypedArray()) else call("update_entry", "id" to app.id("Garden"), *(args + more).toTypedArray()))
        val change = app.chat.openCards.single().change!!
        val effect = Effect.of(change, app.books, app.setup.reminders, NOW)!!
        app.send(ChatEvent.Approve(1))
        val ring = AlarmPlan.build(app.books, NOW, app.setup.reminders, 1).first { it.ref.title == if (isNew) "Up" else "Garden" }
        assertEquals(listOf(ring.at, ring.style, ring.stop, ring.sound, ring.snoozeMinutes), effect.new!!.let { listOf(it.at, it.style, it.stop, it.sound, it.snooze) })
        val styles = mapOf("alarm" to NotifyStyle.ALARM, "nag" to NotifyStyle.NAG, "silent" to NotifyStyle.SILENT)
        assertEquals(styles[style] ?: NotifyStyle.STANDARD, ring.style)
        assertTrue(ring.due.dayOfWeek.value in listOf(1, 5))
        assertEquals(AlarmPlan.parseLead(lead).max(), effect.new.leads.max())
        if (style == "alarm") assertEquals(listOf(StopMethod.parse(stop.replace("button", "none"))!!.text, sound, snooze), listOf(ring.stop.text, ring.sound, ring.snoozeMinutes))
        assertNull(effect.old)
    }

    @Test
    fun `alarm fields that can't work tell the model what can`() {
        val app = App(listOf(book(home)))
        fun answer(vararg args: Pair<String, String>): String { app.send(ChatEvent.Stop); app.say("x"); app.model(call("update_entry", "id" to app.id("Pay rent"), *args)); return app.toolAnswer() }
        assertTrue("Saved codes: Kitchen" in answer("alarm_stop" to "code:Garage"))
        assertTrue("rooster" in answer("alarm_sound" to "duck"))
        assertTrue("must be one of: alarm, nag" in answer("reminder" to "loud"))
        // New tags never drop an alarm, and a way to stop only makes sense for an alarm.
        answer("alarm_stop" to "slider", "tags" to "money")
        assertTrue(app.chat.openCards.single().change!!.after.lines().first().let { it.startsWith("* TODO Pay rent") && it.endsWith(":money:alarm:") }, app.chat.openCards.toString())
        app.send(ChatEvent.Stop); app.say("x")
        app.model(call("update_entry", "id" to app.id("Garden"), "reminder" to "alarm"))
        assertTrue("needs a date" in app.toolAnswer())
        app.send(ChatEvent.Stop); app.say("x")
        app.model(call("create_entry", "notebook" to "home", "title" to "Pills", "scheduled" to "2026-12-24", "repeat_until" to "2027-01-31"))
        assertTrue("date that repeats" in app.toolAnswer())
        // An alarm in the past would never ring, so the model hears what time it is.
        assertTrue("would never ring" in answer("deadline" to "${TODAY} 00:01", "reminder" to "alarm").also { assertTrue(NOW.toLocalTime().toString().take(5) in it, it) })
        // The camera knows common things by their everyday names, whatever the model writes in front.
        fun stop(text: String): String? { answer("deadline" to "${TODAY.plusDays(1)} 07:00", "alarm_stop" to text); return app.chat.openCards.singleOrNull()?.change?.let { Document.parse(it.after).entries[0].property("ALARM_DISMISS") } }
        assertEquals(listOf("object:toothbrush", "object:toothbrush", "object:cup", "object:refrigerator", "item:Pills", null), listOf("object:toothbrush", "a toothbrush", "item:mug", "photo:Fridge", "object:pills", "object:unicorn").map(::stop))
        assertTrue("find_alarm_stop" in app.toolAnswer())
        // The model gets a few examples, and searches the rest by name, everyday name, kind or place.
        assertFalse("giraffe" in Guide.brief(app.setup))
        fun find(words: String): String { app.send(ChatEvent.Stop); app.say("x"); app.model(call("find_alarm_stop", "query" to words)); return app.toolAnswer() }
        for (id in ObjectCategories.ids) assertEquals(id, ObjectCategories.search(id).first())
        assertEquals("cup", ObjectCategories.search("my coffee mug").first())
        for ((words, thing) in listOf("something in the kitchen" to "object:refrigerator", "in the bathroom" to "object:toothbrush", "fruits" to "object:banana", "an animal" to "object:dog", "the fridge" to "object:refrigerator", "kitchen code" to "code:Kitchen", "pills" to "item:Pills")) assertTrue(thing in find(words), words + ": " + find(words))
        assertFalse("object:giraffe" in find("something in the kitchen"))
        assertTrue(find("unicorn").let { "Nothing fits" in it && "object:giraffe" in it && "code" in it })
    }

    @Test
    fun `a time from now counts from your message, and rings even if you approve late`() {
        val app = App(listOf(book("* Alarms\n")))
        app.now = NOW.plusSeconds(20)
        app.say("Wake me in 5 minutes and remind me to drink")
        app.now = app.now.plusSeconds(90)
        app.model(call("create_entry", "notebook" to "home", "title" to "Wake", "scheduled" to "in 5 min", "reminder" to "alarm"), call("send_reminder", "text" to "Drink", "at" to "in 5 min"))
        // Org dates have no seconds, so it rounds up and never rings early.
        assertEquals(NOW.plusMinutes(6), app.reminders.single().at)
        fun rings() = AlarmPlan.build(app.books, app.now.minusMinutes(1), app.setup.reminders).single().at
        val waiting = app.chat to app.books
        app.send(ChatEvent.Approve(1))
        assertEquals(NOW.plusMinutes(6), rings())
        app.chat = waiting.first; app.books = waiting.second
        app.now = NOW.plusMinutes(9).plusSeconds(5)
        app.send(ChatEvent.Approve(1))
        assertEquals(NOW.plusMinutes(10), rings())
    }

    @Test
    fun `reminders come at the first time you allow, or not at all`() = forAll(make = {
        Triple(NOW.plusMinutes(nextLong(-500, 5000)), settings.copy(quietFromHour = nextInt(24), quietToHour = nextInt(24), remindersPerDay = nextInt(4)), nextInt(4))
    }) { (wanted, s, sent) ->
        val quiet = generateSequence(s.quietFromHour) { (it + 1) % 24 }.takeWhile { it != s.quietToHour }.toSet()
        var best = maxOf(wanted, NOW)
        while (best.hour in quiet) best = best.plusHours(1).withMinute(0)
        val at = Thoughty.placeReminder(wanted, NOW, List(sent) { SentReminder("", best) }, s)
        assertEquals(if (sent < s.remindersPerDay) best else null, at)
    }

    @Test
    fun `Thoughty reminds you without a card, up to your limit`() {
        val app = App(emptyList(), settings.copy(remindersPerDay = 2))
        val day = TODAY.plusDays(1)
        fun remind(text: String, at: String) = call("send_reminder", "text" to text, "at" to at)
        app.say("Remind me")
        app.model(remind("Call Ana", "$day 17:30"), remind("Pack", "$day"), remind("Too many", "$day 18:00"))
        assertEquals(listOf(SentReminder("Call Ana", day.atTime(17, 30)), SentReminder("Pack", day.atTime(9, 0))), app.reminders)
        assertTrue(app.toolAnswer().startsWith("Not sent"))
        assertTrue(app.chat.openCards.isEmpty())
        app.model(remind("Bad", "soon"))
        assertTrue("isn't a time" in app.toolAnswer(), app.toolAnswer())
    }

    @Test
    fun `reviews run on schedule`() {
        val s = settings.copy(reviewEveryDays = 3, reviewHour = 18)
        assertNull(Thoughty.nextReview(settings, null, NOW))
        assertEquals(TODAY.atTime(18, 0), Thoughty.nextReview(s, null, NOW))
        assertEquals(TODAY.plusDays(1).atTime(18, 0), Thoughty.nextReview(s, null, NOW.plusHours(9)))
        assertEquals(TODAY.plusDays(1).atTime(18, 0), Thoughty.nextReview(s, NOW.minusDays(2), NOW))
        assertTrue("Pay rent" in Thoughty.review(s, listOf(book(home)), NOW).note)
        // A reminder that comes due starts its own chat, always the same one.
        val chat = Thoughty.reminderChat(SentReminder("Call Ana", NOW))
        assertEquals("Call Ana", chat.title)
        assertEquals(listOf("Call Ana"), Turns.of(chat).flatMap { it.replies }.map { it.text })
        assertEquals(chat.id, Thoughty.reminderChat(SentReminder("Call Ana", NOW)).id)
    }

    @Test
    fun `Thoughty schedules a task only when you approve, and it runs once for each time`() {
        val app = App(listOf(book(home)))
        fun plan(at: String, prompt: String = "Plan my day") = call("schedule_task", "name" to "Morning plan", "prompt" to prompt, "at" to at, "days" to "mon tue wed thu fri")
        app.say("Plan my day each morning")
        app.model(plan("$TODAY 07:00 ++1d"))
        assertTrue(app.tasks.isEmpty())
        app.send(ChatEvent.Approve(1))
        var task = app.tasks.single()
        // Follow it for a month, with the phone off at times.
        val ran = mutableListOf<LocalDateTime>()
        var now = NOW
        while (now < NOW.plusDays(30)) {
            task.next?.takeIf { it <= now }?.let { ran += it; task = task.copy(last = now) }
            now = now.plusHours(if (now.dayOfMonth % 9 == 0) 60 else 5)
        }
        assertEquals(ran, ran.distinct().sorted())
        assertTrue(ran.size > 10 && ran.all { it.dayOfWeek.value <= 5 && it.hour == 7 && it > NOW }, "$ran")
        assertNull(task.copy(at = "$TODAY 07:00").next)
        assertNull(task.turn(false, now).next)
        assertTrue(task.turn(true, now).next!! > now)

        // The same name changes the task, and the model knows which tasks there are.
        app.send(ChatEvent.Stop); app.say("Make it 8")
        assertTrue("\"Morning plan\"" in app.calls.last().system)
        app.model(plan("$TODAY 08:00 ++1d", "Plan it well"))
        app.send(ChatEvent.Approve(2))
        assertEquals("Plan it well", app.tasks.single().prompt)
        val chat = Thoughty.step(Thoughty.taskChat(app.tasks[0], app.chat, NOW), Thoughty.runTask(app.tasks[0]), app.books, settings, NOW).first
        assertEquals("Morning plan", chat.title)
        app.send(ChatEvent.Stop); app.say("Stop it")
        app.model(call("remove_task", "name" to "morning plan"))
        app.send(ChatEvent.ApproveMany(mapOf(3 to null)))
        assertTrue(app.tasks.isEmpty())
    }

    @Test
    fun `dates from the model parse in common forms`() {
        fun parse(t: String) = Tools.parseWhen(t)?.toString()
        assertEquals("<2026-12-24 Thu>", parse("2026-12-24"))
        assertEquals("<2026-12-24 Thu 10:00 +1w>", parse("<2026-12-24 Thu 10:00 +1w>"))
        assertEquals("<2026-12-24 Thu 10:00>", parse("2026-12-24T10:00:00Z"))
        assertNull(parse("next week"))
        fun fromNow(t: String) = Tools.parseWhen(t, NOW)?.start
        for (t in listOf("in 90 min", "+90m", "in 1h 30min", "1 hour and 30 minutes from now", "In 1.5 hours", "in 5400 seconds")) assertEquals(NOW.plusMinutes(90), fromNow(t), t)
        assertEquals(TODAY.plusDays(3).toString(), Tools.parseWhen("in 3 days", NOW)!!.let { assertNull(it.time); it.date.toString() })
        assertEquals("++1d", Tools.parseWhen("in 5 min ++1d", NOW)!!.repeater.toString())
        for (t in listOf("in a while", "5", "in", "in 5 min or so", "in 5 months")) assertNull(fromNow(t), t)
    }

    @Test
    fun `requests follow the OpenAI format`() {
        val app = App(listOf(book(home)))
        app.say("Hi")
        app.model(call("agenda"))
        val c = app.calls.last()
        val native = Json.parseToJsonElement(Wire.request("m", c.system, c.messages, nativeTools = true, stream = true)).jsonObject
        assertEquals(listOf("system", "user", "user", "assistant", "tool"), native["messages"]!!.jsonArray.map { (it.jsonObject["role"] as JsonPrimitive).content })
        assertEquals(Tools.all.size, native["tools"]!!.jsonArray.size)
        val plain = Json.parseToJsonElement(Wire.request("m", c.system, c.messages, nativeTools = false, stream = false)).jsonObject
        assertNull(plain["tools"])
        assertTrue(plain["messages"]!!.jsonArray.none { "tool_calls" in it.jsonObject || (it.jsonObject["role"] as JsonPrimitive).content == "tool" })

        // Servers keep their work on the start of a request, so each request must start with the last one.
        app.model(ToolCall("q", "ask_user", """{"question":"Why?"}"""))
        app.model(text = "Done.")
        val events = listOf(ChatEvent.Answer(1, "Because"), ChatEvent.Failed("offline"), ChatEvent.Retry, ChatEvent.Replied(Reply("Good.", emptyList())), ChatEvent.Said("Bye"))
        for (e in events) { app.now = app.now.plusHours(9); app.send(e) }
        app.calls.zipWithNext { a, b -> assertEquals(a.system to a.messages, b.system to b.messages.take(a.messages.size)) }
        val time = app.calls.last().messages.last { it.text.startsWith("Now:") }.text
        assertTrue("${app.now.toLocalDate()}" in time.lines().first() && "${app.now.toLocalTime()}" in time, time)
    }

    @Test
    fun `reads streamed, whole and text replies`() {
        val streamed = Wire.Collector()
        val shown = listOf(
            ": keep-alive", """data: {"choices":[{"delta":{"content":"Let me "}}]}""", """data: {"choices":[{"delta":{"content":"look."}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"agenda","arguments":"{\"da"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"ys\":3}"}}]}}]}""", "data: [DONE]",
        ).joinToString("") { streamed.line(it) }
        assertEquals("Let me look.", shown)
        val thinks = Wire.Collector().apply { line("""data: {"choices":[{"delta":{"reasoning_content":"Hmm. "}}]}"""); line("""data: {"choices":[{"delta":{"content":"<think>Maybe</think>Yes"}}]}"""); line("""data: {"choices":[],"usage":{"prompt_tokens":70}}""") }
        assertEquals(Reply("Yes", emptyList(), "Hmm. Maybe", 70), thinks.reply(1))
        assertEquals(Reply("Let me look.", listOf(ToolCall("a", "agenda", """{"days":3}"""))), streamed.reply(1))

        val whole = Wire.Collector().apply { line("""{"choices":[{"message":{"content":null,"tool_calls":[{"id":"b","function":{"name":"agenda","arguments":{"days":1}}}]}}]}""") }
        assertEquals("""{"days":1}""", whole.reply(1).calls.single().arguments)

        val text = Wire.readTextCalls("Sure.\n```json\n{\"tool\": \"search\", \"arguments\": {\"query\": \"x\"}}\n```", 5)
        assertEquals(Reply("Sure.", listOf(ToolCall("text-5", "search", """{"query":"x"}"""))), text)
        assertTrue(Wire.readTextCalls("""{"tool":"agenda"}""", 1).calls.size == 1)
        assertEquals("Use ```json {\"a\":1} ```", Wire.readTextCalls("Use ```json {\"a\":1} ```", 1).text)

        assertNotNull(Wire.Collector().apply { line("""data: {"error":{"message":"Slow down"}}""") }.error)
    }

    @Test
    fun `Markdown in a reply becomes parts that the app can show`() {
        val reply = "## Plan\nCall **Ann** about [the lease](https://a.b/c).\n\n1. First\n  - use `code`\n```\n* not a list\n```\n| a | b |\n| 1 | 2 |\nDone, 2 * 3 * 4."
        assertEquals(
            listOf(
                Block.Heading("Plan"), Block.Paragraph("Call *Ann* about [[https://a.b/c][the lease]]."), Block.Item("1.", 0, "First"), Block.Item("", 1, "use ~code~"),
                Block.Code("* not a list\n| a | b |\n| 1 | 2 |"), Block.Paragraph("Done, 2 * 3 * 4."),
            ),
            Prose.blocks(reply),
        )
        // A reply that is still coming in can stop anywhere, and no word gets lost.
        for (end in 1..reply.length) for (w in Regex("[A-Za-z]{3,}").findAll(reply.take(end))) assertTrue(w.value in Prose.blocks(reply.take(end)).toString(), reply.take(end))
    }

    @Test
    fun `long chats drop old messages but keep tool calls with their results`() {
        fun size(c: ChatEffect.CallModel) = Wire.request("", c.system, c.messages, nativeTools = true, stream = false).length
        // The server counts the tokens, and its count decides how much of the chat fits.
        fun play(context: Int, perToken: Int) = App(listOf(book(home)), settings.copy(contextTokens = context)).also { app ->
            fun count() = size(app.calls.last()) / perToken
            repeat(30) { app.say("x".repeat(9000)); app.send(ChatEvent.Replied(Reply("", listOf(call("agenda")), tokens = count()))); app.send(ChatEvent.Replied(Reply("ok", emptyList(), tokens = count()))) }
        }
        for (perToken in listOf(2, 4)) {
            val app = play(40_000, perToken)
            assertTrue(app.calls.drop(2).all { size(it) / perToken <= app.s.room * 1.02 })
            for (c in app.calls) {
                assertTrue(c.messages.first().text.startsWith("Now:"))
                assertEquals(c.messages.flatMap { m -> m.calls.map { it.id } }, c.messages.mapNotNull { it.callId })
            }
            // Each cut makes the server read the chat again, so cuts are rare.
            val cuts = app.calls.zipWithNext().count { (a, b) -> a.messages.first() != b.messages.first() || b.messages.size < a.messages.size }
            assertTrue(cuts in 1..8, "$cuts")
            assertTrue(app.chat.from > 0)
        }
        assertEquals(0, play(500_000, 4).chat.from)
    }

    @Test
    fun `a created entry works in a file with no line break at the end`() {
        val n = Notebook("a.org", Document.parse("* A\nlast line"))
        val app = App(listOf(n))
        app.say("x")
        app.model(call("create_entry", "notebook" to "a", "title" to "B", "repeat_until" to "2027-01-01", "deadline" to "2026-12-24 +1d"))
        app.send(ChatEvent.Approve(1))
        assertEquals("* A\nlast line\n* B\nDEADLINE: <2026-12-24 Thu +1d>\n:PROPERTIES:\n:REPEAT_UNTIL: [2027-01-01 Fri]\n:END:\n", app.text("a.org"))
        assertEquals(LocalDate.of(2027, 1, 1), Tools.parseWhen("2027-01-01")!!.date)
        assertEquals(ChangeKind.CREATE, Change(ChangeKind.CREATE, "a").kind)
    }
}
