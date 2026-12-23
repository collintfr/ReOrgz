package com.collintfr.reorgz

import android.content.Context
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.collintfr.reorgz.alarm.RingService
import com.collintfr.reorgz.core.AlarmEvent
import com.collintfr.reorgz.core.Proof
import com.collintfr.reorgz.data.AppSettings
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Checks what only a real Android can show. scripts/phone_test.sh runs each test in order. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val graph get() = context.app.graph
    private val folder = File(Environment.getExternalStorageDirectory(), "org-test")

    private fun until(about: String, seconds: Int, check: () -> Boolean) {
        repeat(seconds * 4) { if (check()) return; Thread.sleep(250) }
        throw AssertionError(about)
    }

    private fun setAlarm(title: String, minutes: Long): LocalDateTime {
        val at = LocalDateTime.now().plusMinutes(minutes).withSecond(0).withNano(0)
        val day = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
        folder.mkdirs()
        File(folder, "home.org").writeText("* TODO $title :alarm:\nDEADLINE: <${at.toLocalDate()} $day %02d:%02d>\n".format(at.hour, at.minute))
        graph.settings.update { AppSettings(folder = folder.path, ready = true) }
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
        assertEquals(true, File(folder, "home.org").readText().startsWith("* DONE First alarm"))
    }

    @Test
    fun setAnAlarmForAfterTheRestart() { setAlarm("Second alarm", 5) }
}
