package com.collintfr.reorgz.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.collintfr.reorgz.app
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Runs [work] for a few seconds after the receiver is done. */
private fun BroadcastReceiver.inBackground(work: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.Default).launch { try { work() } finally { pending.finish() } }
}

/** Wakes the app for alarms, and after a restart, an update or a clock change. */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        when (intent.action) {
            WAKE -> app.alarms.wake()
            else -> { app.alarms.restart(); app.whenUnlocked { it.timers.arm() } }
        }
    }

    companion object { const val WAKE = "com.collintfr.reorgz.WAKE" }
}

/** Wakes the app for summaries, reminders, reviews and a new day. */
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = inBackground { context.app.whenUnlocked { it.timers.tick() } }
}

/** Handles the buttons on notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val key = intent.getStringExtra(KEY).orEmpty()
        val ref = intent.getStringExtra(REF)?.let { Store.json.decodeFromString(EntryRefJson, it) }
        when (intent.action) {
            STOP -> if (app.alarms.data.state.ringing?.stop == StopMethod.Button) app.alarms.send(AlarmEvent.Stop(Proof.Pressed))
            SNOOZE_RING -> app.alarms.send(AlarmEvent.Snooze)
            SEEN -> app.alarms.send(AlarmEvent.Seen(key))
            SNOOZE -> app.alarms.send(AlarmEvent.SnoozeNotification(key, 60))
            DONE, TOMORROW -> {
                app.alarms.send(AlarmEvent.Seen(key))
                if (ref != null) inBackground {
                    try {
                        app.whenUnlocked { if (intent.action == DONE) it.actions.finish(ref) else it.actions.moveToTomorrow(ref) }
                    } catch (e: LockedNotebook) {
                        // An event from a calendar has nothing to finish.
                        Log.i("ReOrgz", "Nothing to change", e)
                    }
                }
            }
        }
    }

    companion object {
        const val STOP = "stop"
        const val SNOOZE_RING = "snooze_ring"
        const val SEEN = "seen"
        const val SNOOZE = "snooze"
        const val DONE = "done"
        const val TOMORROW = "tomorrow"
        const val KEY = "key"
        const val REF = "ref"
    }
}
