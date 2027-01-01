package com.collintfr.reorgz.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.collintfr.reorgz.HomeServer
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.Place
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class QuietDesktop : Surroundings {
    override val isDark = false
    override var onPress: (String) -> Unit = {}
    val shown = ConcurrentHashMap<String, String>()
    override fun show(chat: String, title: String, text: String, open: String, isQuiet: Boolean) { shown[chat] = "$title: $text" }
    override fun hide(chat: String) { shown.remove(chat) }
}

/** Runs the whole desktop app with the real server. Only the model and the phone are stand-ins. */
@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class, ExperimentalComposeUiApi::class)
class DesktopScenario {
    @get:Rule val temp = TemporaryFolder()
    @get:Rule val screen = createComposeRule()
    private val desktop = QuietDesktop()
    private val tomorrow = LocalDate.now().plusDays(1).let { "$it ${it.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}" }
    private lateinit var graph: DesktopGraph
    private lateinit var desk: Desk
    private var run by mutableStateOf<Pair<DesktopGraph, Store<SavedDesk>>?>(null)
    private val notes by lazy { File(temp.root, "org") }

    private fun note(name: String) = File(notes, name).takeIf { it.exists() }?.readText().orEmpty()
    private fun until(about: String, seconds: Int = 15, check: () -> Boolean) = try { screen.waitUntil(seconds * 1000L) { check() } } catch (e: Throwable) {
        picture("desktop-failure")
        throw AssertionError("$about. Notes: ${note("home.org")}", e)
    }
    private fun sees(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    private fun see(text: String) = until("Can't see \"$text\"") { sees(text) }
    private fun SemanticsNodeInteraction.tap() { runCatching { performScrollTo() }; performClick(); screen.waitForIdle() }
    private fun tap(text: String, last: Boolean = false) { until("Can't find \"$text\"") { screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }; screen.onAllNodesWithText(text).let { if (last) it.onLast() else it.onFirst() }.tap() }
    private fun edit() = screen.onAllNodesWithContentDescription("Edit").onFirst().tap()
    private fun field(text: String) = screen.onAllNodes(hasSetTextAction() and hasText(text, substring = true)).also { until("Can't find the field \"$text\"") { it.fetchSemanticsNodes().isNotEmpty() } }.onFirst()
    /** Drags the first thing with the one text onto the first with the other. */
    private fun drag(what: String, to: String) {
        until("Can't find \"$what\"") { sees(what) }
        val (from, end) = listOf(what, to).map { screen.onAllNodesWithText(it).onFirst() }
        val way = end.fetchSemanticsNode().boundsInRoot.center - from.fetchSemanticsNode().boundsInRoot.center
        from.performMouseInput {
            moveTo(center)
            press()
            for (i in 1..5) moveTo(center + way * (i / 5f))
            release()
        }
        screen.waitForIdle()
    }

    private fun press(key: Key, shift: Boolean = false) { screen.runOnIdle { assertTrue(desk.onKey(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = true, isShiftPressed = shift))) }; screen.waitForIdle() }

    private fun picture(name: String) {
        val folder = System.getProperty("screenshots").orEmpty().ifEmpty { return }
        screen.waitForIdle()
        File(folder).mkdirs()
        ImageIO.write(screen.onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(folder, "$name.png"))
    }

    private fun open() {
        val device = DesktopDevice(File(temp.root, "data"), desktop)
        graph = DesktopGraph(device).also { it.start() }
        screen.runOnIdle { run = graph to Store(File(device.home, "window.json"), SavedDesk.serializer(), SavedDesk()) }
        screen.waitForIdle()
    }

    /** Closes the window as Main does. */
    private fun close() {
        screen.waitForIdle()
        var isSaved = false
        desk.current.run { isSaved = desk.saveAll(); desk.keep() }
        until("The app can't save") { isSaved }
        runBlocking { graph.finish() }
        screen.runOnIdle { run = null }
        screen.waitForIdle()
        graph.scope.cancel()
    }

