package com.collintfr.reorgz

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.UserManager
import androidx.core.net.toUri
import androidx.work.Configuration
import com.collintfr.reorgz.alarm.AlarmEngine
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.update.UpdateData
import com.collintfr.reorgz.update.UpdateWorker
import com.collintfr.reorgz.update.Updater
import com.collintfr.reorgz.widget.Widgets
import com.collintfr.reorgz.work.LiveService
import com.collintfr.reorgz.work.SyncWorker
import com.collintfr.reorgz.work.Timers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

val Context.app: ReOrgzApp get() = applicationContext as ReOrgzApp

class ReOrgzApp : Application(), Configuration.Provider {
    /** Starts background work when the app first needs it. An alarm can open the app before the phone unlocks. */
    override val workManagerConfiguration = Configuration.Builder().build()

    /** Works before the first unlock. */
    val alarms by lazy { AlarmEngine(this) }
    val device = PhoneDevice(this)
    private var made: PhoneGraph? = null

    /** Opens the user's notes and settings. Works only after the first unlock. */
    val graph: PhoneGraph
        @Synchronized get() = made ?: PhoneGraph(this).also { made = it; it.start() }

    inline fun <T> whenUnlocked(block: (PhoneGraph) -> T): T? =
        if (getSystemService(UserManager::class.java).isUserUnlocked) block(graph) else null

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        whenUnlocked { }
    }

    companion object {
        /** Tests replace this, because they have no secure hardware. */
        var box: Box = PhoneBox()
        /** Opens a picked folder. Tests use a plain one. Returns null if the user must pick a folder. */
        var openFolder: (Context, String) -> Folder? = { context, address ->
            if (address.startsWith("content://")) PickedFolder(context, address.toUri(), File(context.filesDir, "saving")) else null
        }
    }
}

/** Builds the parts that only the phone has, and connects them to the rest. */
class PhoneGraph(val app: ReOrgzApp) : Graph(app.device) {
    override val alarms: AlarmEngine get() = app.alarms
    val updater = Updater(http, store("update.json", UpdateData()), File(app.cacheDir, "update.apk"), app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty())
    val timers = Timers(app, this)

    override fun about() = Phone(alarms.flow.value.codes.map { it.name }, alarms.flow.value.items.map { it.name }, settings.value.reminders, ZoneId.systemDefault().id)
    override fun contacts() = phoneContacts(app)
    override fun onNews() = timers.tell()

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            notes.reload()
            applyFinished()
            // Watch `loaded` too. It changes just after the notebooks, and no plan can start before it.
            combine(notes.notebooks, settings.flow.map { it.reminders }.distinctUntilChanged(), notes.loaded, ::Triple).collect { (books, reminders, isLoaded) ->
                if (isLoaded) alarms.plan(books, reminders)
            }
        }
        scope.launch { notes.notebooks.drop(1).debounce(500).collect { Widgets.update(app) } }
        scope.launch { settings.flow.map { it.copy(recentTags = emptyList()) }.distinctUntilChanged().drop(1).debounce(500).collect { Widgets.update(app); timers.arm() } }
        scope.launch { notes.edits.collect { SyncWorker.afterEdit(app) } }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { thoughty.onNetwork(); if (syncData.value.health.values.any { it.failures > 0 }) scope.launch { syncer.run(Trigger.NETWORK_BACK) } }
        })
        scope.launch { settings.flow.map { it.staysConnected && it.server.isNotBlank() }.distinctUntilChanged().collect { LiveService.turn(app, it) } }
        scope.launch { settings.flow.map { it.syncMinutes }.distinctUntilChanged().collect { SyncWorker.schedule(app, it) } }
        UpdateWorker.schedule(app, settings.value.checkUpdates)
        timers.arm()
        followFolder()
    }

    /** Marks tasks done that the user finished on the alarm screen or in a notification, and writes down the rings to skip. */
    suspend fun applyFinished() = alarms.takeFinished().forEach { try { if (it.skip != null) actions.skipRing(it.ref, it.skip) else actions.finish(it.ref, it.at) } catch (_: LockedNotebook) { } }
}
