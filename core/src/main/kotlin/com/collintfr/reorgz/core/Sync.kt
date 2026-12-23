package com.collintfr.reorgz.core

import kotlinx.serialization.Serializable
import kotlin.math.min
import kotlin.math.pow

enum class Failure {
    /** The phone has no connection, or the server can't be reached. */
    UNREACHABLE,
    /** The server answers with an error. */
    SERVER,
    /** The name, password or key is wrong. Trying again won't help. */
    SIGN_IN,
    /** A setting is wrong, such as a missing folder. */
    SETUP,
}

sealed interface Outcome {
    data object Success : Outcome
    data class Failed(val kind: Failure, val detail: String = "", val retryAfterSeconds: Long? = null) : Outcome
}

enum class Trigger { YOU, EDIT, TIMER, NETWORK_BACK }

enum class Notice { NONE, SIGN_IN, LONG_FAILURE }

/** What the app remembers about one sync service. Times are in milliseconds. */
@Serializable
data class Health(
    val failures: Int = 0, val failingSince: Long? = null, val nextTry: Long = 0, val lastSuccess: Long? = null,
    val lastFailure: Failure? = null, val detail: String = "",
) {
    /** Records a result. [jitter] is a random value from 0 to 1, so that devices don't all retry at once. */
    fun after(outcome: Outcome, now: Long, jitter: Double): Health = when (outcome) {
        Outcome.Success -> Health(lastSuccess = now)
        is Outcome.Failed -> {
            val count = failures + 1
            val wait = if (outcome.kind == Failure.SIGN_IN || outcome.kind == Failure.SETUP) LONGEST_WAIT else {
                val full = min(LONGEST_WAIT.toDouble(), FIRST_WAIT * 2.0.pow(min(count - 1, 30)))
                (full * (0.5 + jitter.coerceIn(0.0, 1.0) / 2)).toLong()
            }
            val asked = (outcome.retryAfterSeconds ?: 0).coerceIn(0, LONGEST_WAIT / 1000) * 1000
            val since = failingSince ?: now
            // Try once more after an hour, so that the notice comes on time and only if sync still fails.
            val check = (since + NOTICE_AFTER).takeIf { it > now && wait < LONGEST_WAIT } ?: Long.MAX_VALUE
            copy(
                failures = count, failingSince = since, nextTry = maxOf(minOf(now + wait, check), now + asked),
                lastFailure = outcome.kind, detail = outcome.detail,
            )
        }
    }

    fun mayRun(trigger: Trigger, now: Long): Boolean = when (trigger) {
        Trigger.YOU -> true
        Trigger.NETWORK_BACK -> lastFailure != Failure.SIGN_IN && lastFailure != Failure.SETUP
        else -> now >= nextTry
    }

    /** The one notification to show, if any. */
    fun notice(now: Long): Notice = when {
        failingSince == null -> Notice.NONE
        lastFailure == Failure.SIGN_IN || lastFailure == Failure.SETUP -> Notice.SIGN_IN
        now - failingSince >= NOTICE_AFTER -> Notice.LONG_FAILURE
        else -> Notice.NONE
    }

    companion object {
        const val FIRST_WAIT = 30_000L
        const val LONGEST_WAIT = 6 * 3_600_000L
        const val NOTICE_AFTER = 3_600_000L
    }
}

/** The version of a file that this phone and the server last shared. */
@Serializable
data class Shared(val hash: String, val revision: String)

enum class FileAction { NOTHING, UPLOAD, CREATE, DOWNLOAD, MERGE, DELETE_THERE, DELETE_HERE, FORGET }

object SyncPlan {
    /** Decides what to do with one file. Null means the file isn't there. */
    fun decide(shared: Shared?, here: String?, there: String?): FileAction {
        val changedHere = here != shared?.hash
        val changedThere = there != shared?.revision
        return when {
            here == null && there == null -> if (shared == null) FileAction.NOTHING else FileAction.FORGET
            here == null -> if (shared == null || changedThere) FileAction.DOWNLOAD else FileAction.DELETE_THERE
            there == null -> if (shared == null || changedHere) FileAction.CREATE else FileAction.DELETE_HERE
            shared == null -> FileAction.MERGE
            changedHere && changedThere -> FileAction.MERGE
            changedHere -> FileAction.UPLOAD
            changedThere -> FileAction.DOWNLOAD
            else -> FileAction.NOTHING
        }
    }

    /** True if a sync would remove so many files that something is probably wrong, such as an empty folder. */
    fun looksLikeMistake(actions: Collection<FileAction>): Boolean {
        val deletes = actions.count { it == FileAction.DELETE_HERE || it == FileAction.DELETE_THERE }
        return deletes >= 3 && deletes * 2 >= actions.size
    }

    private val CONFLICT = Regex("""^(.*)\.sync-conflict-\d{8}-\d{6}(?:-[A-Z0-9]+)?(\.[^./]+)$""")

    /** The notebook that a Syncthing conflict file belongs to. */
    fun conflictOf(name: String): String? = CONFLICT.find(name)?.let { it.groupValues[1] + it.groupValues[2] }
}
