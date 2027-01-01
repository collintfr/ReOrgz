package com.collintfr.reorgz

import com.collintfr.reorgz.agent.LinkData
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.agent.LinkProblem
import com.collintfr.reorgz.agent.Speech
import com.collintfr.reorgz.agent.Thoughty
import com.collintfr.reorgz.alarm.Alarms
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.sync.Calendars
import com.collintfr.reorgz.sync.Git
import com.collintfr.reorgz.sync.Merging
import com.collintfr.reorgz.sync.SyncData
import com.collintfr.reorgz.sync.Syncer
import com.collintfr.reorgz.sync.Syncthing
import com.collintfr.reorgz.sync.WebDav
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.serializer
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Builds the parts that every device has, and connects them. */
abstract class Graph(val device: Device) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    abstract val alarms: Alarms
    protected inline fun <reified T> store(name: String, start: T) = Store(File(device.home, name), serializer<T>(), start)
    val settings = store("settings.json", AppSettings())
    val secrets = Secrets(File(device.home, "secrets.json"), device.box)
    private var opened: Pair<String, Folder?> = "" to null
    val folder: Folder?
        @Synchronized get() {
            val address = settings.value.folder
            if (opened.first != address) opened = address to device.openFolder(address)
            return opened.second
        }
    val notes = Notes { folder }
    val actions = NoteActions(notes, settings) { LocalDateTime.now() }

    protected val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build()
    val syncData = store("sync.json", SyncData())
    val merging = Merging(syncData, File(device.home, "bases"))
    val webDav = WebDav(http, { settings.value.webDav }, { secrets[Secrets.WEBDAV] }, notes, syncData, merging)
    val syncthing = Syncthing(http, { settings.value.syncthing }, { secrets[Secrets.SYNCTHING] }, { folder?.path }, notes, syncData, merging)
    val git = Git(
        { settings.value.git }, { secrets[Secrets.GIT_TOKEN] }, { secrets[Secrets.GIT_KEY] }, File(device.home, "git"), File(device.home, "home"),
        notes, syncData, merging,
    ) { host, print -> settings.update { it.copy(git = it.git.copy(knownHosts = it.git.knownHosts + (host to print))) } }
    val calendars = Calendars(http, notes)
    // The calendars come first, so that the other services send the new events. After that,
    // Syncthing's conflict files merge first, so the other services send the merged text.
    val syncer = Syncer(syncData, listOf(calendars, syncthing, webDav, git), device::isOnline, System::currentTimeMillis, Random::nextDouble, device::onSync, device::retrySync)

    val speech = Speech(http)
    val thoughty = Thoughty(http, settings, secrets, store("thoughty.json", LinkData()), notes, syncer, syncData, scope, ::about, ::contacts, git::forget, ::onNews)
    private val diskChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var watching: AutoCloseable? = null

    /** What the server must know about the device that rings. It is null on a device that doesn't ring. */
    protected abstract fun about(): Phone?
    /** The contacts that the user has on this device, or null if this device never shares any. */
    protected abstract fun contacts(): List<PhoneContact>?
    /** The server has something new. */
    protected abstract fun onNews()

    /** What went wrong between the app and the server, and what to do next. */
    fun explain(e: LinkFailure): String = when (e.problem) {
        LinkProblem.ADDRESS -> device.text(R.string.server_bad_address)
        LinkProblem.TOKEN -> device.text(R.string.server_bad_token)
        LinkProblem.OFFLINE -> device.text(R.string.server_offline)
        LinkProblem.OTHER -> device.text(R.string.server_problem) + "\n" + e.detail
    }

    /** Follows the folder, also when the user picks another one. */
    @OptIn(FlowPreview::class)
    protected fun followFolder() {
        scope.launch {
            diskChanges.debounce(1500).collect {
                notes.reload()
                if (settings.value.syncthing.on) runCatching { syncthing.mergeConflictFiles() }
            }
        }
        scope.launch { settings.flow.map { it.folder }.distinctUntilChanged().drop(1).collect { notes.reload(); watch() } }
        watch()
    }

    /** Uses a new folder. Sync starts fresh, so that a different folder never looks like deleted notebooks. */
    suspend fun useFolder(address: String) = syncer.pause {
        val before = folder?.path?.path ?: settings.value.folder
        val after = device.openFolder(address)?.path?.path ?: address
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
