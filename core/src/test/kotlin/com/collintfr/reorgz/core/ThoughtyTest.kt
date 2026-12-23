package com.collintfr.reorgz.core

import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Side
import com.collintfr.reorgz.core.thoughty.CardStatus
import com.collintfr.reorgz.core.thoughty.Change
import com.collintfr.reorgz.core.thoughty.ChangeKind
import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.core.thoughty.ChatEffect
import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.Preview
import com.collintfr.reorgz.core.thoughty.Reply
import com.collintfr.reorgz.core.thoughty.Role
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.core.thoughty.ToolCall
import com.collintfr.reorgz.core.thoughty.Tools
import com.collintfr.reorgz.core.thoughty.Wire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThoughtyTest {
    private val settings = ThoughtySettings(model = "test")

    /** Plays the part of the app: keeps the notebooks and carries out effects. */
    private inner class App(var books: List<Notebook>, val s: ThoughtySettings = settings) {
        var chat = Chat()
        val calls = mutableListOf<ChatEffect.CallModel>()
        val reminders = mutableListOf<SentReminder>()
        fun send(event: ChatEvent): List<ChatEffect> {
            val (next, effects) = Thoughty.step(chat, event, books, s, NOW)
            chat = Json.decodeFromString(Json.encodeToString(Chat.serializer(), next))
            effects.forEach { e ->
                when (e) {
                    is ChatEffect.CallModel -> calls += e
                    is ChatEffect.Remind -> reminders += e.reminder
                    is ChatEffect.Write -> e.applied.documents.forEach { (name, doc) -> books = books.filter { it.name != name } + Notebook(name, doc) }
                }
            }
            return effects
        }
        fun say(text: String) = send(ChatEvent.Said(text))
        fun model(vararg calls: ToolCall, text: String = "") = send(ChatEvent.Replied(Reply(text, calls.toList())))
        fun toolAnswer() = chat.messages.last { it.role == Role.TOOL }.text
        fun id(title: String) = books.flatMap { n -> n.doc.entries.indices.map { n.ref(it) } }.first { it.title == title }.handle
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
        val cards = app.chat.openCards.filter { it.change != null }.map { it.id }
        val (yes, no) = cards.shuffled(random).partition { random.chance(70) }
        val effects = app.send(ChatEvent.ApproveMany(yes.associateWith { null }, no))
        assertTrue(effects.size <= 1)
        val together = app.books.associate { it.name to it.doc.text } to app.chat.cards
        app.chat = start.first; app.books = start.second
        yes.forEach { app.send(ChatEvent.Approve(it)) }
        no.forEach { app.send(ChatEvent.Reject(it)) }
        assertEquals(app.books.associate { it.name to it.doc.text } to app.chat.cards, together)
        assertTrue(app.chat.cards.filter { it.id in no }.all { it.status == CardStatus.REJECTED })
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
    fun `a suggestion expires when the entry changes`() {
        val app = App(listOf(book(home)))
        app.say("Finish it")
        app.model(call("update_entry", "id" to app.id("Call Ann"), "state" to "DONE"))
        app.books = listOf(book(home.replace("** Garden", "** Garden\n** More")))
        assertTrue(app.chat.openCards.single().change!!.after.contains("CLOSED: [2026-12-23 Wed 10:00]"))
        app.books = listOf(book(home.replace("Call Ann", "Call Ann\nShe moved")))
        app.send(ChatEvent.Approve(1))
        assertEquals(CardStatus.EXPIRED, app.chat.cards.single().status)
        assertTrue("She moved" in app.text())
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
            call("archive_entry", "id" to app.id("Call Ann")), call("delete_entry", "id" to app.id("Pay rent")),
        )
        listOf(1, 2, 3).forEach { app.send(ChatEvent.Approve(it)) }
        assertEquals("* Later\n** Ideas\n*** Garden\n", app.text("work.org"))
        assertEquals("", app.text())
        assertTrue("* TODO Call Ann" in app.text("home.org_archive"))
        assertEquals(Phase.THINKING, app.chat.phase)
    }

    @Test
    fun `tools give the model useful answers and errors`() {
        val app = App(listOf(book(home)))
        fun answer(call: ToolCall): String { app.send(ChatEvent.Stop); app.say("x"); app.model(call); return app.toolAnswer() }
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
    }

    @Test
    fun `dates from the model parse in common forms`() {
        fun parse(t: String) = Tools.parseWhen(t)?.toString()
        assertEquals("<2026-12-24 Thu>", parse("2026-12-24"))
        assertEquals("<2026-12-24 Thu 10:00 +1w>", parse("<2026-12-24 Thu 10:00 +1w>"))
        assertEquals("<2026-12-24 Thu 10:00>", parse("2026-12-24T10:00:00Z"))
        assertNull(parse("next week"))
    }

    @Test
    fun `requests follow the OpenAI format`() {
        val app = App(listOf(book(home)))
        app.say("Hi")
        app.model(call("agenda"))
        val c = app.calls.last()
        val native = Json.parseToJsonElement(Wire.request("m", c.system, c.messages, nativeTools = true, stream = true)).jsonObject
        assertEquals(listOf("system", "user", "assistant", "tool"), native["messages"]!!.jsonArray.map { (it.jsonObject["role"] as JsonPrimitive).content })
        assertEquals(Tools.all.size, native["tools"]!!.jsonArray.size)
        val plain = Json.parseToJsonElement(Wire.request("m", c.system, c.messages, nativeTools = false, stream = false)).jsonObject
        assertNull(plain["tools"])
        assertTrue(plain["messages"]!!.jsonArray.none { "tool_calls" in it.jsonObject || (it.jsonObject["role"] as JsonPrimitive).content == "tool" })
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
    fun `long chats drop old messages but keep tool calls with their results`() {
        val app = App(listOf(book(home)), settings.copy(maxCharacters = 30_000))
        repeat(12) { app.say("x".repeat(9000)); app.model(call("agenda")); app.model(text = "ok") }
        val sent = app.calls.last().messages
        assertTrue(sent.sumOf { it.text.length } in 18_000..32_000)
        assertEquals(Role.USER, sent.first().role)
        val made = sent.flatMap { m -> m.calls.map { it.id } }
        assertEquals(made, sent.mapNotNull { it.callId })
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
