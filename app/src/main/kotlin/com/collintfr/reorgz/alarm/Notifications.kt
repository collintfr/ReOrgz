package com.collintfr.reorgz.alarm

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.collintfr.reorgz.R
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.ui.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

object Notifications {
    /** The newest details replace those of an older intent. */
    const val LATEST = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    const val RINGING_ID = 1
    private const val SUMMARY_ID = 2
    private const val THOUGHTY_ID = 3
    private const val EMAIL_ID = 400
    const val LIVE_ID = 401
    private const val UPDATE_ID = 4
    private const val SYNC_ID = 10
    private const val SILENT = "silent"
    private const val STANDARD = "standard"
    private const val PERSISTENT = "persistent"
    private const val NAG = "nag"
    private const val ALARM = "alarm"
    private const val SOON = "soon"
    private const val SYNC = "sync"
    private const val THOUGHTY = "thoughty"
    private const val SUMMARY = "summary"
    private const val UPDATE = "update"
    private const val LIVE = "live"

    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        fun channel(id: String, name: Int, level: Int, silent: Boolean = false) = NotificationChannel(id, context.getString(name), level).apply {
            if (silent) setSound(null, null)
            if (id == ALARM || id == NAG) lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannels(
            listOf(
                channel(SILENT, R.string.channel_silent, NotificationManager.IMPORTANCE_LOW),
                channel(STANDARD, R.string.channel_standard, NotificationManager.IMPORTANCE_HIGH),
                channel(PERSISTENT, R.string.channel_persistent, NotificationManager.IMPORTANCE_HIGH),
                channel(NAG, R.string.channel_nag, NotificationManager.IMPORTANCE_HIGH),
                // The alarm plays its own sound, so the notification stays silent.
                channel(ALARM, R.string.channel_alarm, NotificationManager.IMPORTANCE_HIGH, silent = true),
                channel(SOON, R.string.channel_soon, NotificationManager.IMPORTANCE_LOW),
                channel(SUMMARY, R.string.channel_summary, NotificationManager.IMPORTANCE_DEFAULT),
                channel(THOUGHTY, R.string.channel_thoughty, NotificationManager.IMPORTANCE_DEFAULT),
                channel(UPDATE, R.string.updates, NotificationManager.IMPORTANCE_LOW),
                channel(LIVE, R.string.channel_live, NotificationManager.IMPORTANCE_MIN),
                channel(SYNC, R.string.channel_sync, NotificationManager.IMPORTANCE_LOW),
            )
        )
    }

