package com.collintfr.reorgz.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.collintfr.reorgz.core.AlarmEffect
import com.collintfr.reorgz.core.AlarmEvent
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.AlarmState
import com.collintfr.reorgz.core.Alarms
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Moment
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.ReminderSettings
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.core.onThisPhone
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.ui.MainActivity
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** A QR code or barcode that can stop an alarm. */
@Serializable
data class SavedCode(val name: String, val value: String)

/** An item that the camera knows by the words on its label. */
@Serializable
data class SavedItem(val name: String, val words: List<String>)

@Serializable
data class Finish(val ref: EntryRef, val at: Moment)

/** Everything an alarm needs. It lives in storage that opens before you unlock the phone. */
@Serializable
data class AlarmData(
    val state: AlarmState, val codes: List<SavedCode> = emptyList(), val items: List<SavedItem> = emptyList(),
    val nagMinutes: Int = 10, val finish: List<Finish> = emptyList(),
)

/** Carries out what [Alarms] decides, and asks Android to wake the app at the right time. */
class AlarmEngine(private val context: Context, private val clock: () -> LocalDateTime = { LocalDateTime.now() }) {
    private val store = Store(File(context.createDeviceProtectedStorageContext().filesDir, "alarms.json"), AlarmData.serializer(), AlarmData(AlarmState(clock())))
    val flow get() = store.flow
    val data: AlarmData get() = store.value
    private val manager = context.getSystemService(AlarmManager::class.java)

    @Synchronized
    fun send(event: AlarmEvent) {
        val (next, effects) = Alarms.step(data.state, event, clock(), data.nagMinutes)
        store.update { it.copy(state = next) }
        effects.forEach { effect ->
            when (effect) {
                is AlarmEffect.StartRinging -> RingService.start(context)
                AlarmEffect.StopRinging -> RingService.stop(context)
                is AlarmEffect.GoQuiet -> RingService.quiet(context, effect.seconds)
                is AlarmEffect.Notify -> Notifications.show(context, effect.ring)
                is AlarmEffect.ShowMissed -> Notifications.missed(context, effect.ring)
                is AlarmEffect.Remove -> Notifications.remove(context, effect.key)
            }
        }
        arm()
    }

    /** Makes a new plan after notes or settings change. */
    fun plan(notebooks: List<Notebook>, settings: ReminderSettings) {
        store.update { it.copy(nagMinutes = settings.nagMinutes) }
        send(AlarmEvent.Changed { after -> AlarmPlan.build(notebooks, after, settings) })
    }

    /** Runs when Android wakes the app for an alarm. */
    fun wake() {
        val wasRinging = data.state.ringing != null
        send(AlarmEvent.Tick)
        if (wasRinging) RingService.start(context)
    }

    /** After a restart or a clock change. Rings a moment later, because Android doesn't allow sound during a restart. */
    @Synchronized
    fun restart() {
        // If the clock went back, look at that time again.
        store.update { if (it.state.handled > clock()) it.copy(state = it.state.copy(handled = clock())) else it }
        arm()
    }

    @Synchronized
    fun arm() {
        val (alarm, notice) = Alarms.nextWake(data.state)
        val now = clock()
        val soon = now.plusSeconds(2)
        // An alarm that still rings survives a restart of the app.
        val ringAt = if (data.state.ringing != null && !RingService.isRunning) soon else alarm?.let { maxOf(it, soon) }
        val alarmIntent = pending(1)
        if (ringAt == null) manager.cancel(alarmIntent) else {
            val show = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(ringAt.millis(), show), alarmIntent)
        }
        val noticeIntent = pending(2)
        if (notice == null) manager.cancel(noticeIntent)
        else manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, maxOf(notice, soon).millis(), noticeIntent)
    }

    private fun pending(code: Int) = PendingIntent.getBroadcast(
        context, code, Intent(context, WakeReceiver::class.java).setAction(WakeReceiver.WAKE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun LocalDateTime.millis() = atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** How to stop the current alarm on this phone. */
    fun stopMethod(): StopMethod = data.state.ringing?.stop?.onThisPhone(data.codes.map { it.name }, data.items.map { it.name }) ?: StopMethod.Button

    fun saveCode(code: SavedCode) { store.update { d -> d.copy(codes = d.codes.filter { !it.name.equals(code.name, true) } + code) } }
    fun saveItem(item: SavedItem) { store.update { d -> d.copy(items = d.items.filter { !it.name.equals(item.name, true) } + item) } }
    fun deleteCode(name: String) { store.update { d -> d.copy(codes = d.codes.filter { it.name != name }) } }
    fun deleteItem(name: String) { store.update { d -> d.copy(items = d.items.filter { it.name != name }) } }

    /** Remembers to mark a task done. Notes may not open until the user unlocks the phone. */
    fun finishLater(ref: EntryRef) { store.update { it.copy(finish = it.finish + Finish(ref, clock())) } }
    fun takeFinished(): List<Finish> { val list = data.finish; store.update { it.copy(finish = emptyList()) }; return list }
}
