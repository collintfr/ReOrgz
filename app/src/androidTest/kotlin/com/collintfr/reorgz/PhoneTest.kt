package com.collintfr.reorgz

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.view.accessibility.AccessibilityWindowInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiScrollable
import androidx.test.uiautomator.UiSelector
import androidx.test.uiautomator.Until
import com.collintfr.reorgz.client.calendarText
import com.collintfr.reorgz.alarm.RingService
import com.collintfr.reorgz.core.AlarmEvent
import com.collintfr.reorgz.data.PhoneBox
import com.collintfr.reorgz.data.title
import com.collintfr.reorgz.core.Proof
import com.collintfr.reorgz.core.findUpdate
import com.collintfr.reorgz.core.Act
import com.collintfr.reorgz.core.Failure
import com.collintfr.reorgz.core.Pairing
import com.collintfr.reorgz.core.Trigger
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.ui.MainActivity
import com.collintfr.reorgz.sync.DeviceTrust
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import java.util.regex.Pattern
import javax.crypto.Cipher
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks what only a real Android can show. scripts/phone_test.sh runs each test in order. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val phone = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val graph get() = context.app.graph

    private fun until(about: String, seconds: Int, check: () -> Boolean) {
        repeat(seconds * 4) { if (check()) return; Thread.sleep(250) }
        throw AssertionError(about)
    }

    /** Android's own screens write some buttons in capitals. */
    private fun tap(text: String, tries: Int = 3) {
        val by = By.text(Pattern.compile(Pattern.quote(text), Pattern.CASE_INSENSITIVE))
        if (phone.wait(Until.hasObject(by), 10_000) != true) runCatching { UiScrollable(UiSelector().scrollable(true)).scrollTextIntoView(text) }
        val found = phone.wait(Until.findObject(by), 10_000)
        if (found == null) {
            val screen = java.io.ByteArrayOutputStream().also(phone::dumpWindowHierarchy).toString()
            throw AssertionError("Can't find \"$text\" in: " + Regex("text=\"([^\"]+)\"").findAll(screen).joinToString(" | ") { it.groupValues[1] })
        }
        try {
            found.click()
        } catch (e: StaleObjectException) {
            // The screen drew itself again after we found the text, so nothing was tapped yet.
            if (tries == 1) throw e
            return tap(text, tries - 1)
        }
        phone.waitForIdle()
    }

    /** scripts/phone_test.sh creates Documents/org-test with one notebook. */
    @Test
    fun youPickAFolder() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        tap("Choose a folder")
        tap("Documents")
        // Android's picker sometimes opens a folder but still lists the one above it. Then go back and open it again.
        if (phone.wait(Until.hasObject(By.text("org-test")), 10_000) != true) { phone.pressBack(); tap("Documents") }
        tap("org-test")
        tap("Use this folder")
        tap("Allow")
        until("The notebook didn't open", 20) { graph.notes.notebooks.value.map { it.name } == listOf("home.org") }
        repeat(3) { tap("Next") }
        tap("Start using ReOrgz")
        assertTrue(phone.wait(Until.hasObject(By.text("Buy milk")), 10_000), "The task isn't in the agenda")
        runBlocking { graph.notes.edit("home.org") { it.doc.replace(0, it.doc.entry(0).withState("DONE")) } }
        // The script checks this file from outside the app.
        runBlocking { graph.notes.access { write("sub/made here.org", "* From the app\n") } }
    }

    /** scripts/phone_test.sh starts a stand-in for the user's server. The emulator reaches it at 10.0.2.2. */
    @Test
    fun yourServerAnswers() {
        runBlocking { graph.thoughty.connect(Pairing("http://10.0.2.2:8099", "a token")) }
        runBlocking { graph.thoughty.act(Act.Say("Which notebooks do I have?", emptyList())) }
        until("Thoughty didn't answer: ${graph.thoughty.state.chat}", 20) { graph.thoughty.state.chat.messages.lastOrNull()?.text == "You have one notebook." }
        pairingAlsoSyncsWithGit()
        // OpenSSL gets Android's own certificates, or it trusts nobody.
        assertTrue(calendarText("https://github.com/robots.txt", DeviceTrust()).isNotBlank(), "HTTPS doesn't work on Android")
        passwordsFromOlderVersionsStayReadable()
        theTextBoxSitsOnTheKeyboard()
        youSignInToEmail()
    }

    /** Android lacks some classes that the SSH library uses, so the fast tests can't show how a failure looks here. */
    private fun pairingAlsoSyncsWithGit() {
        fun health() = graph.syncData.value.health[Service.GIT]
        fun sync() = runBlocking { graph.syncer.run(Trigger.YOU, Service.GIT) }
        until("The notes didn't reach the server: ${health()}", 60) { health()?.lastSuccess != null }
        sync()
        assertEquals(null, health()?.lastFailure, "The second sync failed: ${health()?.detail}")
        // The server's identity is no longer the one that the app knows.
        graph.settings.update { it.copy(git = it.git.copy(knownHosts = it.git.knownHosts.mapValues { "another" })) }
        sync()
        assertEquals(Failure.SETUP, health()?.lastFailure, "The reason is lost: ${health()?.detail}")
        assertTrue("identity changed" in health()?.detail.orEmpty(), "The reason is lost: ${health()?.detail}")
        graph.settings.update { it.copy(git = it.git.copy(knownHosts = emptyMap())) }
        sync()
        assertEquals(null, health()?.lastFailure, "The sync failed after you forgot the server: ${health()?.detail}")
    }

    /** Version 1.17 and older locked passwords with this code, and with the same key. */
    private fun passwordsFromOlderVersionsStayReadable() {
        val box = PhoneBox()
        assertEquals("new", String(box.unlock(box.lock("new".toByteArray()))))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey("reorgz", null)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        assertEquals("old", String(box.unlock(cipher.iv + cipher.doFinal("old".toByteArray()))))
    }

    /** Only a phone has a real browser for the server's page. */
    private fun youSignInToEmail() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        phone.wait(Until.findObject(By.desc("Settings")), 10_000).click()
        tap("Services")
        // The button waits until the app reaches the server.
        until("The app can't reach the server: ${graph.thoughty.problem.value}", 30) { graph.thoughty.problem.value == null }
        tap("Add account")
        val title = phone.wait(Until.findObject(By.text("Sign in to Proton")), 30_000)
        // The page asks the server for the address after it shows the form.
        phone.wait(Until.hasObject(By.text("me@proton.example")), 10_000)
        val fields = phone.wait(Until.findObjects(By.clazz("android.widget.EditText")), 30_000).orEmpty()
        assertTrue(title != null && fields.size == 2, "The page didn't show the form: ${title != null}, ${fields.size}")
        // A page without a height still has its text, but you can't see it.
        assertTrue(fields.all { it.visibleBounds.height() > 40 } && fields[0].text == "me@proton.example", "The form is ${fields.map { it.visibleBounds }}")
        fields[1].text = "right"
        phone.findObject(By.clazz("android.widget.Button").text("Sign in")).click()
        assertTrue(phone.wait(Until.hasObject(By.text("Continue")), 15_000) == true, "The page didn't ask for a code")
        phone.findObject(By.clazz("android.widget.EditText")).text = "123456"
        tap("Continue")
        // The page closes by itself, and the list of accounts is back.
        assertTrue(phone.wait(Until.hasObject(By.text("Add account")), 15_000) == true, "The app stayed on the page")
    }

    /** The fast tests have no real keyboard, so only a phone can show a gap above it. */
    private fun theTextBoxSitsOnTheKeyboard() {
        phone.executeShellCommand("settings put secure show_ime_with_hard_keyboard 1")
        context.startActivity(Intent(context, MainActivity::class.java).putExtra(MainActivity.SCREEN, MainActivity.THOUGHTY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        tap("Ask Thoughty")
        val keyboard = Rect()
        until("The keyboard didn't open", 20) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.getBoundsInScreen(keyboard)
            keyboard.height() > 200
        }
        Thread.sleep(1500)
        val button = phone.findObject(By.desc("Send")).visibleBounds
        val gap = (keyboard.top - button.bottom) / context.resources.displayMetrics.density
        assertTrue(gap > -2 && gap < 40, "The keyboard starts at ${keyboard.top}, but the button ends at ${button.bottom}. The gap is $gap dp.")
        assertTrue(!phone.hasObject(By.text("Notebooks")), "The bar still shows while you type")
        phone.pressBack()
    }

    /** Installs the app over itself. Android then stops this test, so scripts/phone_test.sh checks the result. */
    @Test
    fun anUpdateInstalls() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        phone.wait(Until.hasObject(By.pkg(context.packageName)), 10_000)
        val release = """{"tag_name": "v99.0.0", "body": "* **sync:** faster ([abcdef1](https://example.com))", "assets": [{"name": "a.apk", "browser_download_url": "https://github.com/a.apk"}]}"""
        assertEquals("• sync: faster", findUpdate(release, "1.0.0")?.notes)
        runBlocking { graph.updater.install(context, java.io.File(context.applicationInfo.sourceDir)) }
        tap("Update")
        Thread.sleep(60_000)
        throw AssertionError("The app is still running. Step: ${graph.updater.step.value}")
    }

    private fun setAlarm(title: String, minutes: Long): LocalDateTime {
        val at = LocalDateTime.now().plusMinutes(minutes).withSecond(0).withNano(0)
        val day = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
        // A new start of the app must still be able to open the folder.
        val saved = runBlocking { graph.notes.access { write("alarm.org", "* TODO $title :alarm:\nDEADLINE: <${at.toLocalDate()} $day %02d:%02d>\n".format(at.hour, at.minute)); true } }
        assertEquals(true, saved, "ReOrgz can't open the folder")
        runBlocking { graph.notes.reload() }
        until("The alarm isn't planned", 20) { context.app.alarms.data.state.planned.any { it.ref.title == title } }
        return at
    }

    @Test
    fun anAlarmRingsAndStops() {
        val at = setAlarm("First alarm", 2)
        until("The alarm didn't ring", 180) { context.app.alarms.data.state.ringing != null && RingService.isRunning }
        assertTrue(LocalDateTime.now() < at.plusSeconds(20), "The alarm rang late")
        val ring = context.app.alarms.data.state.ringing!!
        context.app.alarms.send(AlarmEvent.Stop(Proof.Pressed))
        until("The alarm didn't stop", 10) { !RingService.isRunning }
        context.app.alarms.finishLater(ring.ref)
        runBlocking { graph.applyFinished() }
        val text = runBlocking { graph.notes.access { text("alarm.org") } }.orEmpty()
        assertTrue(text.startsWith("* DONE First alarm"), text)
    }

    @Test
    fun setAnAlarmForAfterTheRestart() { setAlarm("Second alarm", 3) }
}