    fun whenText(context: Context, ring: Ring, today: LocalDate = LocalDate.now()): String {
        val day = when (ring.due.toLocalDate()) {
            today -> context.getString(R.string.today)
            today.plusDays(1) -> context.getString(R.string.tomorrow)
            else -> ring.due.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
        val time = if (ring.allDay) day else context.getString(R.string.day_and_time, day, clock(ring.due))
        val label = when (ring.kind) { DateKind.SCHEDULED -> R.string.starts_when; DateKind.DEADLINE -> R.string.due_when; DateKind.EVENT -> R.string.event_when }
        return context.getString(label, time)
    }

    fun clock(at: LocalDateTime): String = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

    private fun post(context: Context, tag: String?, id: Int, notification: Notification) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33) {
            NotificationManagerCompat.from(context).notify(tag, id, notification)
        }
    }

    private fun base(context: Context, channel: String) = NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_mark)

    private fun NotificationCompat.Builder.setLongText(text: String) = setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))

    private fun open(context: Context, code: Int, fill: Intent.() -> Unit): PendingIntent = PendingIntent.getActivity(
        context, code, MainActivity.intent(context).apply(fill), LATEST,
    )

    private fun openScreen(context: Context, code: Int, screen: String) = open(context, code) { putExtra(MainActivity.SCREEN, screen) }
    private fun openNote(context: Context, ring: Ring) = open(context, ring.key().hashCode()) { putExtra(MainActivity.OPEN, ring.ref.handle()) }

    fun action(context: Context, action: String, key: String = "", ref: EntryRef? = null): PendingIntent = PendingIntent.getBroadcast(
        context, (action + key).hashCode(),
        Intent(context, ActionReceiver::class.java).setAction(action).putExtra(ActionReceiver.KEY, key)
            .apply { ref?.let { putExtra(ActionReceiver.REF, Store.json.encodeToString(EntryRefJson, it)) } }, LATEST,
    )

    fun show(context: Context, ring: Ring) {
        val channel = when (ring.style) {
            NotifyStyle.SILENT -> SILENT
            NotifyStyle.STANDARD -> STANDARD
            NotifyStyle.PERSISTENT -> PERSISTENT
            NotifyStyle.NAG -> NAG
            NotifyStyle.ALARM -> ALARM
        }
        val sticky = ring.style == NotifyStyle.PERSISTENT || ring.style == NotifyStyle.NAG
        val n = base(context, channel).setContentTitle(ring.ref.title).setContentText(whenText(context, ring))
            .setContentIntent(openNote(context, ring))
            .setAutoCancel(!sticky).setOngoing(sticky).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setDeleteIntent(action(context, ActionReceiver.SEEN, ring.key()))
        if (ring.hasTask) n.addAction(0, context.getString(R.string.mark_done), action(context, ActionReceiver.DONE, ring.key(), ring.ref))
        else if (sticky) n.addAction(0, context.getString(R.string.dismiss), action(context, ActionReceiver.SEEN, ring.key()))
        n.addAction(0, context.getString(R.string.snooze_hour), action(context, ActionReceiver.SNOOZE, ring.key()))
        if (ring.kind != DateKind.EVENT) n.addAction(0, context.getString(R.string.move_to_tomorrow), action(context, ActionReceiver.TOMORROW, ring.key(), ring.ref))
        post(context, ring.key(), 0, n.build())
    }

    /** Tells the user about an alarm while they can still skip it. */
    fun soon(context: Context, ring: Ring) {
        val key = soonKey(ring)
        val time = clock(ring.at)
        val text = ring.locks?.let { context.getString(R.string.alarm_soon_locks, time, clock(it)) } ?: context.getString(R.string.alarm_soon, time)
        val n = base(context, SOON).setContentTitle(ring.ref.title).setLongText(text).setContentIntent(openScreen(context, key.hashCode(), MainActivity.ALARMS))
            .setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, context.getString(R.string.skip_ring), action(context, ActionReceiver.SKIP_RING, key))
        if (ring.hasTask) n.addAction(0, context.getString(R.string.mark_done), action(context, ActionReceiver.DONE_EARLY, key))
        post(context, key, 0, n.build())
    }

    fun remove(context: Context, key: String) = NotificationManagerCompat.from(context).cancel(key, 0)

    fun missed(context: Context, ring: Ring) = post(
        context, ring.key(), 0,
        base(context, STANDARD).setContentTitle(context.getString(R.string.missed_alarm, ring.ref.title)).setContentText(whenText(context, ring))
            .setContentIntent(openNote(context, ring)).setAutoCancel(true).build(),
    )

    fun ringing(context: Context, ring: Ring?): Notification {
        val screen = PendingIntent.getActivity(
            context, 1, Intent(context, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), LATEST,
        )
        val n = base(context, ALARM).setContentTitle(ring?.ref?.title ?: context.getString(R.string.app_name)).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true).setContentIntent(screen).setFullScreenIntent(screen, true).setPriority(NotificationCompat.PRIORITY_MAX)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        if (ring != null) {
            n.setContentText(whenText(context, ring))
            if (ring.stop == StopMethod.Button) n.addAction(0, context.getString(R.string.stop_alarm), action(context, ActionReceiver.STOP))
            if (ring.snoozeMinutes > 0) n.addAction(0, context.getString(R.string.snooze_minutes, ring.snoozeMinutes), action(context, ActionReceiver.SNOOZE_RING))
        }
        return n.build()
    }

    fun summary(context: Context, title: String, lines: List<String>) = post(
        context, null, SUMMARY_ID,
        base(context, SUMMARY).setContentTitle(title).setContentText(lines.firstOrNull())
            .setStyle(NotificationCompat.InboxStyle().also { s -> lines.take(7).forEach { s.addLine(it) } })
            .setContentIntent(openScreen(context, SUMMARY_ID, MainActivity.AGENDA)).setAutoCancel(true).build(),
    )

    fun thoughty(context: Context, text: String, chat: String?, id: Int = THOUGHTY_ID, title: String = context.getString(R.string.thoughty), isQuiet: Boolean = false) = post(
        context, "thoughty", id,
        base(context, THOUGHTY).setContentTitle(title).setLongText(text).setOnlyAlertOnce(isQuiet).setSilent(isQuiet)
            .setContentIntent(open(context, id) { putExtra(MainActivity.SCREEN, MainActivity.THOUGHTY); putExtra(MainActivity.CHAT, chat) }).setAutoCancel(true).build(),
    )

    fun thoughtyDone(context: Context, chat: String) = NotificationManagerCompat.from(context).cancel("thoughty", idOf(chat))

    /** All chats about email share one notification. */
    fun idOf(chat: String): Int = if (isMailChat(chat)) EMAIL_ID else chat.hashCode()

    /** Android shows this for as long as the app stays connected. */
    fun live(context: Context): Notification = base(context, LIVE).setContentTitle(context.getString(R.string.live_title)).setContentText(context.getString(R.string.live_text))
        .setContentIntent(openScreen(context, LIVE_ID, MainActivity.THOUGHTY)).setOngoing(true).build()

    /** One notification for each service. It goes away when sync works again. */
    fun sync(context: Context, service: Service, notice: Notice, detail: String) {
        val id = SYNC_ID + service.ordinal
        if (notice == Notice.NONE) return NotificationManagerCompat.from(context).cancel(null, id)
        val title = context.getString(if (notice == Notice.SIGN_IN) R.string.sync_needs_you else R.string.sync_failing_long, serviceName(context, service))
        post(
            context, null, id,
            base(context, SYNC).setContentTitle(title).setLongText(detail).setOnlyAlertOnce(true)
                .setContentIntent(openScreen(context, SYNC_ID, MainActivity.SYNC)).setAutoCancel(true).build(),
        )
    }

    fun update(context: Context, version: String) = post(
        context, null, UPDATE_ID,
        base(context, UPDATE).setContentTitle(context.getString(R.string.update_ready, version)).setContentText(context.getString(R.string.update_tap))
            .setContentIntent(openScreen(context, UPDATE_ID, MainActivity.UPDATES)).setAutoCancel(true).build(),
    )

    fun serviceName(context: Context, service: Service): String = context.getString(
        when (service) { Service.WEBDAV -> R.string.webdav; Service.GIT -> R.string.git; Service.SYNCTHING -> R.string.syncthing; Service.CALENDARS -> R.string.calendars }
    )
}
