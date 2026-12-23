package com.collintfr.reorgz

import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.Secrets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Talks to a real model with made-up notes. Runs only with -Dlive.agent=<model name>. */
class LiveThoughtyTest : Scenario() {
    private val chat get() = graph.thoughty.state.value

    private fun say(event: ChatEvent) = runBlocking {
        val from = chat.messages.size
        withTimeout(150_000) { graph.thoughty.send(event); graph.thoughty.state.first { it.phase != Phase.THINKING } }
        chat.messages.drop(from).forEach { m -> println("LIVE ${m.role}: ${m.text.take(500).replace("\n", " | ")} ${m.calls.map { it.name + it.arguments }}") }
        chat.openCards.forEach { c -> println("LIVE CARD ${c.id}: ${c.question ?: c.change?.let { "${it.kind} in ${it.notebook}: ${it.after.replace("\n", " | ")}" }}") }
        assertEquals(Phase.READY, chat.phase, chat.error)
    }

    @Test
    fun `a real model plans, reads, and turns speech into notes`() {
        val model = System.getProperty("live.agent").orEmpty()
        assumeTrue(model.isNotEmpty())
        graph.settings.update { it.copy(thoughty = ThoughtySettings(model = model)) }
        graph.secrets[Secrets.MODEL] = "proxy-injected"
        val start = "* Bills\n** TODO Pay water bill\nDEADLINE: ${stamp(today.minusDays(4))}\n* Garden\n** TODO Prune the roses\n"
        File(temp.root, "home.org").writeText(start)
        runBlocking { graph.notes.reload() }

        say(ChatEvent.Said("What is late?"))
        assertTrue("water" in chat.messages.last().text.lowercase())
        say(ChatEvent.Said("Add a task to buy green paint tomorrow at 10. Put it under Garden in my home notebook."))
        val card = chat.openCards.first { it.change != null }
        assertEquals(start, file(), "Thoughty changed a note before approval")
        runBlocking { graph.thoughty.send(ChatEvent.Approve(card.id)) }
        assertTrue("paint" in file().lowercase() && today.plusDays(1).toString() in file(), file())
        chat.openCards.forEach { c -> runBlocking { graph.thoughty.send(ChatEvent.Reject(c.id)) } }
        say(Thoughty.voice("um remember to call the vet on Friday and also I had an idea to grow tomatoes next to the roses"))
        assertTrue(chat.openCards.count { it.change != null } >= 1)
        val friday = (1L..7).map { today.plusDays(it) }.first { it.dayOfWeek == java.time.DayOfWeek.FRIDAY }
        assertTrue(chat.openCards.any { friday.toString() in it.change?.after.orEmpty() }, "The model used another day for Friday")
    }
}
