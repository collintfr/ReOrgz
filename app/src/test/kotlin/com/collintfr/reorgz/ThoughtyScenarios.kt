package com.collintfr.reorgz

import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.Secrets
import com.collintfr.reorgz.ui.Place
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThoughtyScenarios : Scenario() {
    private fun stream(vararg parts: String) = MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(parts.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n").build()
    private fun add(id: String, i: Int, title: String) = """{"index":$i,"id":"$id","type":"function","function":{"name":"create_entry","arguments":"{\"notebook\":\"home.org\",\"title\":\"$title\",\"state\":\"TODO\"}"}}"""

    @Test
    fun `you approve two of three suggestions, and Thoughty hears why you reject one`() {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Here are three tasks.","tool_calls":[${add("a", 0, "Buy paint")},${add("b", 1, "Sell car")},${add("c", 2, "Call Ana")}]}}]}"""))
            server.enqueue(stream("""{"choices":[{"delta":{"content":"Pick the ones you like."}}]}"""))
            repeat(3) { server.enqueue(stream("""{"choices":[{"delta":{"content":"Fine."}}]}""")) }
            graph.settings.update { it.copy(thoughty = ThoughtySettings(url = server.url("/v1").toString(), model = "test")) }
            graph.secrets[Secrets.MODEL] = "key"
            open("home.org" to "* One\n")
            screen.runOnIdle { ui.root(Place.Thoughty) }
            type("Ask Thoughty", "Plan my week")
            tapIcon("Send")
            until("The suggestions didn't arrive: ${graph.thoughty.state.value}") { graph.thoughty.state.value.let { it.openCards.size == 3 && it.phase == Phase.READY } }
            val first = server.takeRequest()
            server.takeRequest()
            assertEquals("Bearer key", first.headers["Authorization"])
            assertEquals("* One\n", file(), "Thoughty changed a note before you approved it")

            fun act(title: String, change: suspend (Int) -> Unit) { val id = graph.thoughty.state.value.openCards.first { title in it.change!!.after }.id; kotlinx.coroutines.runBlocking { change(id) } }
            picture("thoughty-cards")
            act("Sell car") { graph.thoughty.send(com.collintfr.reorgz.core.thoughty.ChatEvent.Reject(it, "I need the car")) }
            until("Thoughty didn't answer") { graph.thoughty.state.value.phase == Phase.READY && server.requestCount >= 3 }
            assertTrue("I need the car" in server.takeRequest().body!!.utf8())
            tap("Approve all")
            until("The approved tasks aren't in the file") { "Buy paint" in file() && "Call Ana" in file() }
            assertTrue("Sell car" !in file())
            assertTrue(file().startsWith("* One\n"))
        }
    }
}
