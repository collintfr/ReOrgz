package com.collintfr.reorgz

import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.Secrets
import com.collintfr.reorgz.ui.Place
import com.collintfr.reorgz.core.EntryRef
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThoughtyScenarios : Scenario() {
    private fun stream(vararg parts: String) = MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(parts.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n").build()
    private fun add(id: String, i: Int, title: String) = """{"index":$i,"id":"$id","type":"function","function":{"name":"create_entry","arguments":"{\"notebook\":\"home.org\",\"title\":\"$title\",\"state\":\"TODO\"}"}}"""

    private val start = "* One\n* TODO Call :phone:\nDEADLINE: ${stamp(today)}\nAsk about the car.\nBring the keys.\n"
    private fun update(id: String, i: Int): String {
        val arguments = buildJsonObject {
            put("id", EntryRef("home.org", listOf("Call")).handle)
            put("title", "Call Ana"); put("deadline", "${today.plusDays(2)} 10:00"); put("body", "Ask about the trip.\nBring the keys.")
            putJsonArray("tags") { add("family") }
        }.toString()
        return """{"index":$i,"id":"$id","type":"function","function":{"name":"update_entry","arguments":${JsonPrimitive(arguments)}}}"""
    }

    @Test
    fun `you connect a model at home without a key, and see why when it doesn't work`() {
        MockWebServer().use { server ->
            server.start()
            val address = server.url("/v1").toString()
            graph.settings.update { it.copy(thoughty = ThoughtySettings(url = address)) }
            graph.secrets[Secrets.MODEL] = "old key"
            open("home.org" to start)
            screen.runOnIdle { ui.root(Place.ThoughtySetup) }

            server.enqueue(MockResponse.Builder().code(401).body("no").build())
            tap("Show models")
            see("The service refused your key")
            assertEquals("Bearer old key", server.takeRequest().headers["Authorization"])
            tap("Remove key")
            server.enqueue(MockResponse.Builder().code(401).body("no").build())
            tap("Show models")
            see("The service asks for a key")
            server.enqueue(MockResponse.Builder().code(404).body("Not here").build())
            tap("Show models")
            see("$address/models: HTTP 404 Not here")
            picture("model-problem")

            server.enqueue(MockResponse.Builder().body("""{"object": "list", "data": [{"id": "qwen4-35b-a3b-gsq-rco-iq2_s", "object": "model", "status": {"value": "loaded"}, "limit": {"context": 32768}}]}""").build())
            tap("Show models")
            tap("qwen4-35b-a3b-gsq-rco-iq2_s")
            assertTrue(!sees("HTTP 404"))
            picture("model-home")
            // Some servers don't know how to count tokens, so the app asks again without that.
            server.enqueue(MockResponse.Builder().code(400).body("""{"error":{"message":"Unknown field: stream_options"}}""").build())
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Hello from home."}}]}"""))
            screen.runOnIdle { ui.root(Place.Thoughty) }
            type("Ask Thoughty", "Hi")
            tapIcon("Send")
            see("Hello from home.")
            val sent = List(5) { server.takeRequest() }
            assertTrue(sent.all { it.headers["Authorization"] == null })
            assertEquals(listOf(true, false), sent.takeLast(2).map { "stream_options" in it.body!!.utf8() })

            server.close()
            screen.runOnIdle { ui.root(Place.ThoughtySetup) }
            tap("Show models")
            see("ConnectException")
        }
    }

    private fun call(id: String, name: String, arguments: String) = """{"index":0,"id":"$id","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(arguments)}}}"""

    @Test
    fun `you change your mind in a chat, start another one, and come back to the first`() {
        MockWebServer().use { server ->
            server.start()
            graph.alarms.saveCode(com.collintfr.reorgz.alarm.SavedCode("Kitchen", "123"))
            graph.settings.update { it.copy(thoughty = ThoughtySettings(url = server.url("/v1").toString(), model = "test")) }
            open("home.org" to start)
            screen.runOnIdle { ui.root(Place.Thoughty) }
            fun say(text: String) { type("Ask Thoughty", text); tapIcon("Send") }

            server.enqueue(stream("""{"choices":[{"delta":{"reasoning_content":"They want an alarm.","tool_calls":[${call("r", "read_notebook", """{"notebook":"home.org"}""")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Here is a **weekday** alarm:\n- It rings at 7\n- You scan a code","tool_calls":[${call("a", "create_entry", """{"notebook":"home.org","title":"Wake up","scheduled":"$today 07:00 ++1d","reminder":"alarm","remind_days":"mon tue wed thu fri","alarm_stop":"code:Kitchen"}""")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Approve it to set the alarm."}}]}"""))
            say("Wake me at 7")
            listOf("Read home.org", "How Thoughty got there", "Adds an alarm.", "Only on Mon, Tue, Wed, Thu, Fri. Scan the code \"Kitchen\" to stop it.").let { all -> see("Approve it to set the alarm."); picture("chat-alarm"); all.forEach { scrollTo(it); see(it) } }

            // A new message cancels the card, and Thoughty hears about it.
            server.enqueue(stream("""{"choices":[{"delta":{"content":"No alarm then."}}]}"""))
            say("Never mind")
            see("Canceled: Wake up")
            see("No alarm then.")
            repeat(3) { server.takeRequest() }
            assertTrue("these are canceled: suggestion 1" in server.takeRequest().body!!.utf8())
            assertEquals(start, file())
            tap("Never mind")
            tap("Save to inbox")
            until("The message isn't in the inbox") { "* Never mind" in file("inbox.org") }

            tapIcon("New chat")
            see("What can I do for you?")
            picture("chat-empty")
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Hi again."}}]}"""))
            say("Hello")
            until("No answer: ${graph.thoughty.state.value} ${server.requestCount}") { sees("Hi again.") }
            tapIcon("Past chats")
            see("Today")
            picture("chat-list")
            tap("Wake me at 7")
            see("Canceled: Wake up")
            until("The first chat isn't open") { graph.thoughty.state.value.title == "Wake me at 7" && graph.thoughty.past.value.size == 2 }

            // The first chat goes on, and "Try again" asks the same thing once more.
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Still nothing to do."}}]}"""))
            tapIcon("Try again")
            see("Still nothing to do.")
            assertTrue(!sees("No alarm then."))

            // A review gets its own chat and leaves the open one alone. So does each reminder, once it's due.
            server.enqueue(stream("""{"choices":[{"delta":{"tool_calls":[${call("q", "ask_user", """{"question":"Is the trip still on?"}""")},${call("s", "send_reminder", """{"text":"Pack your bag","at":"${today.plusDays(1)} 17:30"}""").replace("\"index\":0", "\"index\":1")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"One question for you."}}]}"""))
            val open = graph.thoughty.state.value
            val review = runBlocking { graph.thoughty.review()!! }
            assertEquals(open.messages, graph.thoughty.state.value.messages)
            assertEquals(1, review.openCards.size)
            tapIcon("Past chats")
            listOf("Scheduled", "Pack your bag", "Reviews", "1 thing waits for you").forEach { see(it) }
            picture("chat-list-sections")
            tap("1 thing waits for you")
            see("Is the trip still on?")
            graph.timers.tick(today.plusDays(1).atTime(17, 31))
            assertTrue(graph.settings.value.coming.isEmpty())
            val reminder = graph.thoughty.past.value.single { it.title == "Pack your bag" }
            runBlocking { graph.thoughty.open(reminder.id) }
            see("Pack your bag")
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Good. Safe travels."}}]}"""))
            say("Done")
            see("Good. Safe travels.")
            assertEquals(4, graph.thoughty.past.value.size)
        }
    }

    @Test
    fun `Thoughty schedules a task that you approve, and each run gets its own chat`() {
        MockWebServer().use { server ->
            server.start()
            graph.settings.update { it.copy(thoughty = ThoughtySettings(url = server.url("/v1").toString(), model = "test")) }
            open("home.org" to "* TODO Call Ana\n")
            screen.runOnIdle { ui.root(Place.Thoughty) }
            server.enqueue(stream("""{"choices":[{"delta":{"tool_calls":[${call("s", "schedule_task", """{"name":"Morning plan","prompt":"Plan my day","at":"${today.plusDays(1)} 07:00 ++1d"}""")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Here it is."}}]}"""))
            type("Ask Thoughty", "Plan my day each morning")
            tapIcon("Send")
            see("New scheduled task")
            until("No answer") { sees("Here it is.") }
            picture("task-card")
            assertTrue(graph.settings.value.tasks.isEmpty())
            tap("Approve")
            until("The task isn't saved") { graph.settings.value.tasks.singleOrNull()?.name == "Morning plan" }
            repeat(2) { server.takeRequest() }

            tapIcon("Past chats")
            tap("Scheduled tasks")
            see("Every day at")
            picture("tasks")
            tap("Morning plan")
            picture("task-sheet", sheet = true)
            tap("Weekdays")
            retype("Plan my day", "Plan my day well")
            tap("Save")
            until("The task didn't change") { graph.settings.value.tasks.single().let { it.days.size == 5 && it.prompt == "Plan my day well" } }

            // It runs on its own, away from the open chat.
            val open = graph.thoughty.state.value
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Call Ana first."}}]}"""))
            val chat = runBlocking { graph.thoughty.run(graph.settings.value.tasks.single())!! }
            assertEquals(open.messages, graph.thoughty.state.value.messages)
            assertTrue("Plan my day well" in server.takeRequest().body!!.utf8())
            graph.timers.tick(graph.settings.value.tasks.single().next!!.plusMinutes(1))
            assertTrue(graph.settings.value.tasks.single().let { it.last != null && it.next!! > it.last!! })
            screen.runOnIdle { ui.root(Place.Thoughty) }
            tapIcon("Past chats")
            see("Scheduled")
            runBlocking { graph.thoughty.open(chat.id) }
            see("Call Ana first.")
        }
    }

    @Test
    fun `you approve part of a batch, Thoughty hears why you reject one, and one undo takes it all back`() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Here are four tasks.","tool_calls":[${add("a", 0, "Buy paint")},${add("b", 1, "Sell car")},${update("c", 2)},${add("d", 3, "Buy a boat")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Pick the ones you like."}}]}"""))
            repeat(3) { server.enqueue(stream("""{"choices":[{"delta":{"content":"Fine."}}]}""")) }
            graph.settings.update { it.copy(thoughty = ThoughtySettings(url = server.url("/v1").toString(), model = "test")) }
            graph.secrets[Secrets.MODEL] = "key"
            open("home.org" to start)
            screen.runOnIdle { ui.root(Place.Thoughty) }
            type("Ask Thoughty", "Plan my week")
            tapIcon("Send")
            until("The suggestions didn't arrive: ${graph.thoughty.state.value}") { graph.thoughty.state.value.let { it.openCards.size == 4 && it.phase == Phase.READY } }
            val first = server.takeRequest()
            server.takeRequest()
            assertEquals("Bearer key", first.headers["Authorization"])
            assertEquals(start, file(), "Thoughty changed a note before you approved it")

            fun act(title: String, change: suspend (Int) -> Unit) { val id = graph.thoughty.state.value.openCards.first { title in it.change!!.after }.id; kotlinx.coroutines.runBlocking { change(id) } }
            picture("thoughty-cards")
            act("Sell car") { graph.thoughty.send(com.collintfr.reorgz.core.thoughty.ChatEvent.Reject(it, "I need the car")) }
            until("Thoughty didn't answer") { graph.thoughty.state.value.phase == Phase.READY && server.requestCount >= 3 }
            assertTrue("I need the car" in server.takeRequest().body!!.utf8())
            tapIcon("Buy a boat")
            picture("thoughty-batch")
            tap("Approve 2 changes")
            until("The approved tasks aren't in the file") { "Buy paint" in file() && "Call Ana" in file() }
            assertTrue("Sell car" !in file() && "Buy a boat" !in file())
            assertTrue(file().startsWith("* One\n"))
            until("A card is still open") { graph.thoughty.state.value.openCards.isEmpty() }
            tap("Undo")
            until("Undo didn't take back the batch") { file() == start }
        }
    }
}
