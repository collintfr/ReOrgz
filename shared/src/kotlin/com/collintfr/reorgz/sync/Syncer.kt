package com.collintfr.reorgz.sync

import com.collintfr.reorgz.R
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.net.ProtocolException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException

enum class Service(val label: Int) { WEBDAV(R.string.webdav), GIT(R.string.git), SYNCTHING(R.string.syncthing), CALENDARS(R.string.calendars) }

/** Two edits that overlap. The user decides, and until then neither side changes. */
@Serializable
data class PendingConflict(val key: String, val service: Service, val notebook: String, val base: String?, val theirs: String)

@Serializable
data class SyncData(
    val health: Map<Service, SavedHealth> = emptyMap(),
    /** WebDAV: the last version of each file that the phone and server shared. */
    val shared: Map<String, SavedShared> = emptyMap(),
    val conflicts: List<PendingConflict> = emptyList(),
    /** The version from the other side that the user already dealt with. */
    val settled: Map<String, String> = emptyMap(),
    /** A sync wanted to delete many files and waits for the user. */
    val deletesWaiting: Int = 0,
    val deletesFrom: Service? = null,
    val deletesAllowed: Boolean = false,
    val syncthing: SyncthingStatus? = null,
) {
    fun deletesDone(by: Service) = if (deletesFrom == null || deletesFrom == by) copy(deletesWaiting = 0, deletesFrom = null) else this
}

@Serializable
data class SyncthingStatus(val state: String, val percent: Int, val devices: Int, val folderFound: Boolean)

class SyncFailure(val kind: Failure, message: String, val retryAfter: Long? = null) : IOException(message)

fun noFolder() = SyncFailure(Failure.SETUP, "ReOrgz can't open your notebooks folder.")

/** Stops a sync that looks like a mistake until the user allows it. */
fun Store<SyncData>.checkDeletes(by: Service, count: Int, what: String, isOdd: Boolean) {
    if (isOdd && !value.deletesAllowed) {
        update { it.copy(deletesWaiting = count, deletesFrom = by) }
        throw SyncFailure(Failure.SETUP, "Sync would delete $count $what. Open Sync to check this.")
    }
    update { it.deletesDone(by) }
}

interface SyncService {
    val service: Service
    val isOn: Boolean
    val needsNetwork: Boolean
    /** False if there is nothing to do yet. [last] is the time of the last success. */
    fun isDue(trigger: Trigger, last: Long?, now: Long) = true
    /** Throws if something goes wrong. */
    suspend fun sync()
}

/** Merges two versions of a notebook, or saves a conflict for the user. */
class Merging(private val data: Store<SyncData>, private val bases: File) {
    /** Returns the merged text, or null if the user must decide first. */
    fun merge(service: Service, key: String, notebook: String, base: String?, mine: String, theirs: String): String? {
        // Both sides wrote the same calendar, and the next refresh writes it again. So there is nothing to merge.
        val isCalendar = calendarLink(Notebook(notebook, Document.parse(mine))) != null
        val done = if (mine == theirs || isCalendar || data.value.settled[key] == hash(theirs)) mine
        else merge(base, mine, theirs).let { if (it.conflicts.isEmpty()) it.text else null }
        data.update { d ->
            val others = d.conflicts.filter { it.key != key }
            d.copy(conflicts = if (done != null) others else others + PendingConflict(key, service, notebook, base, theirs))
        }
        return done
    }

    /** Uses the user's choices. Returns false if some choices are still open. */
    suspend fun settle(notes: Notes, conflict: PendingConflict, choices: Map<String, Keep>): Boolean = notes.access {
        val mine = text(conflict.notebook).orEmpty()
        val result = merge(conflict.base, mine, conflict.theirs, choices)
        if (result.conflicts.isNotEmpty()) return@access false
        write(conflict.notebook, result.text)
        data.update { d -> d.copy(conflicts = d.conflicts.filter { it.key != conflict.key }, settled = d.settled + (conflict.key to hash(conflict.theirs))) }
        true
    } ?: false

    private fun file(name: String) = File(bases, hash(name))
    fun base(name: String): String? = file(name).takeIf { it.exists() }?.readText()
    fun saveBase(name: String, text: String?) { if (text == null) file(name).delete() else file(name).writeSafely(text.toByteArray()) }
    fun clearBases() { bases.deleteRecursively() }
}

/** Runs the sync services, waits longer after each failure and decides when to tell the user. */
class Syncer(
    private val data: Store<SyncData>, private val services: List<SyncService>,
    private val online: () -> Boolean, private val clock: () -> Long, private val random: () -> Double,
    private val onNotice: (Service, Notice, String) -> Unit, private val onNextTry: (Long?) -> Unit,
) {
    private val lock = Mutex()
    private val active = MutableStateFlow<Service?>(null)
    val running: StateFlow<Service?> get() = active
    val anyOn: Boolean get() = services.any { it.isOn }

    /** Runs [block] while no sync runs. */
    suspend fun <T> pause(block: suspend () -> T): T = lock.withLock { block() }

    suspend fun run(trigger: Trigger, only: Service? = null) = lock.withLock {
        for (s in services) {
            if (!s.isOn || only != null && s.service != only) continue
            val health = data.value.health[s.service] ?: newHealth()
            // With no connection there is nothing to try, so this doesn't count as a failure.
            if (!health.mayRun(trigger, clock()) || !s.isDue(trigger, health.lastSuccess, clock()) || s.needsNetwork && !online()) continue
            active.value = s.service
            val outcome = try {
                s.sync()
                Outcome.Success
            } catch (e: CancellationException) {
                active.value = null
                throw e
            } catch (e: Exception) {
                explain(e)
            }
            active.value = null
            val next = health.after(outcome, clock(), random())
            data.update { it.copy(health = it.health + (s.service to next)) }
            onNotice(s.service, next.notice(clock()), next.detail)
            // The user's approval counts once, for the service that asked.
            if (data.value.deletesWaiting == 0) data.update { it.copy(deletesAllowed = false) }
        }
        onNextTry(services.filter { it.isOn }.mapNotNull { data.value.health[it.service] }.filter { it.failures > 0 && it.lastFailure != Failure.SIGN_IN && it.lastFailure != Failure.SETUP }.minOfOrNull { it.nextTry })
    }

    companion object {
        fun explain(e: Throwable): Outcome.Failed {
            val chain = generateSequence(e) { it.cause }.take(8).toList()
            chain.filterIsInstance<SyncFailure>().firstOrNull()?.let { return Outcome.Failed(it.kind, it.message.orEmpty(), it.retryAfter) }
            val text = chain.mapNotNull { it.message }.lastOrNull() ?: e.javaClass.simpleName
            return when {
                chain.any { it is CertificateException } || e is SSLException && "timed out" !in text -> Outcome.Failed(Failure.SETUP, text, null)
                e is ProtocolException -> Outcome.Failed(Failure.SERVER, text, null)
                chain.any { it is IOException } -> Outcome.Failed(Failure.UNREACHABLE, text, null)
                else -> Outcome.Failed(Failure.SETUP, text, null)
            }
        }
    }
}
