package com.collintfr.reorgz.work

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.app
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Keeps the connection to the user's server while the app is closed, so that news comes right away. */
class LiveService : Service() {
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(Notifications.LIVE_ID, Notifications.live(this), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE)
        val graph = app.whenUnlocked { it }
        if (graph == null || !graph.settings.value.staysConnected) { stopSelf(); return START_NOT_STICKY }
        if (work?.isActive != true) work = graph.scope.launch {
            graph.thoughty.isOpen.collectLatest { isOpen ->
                // This ends only if the address or the token is wrong, and the user must change that.
                while (!isOpen) { graph.thoughty.follow(rests = true); delay(HOUR) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        work?.cancel()
        super.onDestroy()
    }

    companion object {
        private const val HOUR = 3_600_000L

        fun turn(context: Context, on: Boolean) {
            val intent = Intent(context, LiveService::class.java)
            if (!on) { context.stopService(intent); return }
            // Android refuses this at some times in the background. The next start of the app tries again.
            try { context.startForegroundService(intent) } catch (e: IllegalStateException) { Log.i("ReOrgz", "Can't stay connected now", e) }
        }
    }
}
