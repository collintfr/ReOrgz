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
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Hello from home."}}]}"""))
            screen.runOnIdle { ui.root(Place.Thoughty) }
            type("Ask Thoughty", "Hi")
            tapIcon("Send")
            see("Hello from home.")
            repeat(4) { assertEquals(null, server.takeRequest().headers["Authorization"]) }

            server.close()
            screen.runOnIdle { ui.root(Place.ThoughtySetup) }
            tap("Show models")
            see("ConnectException")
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