    private fun HomeServer.ask(method: String, body: String = ""): String {
        val request = HttpRequest.newBuilder(URI("${pairing.url}/v1/phone")).header("Authorization", "Bearer $token").header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body)).build()
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()).also { assertEquals(200, it.statusCode(), it.body()) }.body()
    }

    @Test
    fun `you connect to your server, work on your notes with Thoughty, and come back later`() = HomeServer(temp.newFolder("server")).use { home ->
        home.makeRepo()
        home.elsewhere("home.org") { "* TODO Pay rent\nThe number is in the lease.\n* Garden\n** Plan the beds\nTomatoes go next to the wall.\n* TODO Wake up :alarm:\nSCHEDULED: <$tomorrow 07:00 +1d>\n" }
        home.start()
        // The phone has told the server how it rings.
        home.ask("PUT", """{"codes":["Kitchen"],"items":[],"zone":"${java.time.ZoneId.systemDefault()}"}""")
        val phone = home.ask("GET")

        // You set it up: a folder, and the line from your server. That also brings your notes.
        screen.setContent {
            run?.let { (graph, saved) -> key(graph) {
                val scope = rememberCoroutineScope()
                desk = androidx.compose.runtime.remember { Desk(graph, scope, saved) }
                LaunchedEffect(Unit) { graph.listen() }
                DeskView(desk)
            } }
        }
        open()
        field("/org").performTextReplacement(notes.path)
        tap("Use this folder")
        see("0 org files")
        tap("Next")
        field("Line from your server").performTextInput("reorgz:${home.pairing.url}#${home.token}")
        tap("Connect")
        see("Connected to your server")
        until("The notes didn't come") { "Pay rent" in note("home.org") }
        tap("Next")
        tap("Start using ReOrgz")
        see("Notebooks")
        until("The phone's codes didn't come") { graph.alarms.flow.value.codes.map { it.name } == listOf("Kitchen") }
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(File(temp.root, "data/secrets.json").toPath())))

        // You find a note by its name, and it opens. Another note opens in its own tab.
        press(Key.K)
        field("Find a note, page or chat").performTextInput("plan be")
        see("Plan the beds")
        tap("Plan the beds")
        see("Tomatoes go next to the wall.")
        press(Key.T)
        press(Key.K)
        field("Find a note, page or chat").performTextInput("rent")
        tap("Pay rent")
        assertEquals(listOf("Plan the beds", "Pay rent"), desk.tabs.all.map { (desk.ui(it).here as Place.Note).ref.title })

        // You change its text while another device changes the same note. Both changes stay.
        edit()
        field("The number is in the lease.").performTextReplacement("The number is in the lease.\nAsk Sam too.")
        home.elsewhere("home.org") { it.replace("* TODO Pay rent\n", "* TODO Pay rent\nCall the bank first.\n") }
        screen.runOnIdle { desk.current.sync() }
        until("The other change didn't come") { "Call the bank first." in note("home.org") }
        // You go to another tab, and your words stay there until you save them.
        press(Key.Tab)
        press(Key.Tab, shift = true)
        field("Ask Sam too.")
        tap("Save note")
        until("The repository misses a change", 25) { home.shared("home.org").let { "Call the bank first." in it && "Ask Sam too." in it } }

        // Thoughty answers while you look at something else, so the computer tells you. A press of A approves its card.
        press(Key.J)
        home.says("", """{"index":0,"id":"c","type":"function","function":{"name":"create_entry","arguments":${JsonPrimitive("""{"notebook":"home.org","title":"Buy seeds","state":"TODO"}""")}}}""")
        home.says("Here is a task.")
        screen.runOnIdle { desk.side.act(Act.Say("Plan my garden", emptyList())) }
        until("No notification") { desktop.shown.values.any { "1" in it } }
        val chat = desktop.shown.keys.single()
        screen.runOnIdle { desk.openChat(chat) }
        see("Buy seeds")
        until("The notification stays") { desktop.shown.isEmpty() }
        picture("desktop")
        screen.runOnIdle { assertTrue(desk.onLetter('a')) }
        until("The task isn't in the notes", 20) { "* TODO Buy seeds" in note("home.org") }

        // You drag the task under a heading in the left bar, and then onto Thoughty to ask about it.
        screen.onAllNodesWithContentDescription("Show its notes").onFirst().tap()
        drag("Buy seeds", "Garden")
        until("The task isn't under the heading") { "** TODO Buy seeds" in note("home.org") }
        drag("Buy seeds", "Ask Thoughty")
        until("The question isn't about the task") { desk.side.about.single().let { it is About.Note && it.v1.path == listOf("Garden", "Buy seeds") } }

        // You skip tomorrow's alarm. The phone reads that from the note.
        screen.onAllNodesWithText("Alarms").onFirst().performClick()
        tap("Wake up")
        tap("Skip next ring")
        until("The note doesn't say so") { ":ALARM_SKIP: ${tomorrow.take(10)}T07:00" in note("home.org") }
        picture("desktop-alarms")

        // You close the window while you still type. Nothing gets lost, and the same tabs come back.
        press(Key.Tab)
        until("The first note isn't open") { sees("Tomatoes go next to the wall.") }
        edit()
        field("Tomatoes go next").performTextReplacement("Tomatoes go next to the shed.")
        close()
        assertTrue("next to the shed." in home.shared("home.org"))
        assertEquals(note("home.org"), home.shared("home.org"))
        open()
        see("Tomatoes go next to the shed.")
        assertEquals(2, desk.tabs.all.size)
        // The server still knows only what the phone said about itself.
        assertEquals(phone, home.ask("GET"))
        close()
    }
}
