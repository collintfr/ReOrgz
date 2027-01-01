package com.collintfr.reorgz

import android.app.NotificationManager
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.Place
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals
import java.io.File
import kotlin.test.assertTrue

class ThoughtyScenarios : Scenario() {
    private val start = "* One\n* TODO Call :phone:\nDEADLINE: ${stamp(today)}\nAsk about the car.\nBring the keys.\n"
    private val state get() = graph.thoughty.state

    private fun call(id: String, name: String, arguments: String, i: Int = 0) = """{"index":$i,"id":"$id","type":"function","function":{"name":"$name","arguments":${JsonPrimitive(arguments)}}}"""
    private fun add(id: String, i: Int, title: String) = call(id, "create_entry", """{"notebook":"home.org","title":"$title","state":"TODO"}""", i)
    private fun say(text: String) { type("Ask Thoughty", text); tapIcon("Send") }
    private fun showsHand() = screen.onAllNodesWithContentDescription("Needs you", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun notices() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.map { shadowOf(it).contentText?.toString() }

    /** Starts the user's server, and opens the app with a connection to it. */
    private fun atHome(notes: String = start, isConnected: Boolean = true, hasMail: Boolean = false, test: HomeServer.() -> Unit) = HomeServer(temp.newFolder(".server")).use { home ->
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        file("home.org", notes)
        home.hasMail = hasMail
        home.start(graph)
        if (isConnected) runBlocking { graph.thoughty.connect(home.pairing) }
        open()
        screen.runOnIdle { ui.root(Place.Thoughty) }
        home.test()
    }

    @Test
    fun `you connect the app to your server, and see why when it doesn't work`() = atHome(isConnected = false) {
        val task = ScheduledTask(id = "t1", name = "Morning plan", prompt = "Plan my day", at = "${today.plusDays(1)} 07:00 ++1d", days = emptySet(), on = true, made = today.atStartOfDay(), last = null)
        graph.settings.update { it.copy(git = com.collintfr.reorgz.data.GitSettings(), tasks = listOf(task), thoughty = defaultThoughty().copy(hiddenNotebooks = listOf("diary.org"))) }
        see("Connect the app to it first")
        tap("Set up Thoughty")
        see("hiddenNotebooks = [\"diary.org\"]")
        type("Address", pairing.url)
        type("Token or password", "wrong")
        tap("Connect")
        see("The server refused the token")
        picture("server-problem")
        retype("wrong", token)
        tap("Connect")
        see("Connected to your server")
        picture("server-connected")
        until("Pairing didn't turn on Git") { graph.settings.value.git.let { it.on && it.url == repo.path && it.branch == "main" } }
        assertTrue(!sees("Turn on Git sync") && File(repo.parentFile, "keys").readText().startsWith("ecdsa-sha2-nistp256 "))

        // You change how Thoughty works, and the server keeps it. The model's settings stay as they are.
        tap("Change how Thoughty works")
        until("The message covers the button") { !sees("Connected to your server") }
        tap("home")
        tapIcon("More")
        tap("Save settings")
        until("The server didn't save the settings") { state.settings?.let { it.hiddenNotebooks == listOf("home.org") && it.reviewEveryDays == 1 && it.model == "test" } == true }
        // A change that you make before the app hears back stays.
        tap("home")
        until("The app still saves") { screen.onAllNodes(hasText("Save settings") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(state.nextReview != null)
        picture("thoughty-work")
        until("The message covers the button") { !sees("Settings saved") }
        tap("Save settings")
        until("The notebook is still hidden") { state.settings?.hiddenNotebooks?.isEmpty() == true }
        until("The old task isn't on the server") { state.tasks.singleOrNull()?.name == "Morning plan" && graph.settings.value.tasks.isEmpty() }

        // The chat stays readable while the server is away, and a message that didn't arrive goes back into the box.
        screen.runOnIdle { ui.root(Place.Thoughty) }
        says("Hello from home.")
        say("Hi")
        see("Hello from home.")
        stop()
        see("ReOrgz can't reach your server")
        say("Are you there?")
        until("The message is gone") { screen.onAllNodes(hasSetTextAction() and hasText("Are you there?")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(state.chat.messages.none { it.text == "Are you there?" })
        picture("server-offline")
        run()
        until("The app didn't connect again") { !sees("ReOrgz can't reach your server") }
        says("Yes.")
        tapIcon("Send")
        see("Yes.")

        screen.runOnIdle { ui.root(Place.ThoughtySetup) }
        tap("Disconnect")
        tap("Disconnect", last = true)
        see("Scan the server's code")
        assertTrue(graph.secrets[Secrets.SERVER].isEmpty() && state.tasks.isEmpty())
    }

    @Test
    fun `your server sorts your email, and you check its drafts and notes`() = atHome(hasMail = true) {
        // First comes the folder, and then what to do. Nothing happens before you approve it.
        says("""{"folder":"Classes/History"}""")
        says("""{"why":"The professor asks for Friday.","reply":"Yes, on Friday.","task":{"notebook":"home.org","title":"Hand in the essay"}}""")
        screen.runOnIdle { ui.root(Place.Services) }
        see("me@school.example")
        // Proton Mail Bridge starts, and then gets the old email.
        see("Proton Mail is starting on your server")
        proton(0.42)
        see("Getting your email: 42%, about 3 minutes left")
        see("Open Thunderbird")
        picture("email-getting")
        proton(1.0)
        see("Your server has all your email")
        scrollTo("Sign out")
        tap("Sign out")
        see("Sign out of me@proton.example?")
        tap("Cancel")
        scrollTo("Check email now")
        tap("Check email now")
        until("No email chat") { state.chats.any { it.kind == ChatKind.MAIL && it.waiting == 1 } }
        see("Last check:")
        picture("email-setup")
        graph.timers.tell()
        assertTrue(notices().any { it == "Prof. Kim: Essay" }, "${notices()}")

        screen.runOnIdle { ui.root(Place.Thoughty) }
        tapIcon("Past chats")
        see("Needs you")
        picture("chat-needs-you")
        screen.onNodeWithText("Email, 1 to decide").performClick()
        listOf("Move to Classes/History", "Mark as read", "Reply: Yes, on Friday.", "Task: Hand in the essay").forEach { see(it) }
        // The chat shows what the server did.
        scrollTo("Looked for new email")
        tap("Details")
        listOf("The professor asks for Friday.", "Can you hand in the essay on Friday?").forEach { see(it) }
        tap("Reply: Yes, on Friday.")
        picture("email-draft")
        retype("Yes, on Friday.", "Yes, I hand it in on Friday.")
        // The draft can't be saved at first. The task is done already, and the card keeps the rest.
        savesDrafts = false
        tap("Approve")
        see("The mailbox is full")
        until("The task isn't in the notes") { "Hand in the essay" in file("home.org") }
        until("The card still has the task") { !sees("Task: Hand in the essay") && sees("Mark as read") }
        savesDrafts = true
        tap("Approve")
        see("Approved: Essay")
        until("The server did nothing") { drafts.size == 2 && state.chat.openCards.isEmpty() }
        assertTrue("Yes, I hand it in on Friday." in drafts.first() && "\"folder\":\"Classes/History\"" in drafts.last(), "$drafts")

        // You ask Thoughty to file the email. Your mailbox changes only after you approve it.
        val id = state.chat.messages.firstNotNullOf { Regex("\\[(m[0-9a-f]{8})]").find(it.text) }.groupValues[1]
        says("", call("f", "find_mail", """{"from_date":"${today.minusDays(7)}","to_date":"$today"}"""))
        says("", call("c", "change_mail", """{"emails":["$id"],"read":true,"folder":"Classes/History"}"""))
        says("Here it is.")
        say("File the email from Prof. Kim")
        listOf("Essay", "Move to Classes/History", "Mark as read").forEach { see(it) }
        picture("email-move")
        assertEquals(2, drafts.size)
        tap("Approve")
        see("Approved: Move 1 email to Classes/History")
        until("The email stays") { drafts.size == 3 }

        // The people that you write to are your contacts. You make a note about one, and ask Thoughty about them.
        tapIcon("Past chats")
        tap("Contacts")
        see("Ben")
        picture("contacts")
        // You let your server know the people in your phone too. Your server forgets them when you turn that off.
        shadowOf(context as android.app.Application).grantPermissions(android.Manifest.permission.READ_CONTACTS)
        org.robolectric.Robolectric.buildContentProvider(PhoneBook::class.java).create(android.provider.ContactsContract.AUTHORITY)
        screen.onNode(isToggleable()).performClick()
        see("Kai")
        picture("contacts-phone")
        screen.onNode(isToggleable()).performClick()
        until("Kai is still there") { !sees("Kai") && sees("Ben") }
        type("Search contacts", "kim")
        until("The search found too much") { !sees("Ben") }
        tap("Prof. Kim")
        listOf("kim@school.example", "Recent email").forEach { see(it) }
        screen.onNode(isToggleable()).performClick()
        until("The switch stays off") { runBlocking { graph.thoughty.findContacts("kim") }.single().tells }
        tap("Make a note")
        until("No note about the contact") { ":EMAIL: kim@school.example" in file("contacts.org") }
        until("The note doesn't open") { ui.here is Place.Note }
        screen.runOnIdle { ui.back() }
        see("Prof. Kim · contacts")
        see("Essay")
        picture("contact")
        tapIcon("Ask Thoughty")
        see("About: Prof. Kim")
    }

    @Test
    fun `you change your mind in a chat, start another one, and come back to the first`() {
        graph.alarms.saveCode(com.collintfr.reorgz.alarm.SavedCode("Kitchen", "123"))
        atHome {
            says("", call("r", "read_notebook", """{"notebook":"home.org"}"""))
            says("Here is a **weekday** alarm:\n- It rings at 7\n- You scan a code", call("a", "create_entry", """{"notebook":"home.org","title":"Wake up","scheduled":"$today 07:00 ++1d","reminder":"alarm","remind_days":"mon tue wed thu fri","alarm_stop":"code:Kitchen"}"""))
            says("Approve it to set the alarm.")
            say("Wake me at 7")
            see("Approve it to set the alarm.")
            picture("chat-alarm")
            listOf("Read home.org", "Adds an alarm.", "Only on Mon, Tue, Wed, Thu, Fri. Scan the code \"Kitchen\" to stop it.").forEach { scrollTo(it); see(it) }

            // A new message cancels the card, and Thoughty hears about it.
            says("No alarm then.")
            say("Never mind")
            see("Canceled: Wake up")
            see("No alarm then.")
            repeat(3) { heard() }
            assertTrue("these are canceled: suggestion 1" in heard())
            assertEquals(start, file())
            tap("Never mind")
            tap("Save to inbox")
            until("The message isn't in the inbox") { "* Never mind" in file("inbox.org") }

            tapIcon("New chat")
            see("What can I do for you?")
            picture("chat-empty")
            says("Hi again.")
            say("Hello")
            see("Hi again.")
            tapIcon("Past chats")
            see("Today")
            // You give the first chat a better name.
            // The test can't open a dialog with a text field, so it sends the new name itself.
            runBlocking { graph.thoughty.act(Act.RenameChat(state.chats.single { it.title == "Wake me at 7" }.id, "Weekday alarm")) }
            see("Weekday alarm")
            picture("chat-list")
            tap("Weekday alarm")
            until("The first chat isn't open") { chatTitle(state.chat) == "Weekday alarm" && state.chats.size == 2 }
            see("Canceled: Wake up")

            // The first chat goes on, and "Try again" asks the same thing once more.
            says("Still nothing to do.")
            tapIcon("Try again")
            see("Still nothing to do.")
            assertTrue(!sees("No alarm then."))

            // While Thoughty writes a long answer, the end of the chat goes down until the screen is full, and never jumps back.
            saysSlowly((1..150).joinToString(" ") { "word$it" })
            say("Tell me more")
            val thinking = { screen.onAllNodesWithText("Thoughty is thinking…").fetchSemanticsNodes().map { it.boundsInRoot.bottom } }
            until("Thoughty doesn't think") { thinking().isNotEmpty() }
            screen.waitForIdle()
            picture("chat-thinking")
            screen.mainClock.autoAdvance = false
            val ends = mutableListOf<Float>()
            for (i in 1..1500) {
                Thread.sleep(4)
                screen.mainClock.advanceTimeByFrame()
                val at = thinking()
                if (at.isEmpty()) break
                ends += at
            }
            screen.mainClock.autoAdvance = true
            assertTrue(ends.size > 50, "Only ${ends.size} frames")
            assertEquals(ends.sorted(), ends, "The chat jumps")
            until("The answer isn't there") { sees("word150") }
        }
    }

    @Test
    fun `Thoughty schedules a task that you approve, and the phone tells you what came of it`() = atHome("* TODO Call Ana\n") {
        says("", call("s", "schedule_task", """{"name":"Morning plan","prompt":"Plan my day","at":"${today.plusDays(1)} 07:00 ++1d"}"""))
        says("Here it is.")
        say("Plan my day each morning")
        see("New scheduled task")
        see("Here it is.")
        // The chat on the screen sends no notification. Once you leave it, a new need does, and it goes when you decide.
        assertTrue(notices().none { it == "1 suggestion waits for you." }, "${notices()}")
        until("No raised hand") { showsHand() }
        picture("task-card")
        assertTrue(state.tasks.isEmpty())
        tap("Approve")
        until("The task isn't saved") { state.tasks.singleOrNull()?.name == "Morning plan" }
        repeat(2) { heard() }
        screen.runOnIdle { ui.root(Place.Agenda) }
        until("The chat is still open") { screen.waitForIdle(); graph.thoughty.watching == null }
        says("", add("n", 0, "Buy milk"))
        says("Look at the card.")
        runBlocking { graph.thoughty.act(Act.Say("I need milk", emptyList())) }
        until("No notification: ${notices()}") { "1 suggestion waits for you." in notices() }
        until("No raised hand") { showsHand() }
        runBlocking { graph.thoughty.act(Act.Reject(state.chat.openCards.single().id, "")) }
        until("The notification stays") { "1 suggestion waits for you." !in notices() && !showsHand() }
        repeat(2) { heard() }
        screen.runOnIdle { ui.root(Place.Thoughty) }

        tapIcon("Past chats")
        tap("Scheduled tasks")
        see("Every day at")
        picture("tasks")
        tap("Morning plan")
        picture("task-sheet", sheet = true)
        tap("Weekdays")
        retype("Plan my day", "Plan my day well")
        tap("Save")
        until("The task didn't change") { state.tasks.single().let { it.days.size == 5 && it.prompt == "Plan my day well" } }

        // It runs on its own, away from the open chat, and it can leave a reminder for later.
        val open = state.chat
        says("", call("r", "send_reminder", """{"text":"Pack your bag","at":"${today.plusDays(1)} 17:30"}"""))
        says("Call Ana first.")
        runBlocking { graph.thoughty.act(Act.RunTask(state.tasks.single().id)) }
        until("The phone didn't say that the task is done: ${notices()}") { "Call Ana first." in notices() }
        assertEquals(open.messages, state.chat.messages)
        assertTrue("Plan my day well" in heard())
        assertEquals(1, notices().count { it == "Call Ana first." })
        screen.runOnIdle { ui.root(Place.Thoughty) }
        tapIcon("Past chats")
        listOf("Scheduled", "Pack your bag").forEach { see(it) }
        picture("chat-list-sections")
        val chat = state.chats.single { it.kind == ChatKind.TASK }
        screen.runOnIdle { ui.act(Act.OpenChat(chat.id)) }
        see("Call Ana first.")

        // The phone gives the reminder on time, even if the server is off.
        stop()
        repeat(2) { graph.timers.tick(today.plusDays(1).atTime(17, 31)) }
        assertEquals(1, notices().count { it == "Pack your bag" })
    }

    @Test
    fun `you decide on one card at a time, leave out a line, take one decision back, and Thoughty hears why you reject one`() = atHome {
        val changed = """{"id":${JsonPrimitive(EntryRef("home.org", listOf("Call"), 0).handle())},"title":"Call Ana","deadline":"${today.plusDays(2)} 10:00","body":"Ask about the trip.\nBring the keys.","tags":["family"]}"""
        says("Here are four tasks.", add("a", 0, "Buy paint"), add("b", 1, "Sell car"), call("c", "update_entry", changed, 2), add("d", 3, "Buy a boat"))
        says("Pick the ones you like.")
        repeat(3) { says("Fine.") }
        // An edit from just before the message reaches Thoughty too.
        runBlocking { graph.notes.edit("home.org") { it.doc.replace(0, it.doc.entry(0).withState("TODO")) } }
        val edited = file()
        say("Plan my week")
        until("The suggestions didn't arrive: ${state.chat}") { state.chat.let { it.openCards.size == 4 && it.phase == Phase.READY } }
        assertEquals(edited, git("show", "main:home.org"))
        assertEquals(edited, file(), "Thoughty changed a note before you approved it")
        picture("thoughty-cards")

        val car = state.chat.openCards.first { "Sell car" in it.change!!.after }.id
        runBlocking { graph.thoughty.act(Act.Reject(car, "I need the car")) }
        until("Thoughty didn't answer") { state.chat.phase == Phase.READY && model.requestCount >= 3 }
        repeat(2) { heard() }
        assertTrue("I need the car" in heard())
        see("2 of 4")
        tap("Approve")
        see("Approved: Buy paint")
        see("3 of 4")
        tap("Undo")
        see("2 of 4")
        assertEquals(edited, file(), "You took it back before the server heard about it")
        tap("Approve")
        screen.onAllNodesWithText("Tags: ", substring = true).onFirst().performClick()
        tap("Leave out")
        see("You left this out")
        picture("thoughty-batch")
        tap("Approve")
        see("4 of 4")
        tap("Reject")
        until("The approved tasks aren't in the file") { "Buy paint" in file() && "Call Ana" in file() }
        assertTrue("Sell car" !in file() && "Buy a boat" !in file() && "family" !in file())
        assertTrue(":phone:" in file(), "The line you left out changed the note: ${file()}")
        assertTrue(file().startsWith("* TODO One\n"))
        assertEquals(file(), git("show", "main:home.org"))
        until("A card is still open") { state.chat.openCards.isEmpty() }

        // A question takes one of its answers, or your own words.
        fun ask(id: String) = says("", call(id, "ask_user", """{"question":"Which trip do you mean?","choices":["Lisbon in May","Oslo in June"]}"""))
        until("Thoughty isn't ready") { state.chat.phase == Phase.READY }
        model.dispatcher = mockwebserver3.QueueDispatcher()
        ask("q1")
        ask("q2")
        says("Two questions.")
        say("Plan my trip")
        // An answer during Thoughty's turn starts no new one, so wait for its end. Then each answer gets its own reply.
        until("Thoughty still writes") { state.chat.phase == Phase.READY && state.chat.openCards.size == 2 && state.chat.messages.last().text == "Two questions." }
        says("Oslo it is.")
        tap("Oslo in June")
        until("The answer isn't there") { state.chat.messages.any { "Oslo in June" in it.text } && state.chat.openCards.size == 1 }
        see("Oslo it is.")
        until("Thoughty still writes") { state.chat.phase == Phase.READY }
        says("And Rome.")
        type("Other: type your answer", "Rome in July")
        tapIcon("Send answer")
        see("And Rome.")
        until("Your own words did not arrive") { state.chat.messages.any { "Rome in July" in it.text } && state.chat.openCards.isEmpty() }

        // You ask about a note. Thoughty gets it in a new chat, and suggests a notebook with its first notes.
        screen.runOnIdle { ui.root(Place.Outline("home.org")) }
        screen.onAllNodesWithText("Buy paint").onFirst().performTouchInput { longClick() }
        tapIcon("Ask Thoughty")
        see("About: Buy paint")
        until("No new chat") { state.chat.messages.isEmpty() }
        picture("thoughty-about")
        while (model.takeRequest(0, java.util.concurrent.TimeUnit.SECONDS) != null) Unit
        says("", call("nb", "create_notebook", """{"name":"Paint job","entries":["* TODO Measure the walls","Colors"]}"""))
        says("Here is a notebook for it.")
        say("Make a plan for this")
        see("New notebook with 2 notes")
        assertTrue("about this entry" in heard())
        see("About: Buy paint")
        tap("Approve")
        until("The new notebook isn't there") { "* TODO Measure the walls\n* Colors" in file("Paint job.org") }
        assertEquals(file("Paint job.org"), git("show", "main:Paint job.org"))
    }
}

/** The phone's own contacts, with one person in them. */
class PhoneBook : android.content.ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: android.net.Uri, columns: Array<String>?, where: String?, values: Array<String>?, order: String?) = android.database.MatrixCursor(columns).apply {
        addRow(arrayOf<Any>(1L, "Kai", values!![0], "kai@home.example"))
        addRow(arrayOf<Any>(1L, "Kai", values[1], "+1 555 0199"))
    }
    override fun getType(uri: android.net.Uri) = null
    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?) = null
    override fun delete(uri: android.net.Uri, where: String?, values: Array<String>?) = 0
    override fun update(uri: android.net.Uri, new: android.content.ContentValues?, where: String?, values: Array<String>?) = 0
}
