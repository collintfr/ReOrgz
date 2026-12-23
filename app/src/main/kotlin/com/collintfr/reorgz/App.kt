package com.collintfr.reorgz

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Environment
import android.os.FileObserver
import android.os.UserManager
import androidx.work.Configuration
import com.collintfr.reorgz.agent.Answer
import com.collintfr.reorgz.agent.ModelClient
import com.collintfr.reorgz.agent.ModelProblem
import com.collintfr.reorgz.agent.ThoughtyRunner
import com.collintfr.reorgz.alarm.AlarmEngine
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.Trigger
import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.NoteActions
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
        var canUseFiles: () -> Boolean = { Environment.isExternalStorageManager() }
    }
}

/** Builds every part of the app and connects them. */
class Graph(private val app: ReOrgzApp, box: Box) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val alarms get() = app.alarms
    val settings = Store(File(app.filesDir, "settings.json"), AppSettings.serializer(), AppSettings())
    val secrets = Secrets(File(app.filesDir, "secrets.json"), box)
    /** Without access, the folder looks empty. Sync must not take that as deleted notebooks. */
    val folder: File? get() = settings.value.folder.takeIf { it.isNotEmpty() && ReOrgzApp.canUseFiles() }?.let(::File)
    val notes = Notes { folder }
    val actions = NoteActions(notes, settings) { LocalDateTime.now() }

    private val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    val syncData = Store(File(app.filesDir, "sync.json"), SyncData.serializer(), SyncData())
    val merging = Merging(syncData, File(app.filesDir, "bases"))
    val webDav = WebDav(http, { settings.value.webDav }, { secrets[Secrets.WEBDAV] }, notes, syncData, merging)
    val syncthing = Syncthing(http, { settings.value.syncthing }, { secrets[Secrets.SYNCTHING] }, { folder }, notes, syncData, merging)
    val git = Git(
        { settings.value.git }, { secrets[Secrets.GIT_TOKEN] }, { secrets[Secrets.GIT_KEY] }, { folder }, File(app.filesDir, "git"), File(app.filesDir, "home"),
        notes, merging,
    ) { host, print -> settings.update { it.copy(git = it.git.copy(knownHosts = it.git.knownHosts + (host to print))) } }
    // Syncthing's conflict files merge first, so the other services send the merged text.
    val syncer = Syncer(
        syncData, listOf(syncthing, webDav, git), ::isOnline, System::currentTimeMillis, Random::nextDouble,
        { service, notice, detail -> Notifications.sync(app, service, notice, detail) }, { SyncWorker.retry(app, it) },
    )

    val client = ModelClient(http)
    val thoughty = ThoughtyRunner(
        Store(File(app.filesDir, "chat.json"), Chat.serializer(), Chat()), notes, client, scope, { settings.value.thoughty }, { secrets[Secrets.MODEL] },
        { LocalDateTime.now() }, { timers.remind(it) }, ::explain,
    )
    val timers = Timers(app, this)
    private val diskChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var observers = emptyList<FileObserver>()

    fun isOnline(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    private fun explain(bad: Answer.Bad): String = app.getString(
        when (bad.problem) {
            ModelProblem.ADDRESS -> R.string.model_bad_address
            ModelProblem.KEY -> R.string.model_bad_key
            ModelProblem.MODEL -> R.string.model_missing
            ModelProblem.BUSY -> R.string.model_busy
            ModelProblem.OFFLINE -> R.string.model_offline
            ModelProblem.OTHER -> R.string.model_problem
        }
    ) + if (bad.detail.isBlank() || bad.detail.toLongOrNull() != null) "" else "\n" + bad.detail

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            notes.reload()
            applyFinished()
            combine(notes.notebooks, settings.flow.map { it.reminders }.distinctUntilChanged()) { n, r -> n to r }.collect { (books, reminders) ->
                if (notes.loaded.value) alarms.plan(books, reminders)
            }
        }
        scope.launch { notes.notebooks.drop(1).debounce(500).collect { Widgets.update(app); watch() } }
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
        timers.arm()
        watch()
    }

    /** Marks tasks done that the user finished on the alarm screen. */
    suspend fun applyFinished() = alarms.takeFinished().forEach { actions.finish(it.ref, it.at) }

    /** Notices when Syncthing or another app changes a file. */
    @Synchronized
    private fun watch() {
        observers.forEach { it.stopWatching() }
        val root = folder?.takeIf { it.isDirectory } ?: return
        val folders = root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isDirectory }.take(200)
        val mask = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE or FileObserver.CREATE
        observers = folders.map { dir ->
            object : FileObserver(dir, mask) {
                override fun onEvent(event: Int, path: String?) { if (path?.startsWith(".") != true) diskChanges.tryEmit(Unit) }
            }.also { it.startWatching() }
        }.toList()
    }
}
