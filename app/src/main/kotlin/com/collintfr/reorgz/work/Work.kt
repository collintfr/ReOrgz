package com.collintfr.reorgz.work

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.HAND
import androidx.work.NetworkType
import androidx.work.Constraints
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OutOfQuotaPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.collintfr.reorgz.PhoneGraph
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.alarm.TimerReceiver
import com.collintfr.reorgz.app
import com.collintfr.reorgz.widget.Widgets
import java.time.Duration
import java.time.LocalDateTime

/** Runs a worker again and again, or stops it if [every] is null. */
inline fun <reified W : CoroutineWorker> repeatWork(
    context: Context, name: String, every: Duration?, policy: ExistingPeriodicWorkPolicy, set: PeriodicWorkRequest.Builder.() -> Unit = {},
) {
    val work = WorkManager.getInstance(context)
    if (every == null) work.cancelUniqueWork(name) else work.enqueueUniquePeriodicWork(name, policy, PeriodicWorkRequestBuilder<W>(every).apply(set).build())
}

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trigger = Trigger.valueOf(inputData.getString(TRIGGER) ?: Trigger.TIMER.name)
        applicationContext.app.whenUnlocked { it.notes.reload(); it.syncer.run(trigger); if (trigger == Trigger.TIMER) LookWorker.look(it) }
        // The app's own waiting times apply, so Android never retries this.
        return Result.success()
    }

    companion object {
        private const val TRIGGER = "trigger"

        fun schedule(context: Context, minutes: Int) {
            val every = if (minutes <= 0) null else Duration.ofMinutes(minutes.coerceAtLeast(15).toLong())
            repeatWork<SyncWorker>(context, "sync", every, ExistingPeriodicWorkPolicy.UPDATE)
        }

        private fun once(context: Context, name: String, trigger: Trigger, delay: Long) = WorkManager.getInstance(context).enqueueUniqueWork(
            name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(Duration.ofMillis(delay)).setInputData(workDataOf(TRIGGER to trigger.name)).build(),
        )

        fun afterEdit(context: Context) { if (context.app.graph.syncer.anyOn) once(context, "sync-edit", Trigger.EDIT, 8_000) }
        fun retry(context: Context, at: Long?) { if (at != null) once(context, "sync-retry", Trigger.TIMER, (at - System.currentTimeMillis()).coerceAtLeast(1_000)) }
    }
}

/** Asks the user's server what is new, shortly after a scheduled task or a review starts there. */
class LookWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.app.whenUnlocked { look(it) }
        return Result.success()
    }

    companion object {
        suspend fun look(graph: PhoneGraph) {
            if (!graph.thoughty.isOn) return
            try { graph.thoughty.refresh() } catch (e: LinkFailure) { Log.i("ReOrgz", "Can't reach the server", e) }
            graph.timers.tell()
        }

        fun start(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "look", ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<LookWorker>().setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                    // A sleeping phone would otherwise put this off for hours.
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
            )
        }
    }
}

/** The morning summary, news from Thoughty and the start of a new day. */
class Timers(private val context: Context, private val graph: PhoneGraph) {
    private val settings get() = graph.settings.value
    private fun summaryAfter(last: LocalDateTime): LocalDateTime? = settings.reminders.summary?.let { time ->
        last.toLocalDate().atTime(time).let { if (it > last) it else it.plusDays(1) }
    }

    private var nextLook: LocalDateTime? = null

    /** Shows what Thoughty has for the user. It gives each thing once. */
    @Synchronized
    fun tell(now: LocalDateTime = LocalDateTime.now()) {
        val news = graph.thoughty.news(now)
        news?.reminders?.forEach { Notifications.thoughty(context, it.text, null, id = it.hashCode()) }
        news?.over?.forEach { Notifications.thoughtyDone(context, it) }
        news?.chats?.filter { it.id != graph.thoughty.watching }?.forEach { c ->
            val count = when (c.kind) { ChatKind.REVIEW -> R.plurals.review_ready; ChatKind.USER -> R.plurals.chat_ready; else -> null }
            val words = when {
                c.failed -> context.getString(if (c.kind == ChatKind.TASK) R.string.task_failed else R.string.chat_failed)
                count != null -> context.resources.getQuantityString(count, c.waiting, c.waiting)
                else -> c.words.ifEmpty { context.getString(R.string.task_done) }
            }
            Notifications.thoughty(context, words, c.id, id = Notifications.idOf(c.id), title = if (c.need.isEmpty()) c.title else "$HAND ${c.title}", isQuiet = c.id in news.quiet)
        }
        nextLook = news?.next
        arm(now)
    }

    @Synchronized
    fun arm(now: LocalDateTime = LocalDateTime.now()) {
        // Count from now when the user turns on the summary.
        val s = graph.settings.update { s -> s.copy(lastSummary = if (s.reminders.summary == null) null else s.lastSummary ?: now) }
        val next = listOfNotNull(
            s.lastSummary?.let(::summaryAfter), s.coming.minOfOrNull { it.at }, nextLook,
            now.toLocalDate().plusDays(1).atStartOfDay(),
        ).min()
        val intent = PendingIntent.getBroadcast(context, 3, Intent(context, TimerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val at = maxOf(next, now.plusSeconds(1)).millis()
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    fun tick(now: LocalDateTime = LocalDateTime.now()) {
        val s = settings
        val due = s.coming.filter { it.at <= now }
        due.forEach { Notifications.thoughty(context, it.text, null, id = it.hashCode()) }
        val summary = s.lastSummary?.let(::summaryAfter)?.takeIf { it <= now }
        if (summary != null) showSummary(now)
        graph.settings.update { it.copy(coming = it.coming - due.toSet(), lastSummary = if (summary != null) now else it.lastSummary) }
        // Ask before telling, because that marks the time as seen.
        if (graph.thoughty.isDue(now)) LookWorker.start(context)
        Widgets.update(context)
        tell(now)
    }

    private fun showSummary(now: LocalDateTime) {
        val today = now.toLocalDate()
        val items = todayItems(graph.notes.notebooks.value, today)
        val late = items.count { it.daysLate > 0 }
        val title = if (items.isEmpty()) context.getString(R.string.summary_empty) else context.resources.getQuantityString(R.plurals.summary_title, items.size, items.size) +
            if (late > 0) " " + context.resources.getQuantityString(R.plurals.summary_late, late, late) else ""
        Notifications.summary(context, title, items.map { i -> listOfNotNull(i.time?.let { clock(today.atTime(it)) }, i.entry.title).joinToString(" ") })
    }
}
