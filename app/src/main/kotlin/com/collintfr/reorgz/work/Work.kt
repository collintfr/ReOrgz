package com.collintfr.reorgz.work

import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.ScheduledTask
import androidx.work.NetworkType
import androidx.work.Constraints
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.alarm.TimerReceiver
import com.collintfr.reorgz.app
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.Trigger
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.widget.Widgets
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val trigger = Trigger.valueOf(inputData.getString(TRIGGER) ?: Trigger.TIMER.name)
        applicationContext.app.whenUnlocked { it.notes.reload(); it.syncer.run(trigger) }
        // The app's own waiting times apply, so Android never retries this.
        return Result.success()
    }

    companion object {
        private const val TRIGGER = "trigger"

        fun schedule(context: Context, minutes: Int) {
            val work = WorkManager.getInstance(context)
            if (minutes <= 0) work.cancelUniqueWork("sync") else work.enqueueUniquePeriodicWork(
                "sync", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SyncWorker>(minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES).build(),
            )
        }

        private fun once(context: Context, name: String, trigger: Trigger, delay: Long) = WorkManager.getInstance(context).enqueueUniqueWork(
            name, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<SyncWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf(TRIGGER to trigger.name)).build(),
        )

        fun afterEdit(context: Context) { if (context.app.graph.syncer.anyOn) once(context, "sync-edit", Trigger.EDIT, 8_000) }
        fun retry(context: Context, at: Long?) { if (at != null) once(context, "sync-retry", Trigger.TIMER, (at - System.currentTimeMillis()).coerceAtLeast(1_000)) }
    }
}

class ReviewWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.app.whenUnlocked { graph ->
            graph.notes.reload()
            val review = graph.thoughty.review() ?: return@whenUnlocked
            val cards = review.openCards.size
            if (cards > 0) Notifications.thoughty(applicationContext, applicationContext.resources.getQuantityString(R.plurals.review_ready, cards, cards), review.id)
        }
        return Result.success()
    }
}

/** Runs one of Thoughty's scheduled tasks in a chat of its own. */
class TaskWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.app.whenUnlocked { graph ->
            graph.notes.reload()
            val task = graph.settings.value.tasks.firstOrNull { it.id == inputData.getString(TASK) } ?: return@whenUnlocked
            val chat = graph.thoughty.run(task) ?: return@whenUnlocked
            val words = if (chat.phase == Phase.FAILED) applicationContext.getString(R.string.task_failed) else Thoughty.lastWords(chat).ifEmpty { applicationContext.getString(R.string.task_done) }
            Notifications.thoughty(applicationContext, words, chat.id, id = chat.id.hashCode(), title = task.name)
        }
        return Result.success()
    }

    companion object {
        private const val TASK = "task"

        /** Waits for a network, unless the model runs on this phone. */
        fun start(context: Context, task: ScheduledTask) {
            val url = context.app.graph.settings.value.thoughty.url
            val isHere = "//localhost" in url || "//127.0.0.1" in url
            WorkManager.getInstance(context).enqueueUniqueWork(
                task.id, ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<TaskWorker>().setInputData(workDataOf(TASK to task.id))
                    .setConstraints(Constraints(requiredNetworkType = if (isHere) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED)).build(),
            )
        }
    }
}

/** The morning summary, Thoughty's reminders and reviews, and the start of a new day. */
class Timers(private val context: Context, private val graph: Graph) {
    private val settings get() = graph.settings.value
    private fun summaryAfter(last: LocalDateTime): LocalDateTime? = settings.reminders.summaryHour?.let { hour ->
        last.toLocalDate().atTime(LocalTime.of(hour, settings.reminders.summaryMinute)).let { if (it > last) it else it.plusDays(1) }
    }

    fun remind(reminder: SentReminder) {
        graph.settings.update { it.copy(coming = it.coming + reminder) }
        tick()
    }

    @Synchronized
    fun arm(now: LocalDateTime = LocalDateTime.now()) {
        val s = graph.settings.update { s ->
            // Count from now when the user turns on a summary or reviews.
            val every = s.thoughty.reviewEveryDays
            s.copy(
                lastSummary = if (s.reminders.summaryHour == null) null else s.lastSummary ?: now,
                lastReview = if (every <= 0) null else s.lastReview ?: Thoughty.nextReview(s.thoughty, null, now)!!.toLocalDate().minusDays(every.toLong()).atStartOfDay(),
            )
        }
        val next = listOfNotNull(
            s.lastSummary?.let(::summaryAfter), Thoughty.nextReview(s.thoughty, s.lastReview, now), s.coming.minOfOrNull { it.at }, s.tasks.mapNotNull { it.next }.minOrNull(),
            now.toLocalDate().plusDays(1).atStartOfDay(),
        ).min()
        val intent = PendingIntent.getBroadcast(context, 3, Intent(context, TimerReceiver::class.java), PendingIntent.FLAG_IMMUTABLE)
        val at = maxOf(next, now.plusSeconds(1)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
    }

    fun tick(now: LocalDateTime = LocalDateTime.now()) {
        val s = settings
        val due = s.coming.filter { it.at <= now }
        due.forEach { Notifications.thoughty(context, it.text, graph.thoughty.deliver(it), id = it.hashCode()) }
        val summary = s.lastSummary?.let(::summaryAfter)?.takeIf { it <= now }
        if (summary != null) showSummary(now)
        val review = Thoughty.nextReview(s.thoughty, s.lastReview, now)?.takeIf { s.lastReview != null && it <= now }
        if (review != null) WorkManager.getInstance(context).enqueueUniqueWork("review", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ReviewWorker>().build())
        val tasks = s.tasks.filter { t -> t.next.let { it != null && it <= now } }
        tasks.forEach { TaskWorker.start(context, it) }
        val ran = tasks.map { it.id }.toSet()
        graph.settings.update {
            it.copy(tasks = it.tasks.map { t -> if (t.id in ran) t.copy(last = now) else t }, coming = it.coming - due.toSet(), lastSummary = if (summary != null) now else it.lastSummary, lastReview = if (review != null) now else it.lastReview)
        }
        Widgets.update(context)
        arm(now)
    }

    private fun showSummary(now: LocalDateTime) {
        val today = now.toLocalDate()
        val items = Agenda.build(graph.notes.notebooks.value, today, 1, today).getValue(today)
        val late = items.count { it.daysLate > 0 }
        val title = if (items.isEmpty()) context.getString(R.string.summary_empty) else context.resources.getQuantityString(R.plurals.summary_title, items.size, items.size) +
            if (late > 0) " " + context.resources.getQuantityString(R.plurals.summary_late, late, late) else ""
        Notifications.summary(context, title, items.map { i -> listOfNotNull(i.time?.let { Notifications.clock(today.atTime(it)) }, i.entry.title).joinToString(" ") })
    }
}
