package com.collintfr.reorgz

import com.collintfr.reorgz.core.thoughty.with
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.UserManager
import androidx.core.net.toUri
import androidx.work.Configuration
import com.collintfr.reorgz.agent.Answer
import com.collintfr.reorgz.agent.ChatFiles
import com.collintfr.reorgz.agent.ModelClient
import com.collintfr.reorgz.agent.ModelProblem
import com.collintfr.reorgz.agent.ThoughtyRunner
import com.collintfr.reorgz.alarm.AlarmEngine
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.Trigger
import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.core.thoughty.Setup
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.Folder
import com.collintfr.reorgz.data.NoteActions
import com.collintfr.reorgz.data.PickedFolder
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.PhoneBox
import com.collintfr.reorgz.data.Secrets
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.sync.Git
import com.collintfr.reorgz.sync.Merging
import com.collintfr.reorgz.sync.SyncData
import com.collintfr.reorgz.sync.Syncer
import com.collintfr.reorgz.sync.Syncthing
import com.collintfr.reorgz.sync.WebDav
import com.collintfr.reorgz.update.UpdateData
import com.collintfr.reorgz.update.UpdateWorker
import com.collintfr.reorgz.update.Updater
import com.collintfr.reorgz.widget.Widgets
import com.collintfr.reorgz.work.SyncWorker
import com.collintfr.reorgz.work.Timers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random

val Context.app: ReOrgzApp get() = applicationContext as ReOrgzApp

class ReOrgzApp : Application(), Configuration.Provider {
    /** Starts background work when the app first needs it. An alarm can open the app before the phone unlocks. */
    override val workManagerConfiguration = Configuration.Builder().build()

    /** Works before the first unlock. */
    val alarms by lazy { AlarmEngine(this) }
    private var made: Graph? = null

    /** Opens the user's notes and settings. Works only after the first unlock. */
    val graph: Graph
        @Synchronized get() = made ?: Graph(this, box).also { made = it; it.start() }

    inline fun <T> whenUnlocked(block: (Graph) -> T): T? =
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

/** Builds every part of the app and connects them. */
class Graph(private val app: ReOrgzApp, box: Box) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val alarms get() = app.alarms
    val settings = Store(File(app.filesDir, "settings.json"), AppSettings.serializer(), AppSettings())
    val secrets = Secrets(File(app.filesDir, "secrets.json"), box)
    private var opened: Pair<String, Folder?> = "" to null
    val folder: Folder?
        @Synchronized get() {
            val address = settings.value.folder
            if (opened.first != address) opened = address to ReOrgzApp.openFolder(app, address)
            return opened.second
        }
    val notes = Notes { folder }
    val actions = NoteActions(notes, settings) { LocalDateTime.now() }

    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    val syncData = Store(File(app.filesDir, "sync.json"), SyncData.serializer(), SyncData())
    val merging = Merging(syncData, File(app.filesDir, "bases"))
    val webDav = WebDav(http, { settings.value.webDav }, { secrets[Secrets.WEBDAV] }, notes, syncData, merging)
    val syncthing = Syncthing(http, { settings.value.syncthing }, { secrets[Secrets.SYNCTHING] }, { folder?.path }, notes, syncData, merging)
    val git = Git(
        { settings.value.git }, { secrets[Secrets.GIT_TOKEN] }, { secrets[Secrets.GIT_KEY] }, File(app.filesDir, "git"), File(app.filesDir, "home"),
        notes, syncData, merging,
    ) { host, print -> settings.update { it.copy(git = it.git.copy(knownHosts = it.git.knownHosts + (host to print))) } }
    // Syncthing's conflict files merge first, so the other services send the merged text.
    val syncer = Syncer(
        syncData, listOf(syncthing, webDav, git), ::isOnline, System::currentTimeMillis, Random::nextDouble,
        { service, notice, detail -> Notifications.sync(app, service, notice, detail) }, { SyncWorker.retry(app, it) },
    )

    val updater = Updater(http, Store(File(app.filesDir, "update.json"), UpdateData.serializer(), UpdateData()), File(app.cacheDir, "update.apk"), app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty())
    val client = ModelClient(http)
    val thoughty = ThoughtyRunner(
        ChatFiles(File(app.filesDir, "chats")), { Setup(alarms.flow.value.codes.map { it.name }, alarms.flow.value.items.map { it.name }, settings.value.reminders, settings.value.tasks) },
        Store(File(app.filesDir, "chat.json"), Chat.serializer(), Chat()), notes, client, scope, { settings.value.thoughty }, { secrets[Secrets.MODEL] },
        { LocalDateTime.now() }, { timers.remind(it) }, { change -> settings.update { it.copy(tasks = it.tasks.with(change)) }; timers.arm() }, ::explain,
    )
    val timers = Timers(app, this)
    private val diskChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var watching: AutoCloseable? = null

    fun isOnline(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    fun explain(bad: Answer.Bad): String = app.getString(
        when (bad.problem) {
            ModelProblem.ADDRESS -> R.string.model_bad_address
            ModelProblem.KEY -> if (secrets.has(Secrets.MODEL)) R.string.model_bad_key else R.string.model_needs_key
            ModelProblem.MODEL -> R.string.model_missing
            ModelProblem.BUSY -> R.string.model_busy
            ModelProblem.OFFLINE -> R.string.model_offline
            ModelProblem.NO_LIST -> R.string.model_no_list
            ModelProblem.OTHER -> R.string.model_problem
        }
    ) + if (bad.detail.isBlank() || bad.detail.toLongOrNull() != null) "" else "\n" + bad.detail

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
        scope.launch {
            diskChanges.debounce(1500).collect {
                notes.reload()
                if (settings.value.syncthing.on) runCatching { syncthing.mergeConflictFiles() }
            }
        }
        scope.launch { settings.flow.map { it.folder }.distinctUntilChanged().drop(1).collect { notes.reload(); watch() } }
        app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { if (syncData.value.health.values.any { it.failures > 0 }) scope.launch { syncer.run(Trigger.NETWORK_BACK) } }
        })
        SyncWorker.schedule(app, settings.value.syncMinutes)
        UpdateWorker.schedule(app, settings.value.checkUpdates)
        timers.arm()
        watch()
    }

    /** Marks tasks done that the user finished on the alarm screen. */
    suspend fun applyFinished() = alarms.takeFinished().forEach { actions.finish(it.ref, it.at) }

    /** Uses a new folder. Sync starts fresh, so that a different folder never looks like deleted notebooks. */
    suspend fun useFolder(address: String) = syncer.pause {
        val before = folder?.path?.path ?: settings.value.folder
        val after = ReOrgzApp.openFolder(app, address)?.path?.path ?: address
        if (before != after) {
            git.forget()
            merging.clearBases()
            syncData.update { SyncData() }
        }
        settings.update { it.copy(folder = address) }
        notes.reload()
        notes.seen()
    }

    /** Notices when Syncthing or another app changes a file. */
    @Synchronized
    private fun watch() {
        watching?.close()
        watching = folder?.watch { diskChanges.tryEmit(Unit) }
    }
}
