package com.collintfr.reorgz.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.MainActivity
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDateTime

/** A QR code or barcode that can stop an alarm. */
@Serializable
data class SavedCode(val name: String, val value: String)

/** An item that the camera knows by the words on its label. */
@Serializable
data class SavedItem(val name: String, val words: List<String>)

/** A task to mark done, or a ring to skip if [skip] gives its time. */
@Serializable
data class Finish(val ref: SavedEntryRef, val at: Moment, val skip: Moment? = null)

/** Everything an alarm needs. It lives in storage that opens before you unlock the phone. */
@Serializable
data class AlarmData(
    val state: SavedAlarmState, val codes: List<SavedCode> = emptyList(), val items: List<SavedItem> = emptyList(),
    val nagMinutes: Int = 10, val waysOut: SavedWaysOut = defaultWaysOut(), val finish: List<Finish> = emptyList(),
)

/** Carries out what the Rust code decides, and asks Android to wake the app at the right time. */
class AlarmEngine(private val context: Context, private val clock: () -> LocalDateTime = { LocalDateTime.now() }) {
    private val store = Store(File(context.createDeviceProtectedStorageContext().filesDir, "alarms.json"), AlarmData.serializer(), AlarmData(newAlarmState(clock())))
    val flow get() = store.flow
    val data: AlarmData get() = store.value
    private val manager = context.getSystemService(AlarmManager::class.java)

    @Synchronized
    fun send(event: AlarmEvent) {
        val (next, effects) = stepAlarms(data.state, event, clock(), data.nagMinutes, data.waysOut)
        store.update { it.copy(state = next) }
        effects.forEach { effect ->
            when (effect) {
                is AlarmEffect.StartRinging -> RingService.start(context)
                AlarmEffect.StopRinging -> RingService.stop(context)
                is AlarmEffect.GoQuiet -> RingService.quiet(context, effect.v1)
                is AlarmEffect.Notify -> Notifications.show(context, effect.v1)
                is AlarmEffect.ShowMissed -> Notifications.missed(context, effect.v1)
                is AlarmEffect.Remove -> Notifications.remove(context, effect.v1)
                is AlarmEffect.Soon -> Notifications.soon(context, effect.v1)
                is AlarmEffect.RemoveSoon -> Notifications.remove(context, soonKey(effect.v1))
            }
        }
        arm()
    }

    /** Makes a new plan after notes or settings change. */
    @Synchronized
    fun plan(notebooks: List<Notebook>, settings: ReminderSettings) {
        store.update { it.copy(nagMinutes = settings.nagMinutes, waysOut = settings.waysOut) }
        send(alarmChange(notebooks, data.state, settings))
    }

    fun isLocked(ring: Ring) = lockedRings(data.state, clock()).any { it.at == ring.at && it.key() == ring.key() }

    /** Skips one ring now, before its note says so. Returns false if the ring is locked. */
    @Synchronized
    fun skip(ring: Ring): Boolean {
        if (isLocked(ring)) return false
        send(AlarmEvent.Skip(ring))
        return true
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
        val (alarm, notice) = nextWakes(data.state)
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
        context, code, Intent(context, WakeReceiver::class.java).setAction(WakeReceiver.WAKE), Notifications.LATEST,
    )

    fun saveCode(code: SavedCode) { store.update { d -> d.copy(codes = d.codes.filter { !it.name.equals(code.name, true) } + code) } }
    fun saveItem(item: SavedItem) { store.update { d -> d.copy(items = d.items.filter { !it.name.equals(item.name, true) } + item) } }
    fun deleteCode(name: String) { store.update { d -> d.copy(codes = d.codes.filter { it.name != name }) } }
    fun deleteItem(name: String) { store.update { d -> d.copy(items = d.items.filter { it.name != name }) } }

    /** Remembers to mark a task done. Notes may not open until the user unlocks the phone. */
    fun finishLater(ref: EntryRef, skip: LocalDateTime? = null) { store.update { it.copy(finish = it.finish + Finish(ref, clock(), skip)) } }
    fun takeFinished(): List<Finish> { val list = data.finish; store.update { it.copy(finish = emptyList()) }; return list }
}

/** Names one ring, so each early notification is about that ring only. */
fun soonKey(ring: Ring) = "soon ${ring.at} ${ring.key()}"
