package com.collintfr.reorgz.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import java.time.LocalDate

fun titleOf(c: Change): String = if (c.kind == ChangeKind.CREATE_NOTEBOOK) c.notebook.removeSuffix(".org").replace("/", " › ") else plain(Document.parse(c.after.ifEmpty { c.before }).let { if (it.size() > 0) it.entry(0).title else c.target?.title.orEmpty() })

/** What happened to a suggestion or a question, in one quiet line. */
@Composable
fun ClosedCard(c: Card) {
    val marks = LocalMarks.current
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, color, word) = when (c.status) {
        CardStatus.APPROVED -> Triple(Icons.Default.CheckCircle, marks.done, if (c.question != null) R.string.answered else if (c.draft != null) R.string.draft_saved else R.string.approved)
        CardStatus.REJECTED -> Triple(Icons.Default.Cancel, gray, R.string.rejected)
        CardStatus.CANCELED -> Triple(Icons.Default.RemoveCircleOutline, gray, R.string.canceled)
        else -> Triple(Icons.Default.History, gray, R.string.expired)
    }
    Row(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(18.dp), color)
        Hint(stringResource(word) + ": " + (c.question ?: c.task?.task?.name ?: c.draft?.let { stringResource(R.string.draft_to, it.to) } ?: c.email?.email?.subject ?: c.mail?.let { mailTitle(it) } ?: c.change?.let { titleOf(it) }.orEmpty()) + if (c.answer.isBlank()) "" else " (${c.answer})")
    }
}

/** What a change does to a mailbox, such as "Move 3 emails to Classes/History and mark them as read". */
@Composable
fun mailTitle(change: MailChange): String {
    val (count, folder) = change.emails.size to change.folder
    val move = when (change.read) {
        true -> R.plurals.mail_move_read
        false -> R.plurals.mail_move_unread
        null -> R.plurals.mail_move
    }
    if (folder != null) return pluralStringResource(move, count, count, folder)
    return pluralStringResource(if (change.read == true) R.plurals.mail_read else R.plurals.mail_unread, count, count)
}

/** Says what the change does on the phone, such as "Adds an alarm. It rings tomorrow at 7:00." */
@Composable
fun effectText(effect: Effect): AnnotatedString {
    val alarm = effect.isAlarm()
    val new = effect.new
    val head = stringResource(when {
        new == null -> if (alarm) R.string.effect_alarm_gone else R.string.effect_reminder_gone
        // A plain reminder that becomes an alarm is a new alarm for the user.
        effect.old == null || alarm && effect.old.style != NotifyStyle.ALARM -> if (alarm) R.string.effect_alarm_new else R.string.effect_reminder_new
        else -> if (alarm) R.string.effect_alarm_changed else R.string.effect_reminder_changed
    })
    val details = mutableListOf<String>()
    val at = new?.at
    if (new != null && at == null) details += stringResource(R.string.effect_never)
    if (new != null && at != null) {
        val today = LocalDate.now()
        val clock = Notifications.clock(at)
        val day = when (at.toLocalDate()) { today -> stringResource(R.string.today_at, clock); today.plusDays(1) -> stringResource(R.string.tomorrow_at, clock); else -> stringResource(R.string.day_at, shortDay(at.toLocalDate()), clock) }
        val early = new.leads.filter { it > 0 }.map { leadName(it) }
        details += stringResource(if (alarm) R.string.effect_rings else R.string.effect_comes, (listOf(day) + early + listOfNotNull(new.repeat?.takeIf { new.days.isEmpty() || it.unit != TimeUnit.DAY || it.value != 1 }?.let { repeatText(it).lowercase() })).joinToString(", "))
        if (new.days.isNotEmpty()) details += stringResource(R.string.effect_days, new.days.sorted().map { shortName(it) }.joinToString(", "))
        new.until?.let { details += stringResource(R.string.effect_until, shortDay(it)) }
        if (alarm) {
            when (val stop = new.stop) {
                StopMethod.Button -> null
                is StopMethod.Code -> stringResource(R.string.effect_stop_code, stop.name)
                is StopMethod.Items -> stringResource(R.string.effect_stop_show, stop.names.joinToString(", "))
                is StopMethod.Thing -> stringResource(R.string.effect_stop_show, thingName(stop.category))
                StopMethod.Slider -> stringResource(R.string.effect_stop_slider)
                StopMethod.Numbers -> stringResource(R.string.effect_stop_numbers)
                StopMethod.WrittenReason -> stringResource(R.string.effect_stop_reason)
            }?.let { details += it }
            val usual = LocalUi.current.graph.settings.value.reminders
            if (new.sound != usual.sound) details += stringResource(R.string.effect_sound, soundName(new.sound))
            if (new.snooze != usual.snoozeMinutes) details += if (new.snooze == 0) stringResource(R.string.effect_no_snooze) else stringResource(R.string.effect_snooze, stringResource(R.string.minutes, new.snooze))
        }
    }
    val warn = new != null && at == null
    return buildAnnotatedString {
        withStyle(SpanStyle(if (warn) MaterialTheme.colorScheme.error else Color.Unspecified, fontWeight = FontWeight.Bold)) { append(head) }
        if (details.isNotEmpty()) append(" " + details.joinToString(" "))
    }
}

/** An old and a new value. The old one is crossed out, and the new one has a color. */
@Composable
fun marked(old: String, new: String): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    return buildAnnotatedString {
        if (old == new) append(new) else {
            if (old.isNotEmpty()) { withStyle(SpanStyle(colors.error, textDecoration = TextDecoration.LineThrough)) { append(old) }; append("  ") }
            if (new.isNotEmpty()) withStyle(SpanStyle(colors.onPrimaryContainer, background = colors.primaryContainer)) { append(new) }
        }
    }
}

/** The text of a note, with what goes and what comes. A long note shows only the lines near a change. */
@Composable
fun TextChange(text: List<DiffLine>) {
    val colors = MaterialTheme.colorScheme
    val near = text.indices.filter { i -> text.size <= 12 || text.all { it.side == Side.SAME } || (i - 1..i + 1).any { text.getOrNull(it)?.side.let { s -> s != null && s != Side.SAME } } }
    var last = -1
    Column { near.forEach { i ->
        if (i > last + 1) Hint("…")
        last = i
        val l = text[i]
        val t = l.text.trimEnd('\n', '\r')
        when (l.side) {
            Side.SAME -> Text(rich(t), style = MaterialTheme.typography.bodyMedium)
            Side.REMOVED -> Text(rich(t), color = colors.error, textDecoration = TextDecoration.LineThrough, style = MaterialTheme.typography.bodyMedium)
            Side.ADDED -> Text(rich(t), Modifier.background(colors.primaryContainer), colors.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }; if (last in 0 until text.lastIndex) Hint("…") }
}

@Composable
fun DiffView(before: String, after: String) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(8.dp), MaterialTheme.colorScheme.surfaceContainer) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(8.dp)) {
        val lines = if (before.isEmpty()) after.trimEnd().lines().map { DiffLine(Side.ADDED, it) } else diffLines(before, after)
        lines.forEach { l ->
            val (mark, color) = when (l.side) { Side.ADDED -> "+ " to colors.primary; Side.REMOVED -> "− " to colors.error; Side.SAME -> "  " to colors.onSurfaceVariant }
            Text(mark + l.text.trimEnd('\n'), Modifier.fillMaxWidth().background(if (l.side == Side.SAME) Color.Transparent else color.copy(alpha = 0.12f)), color, style = MaterialTheme.typography.bodySmall.mono())
        }
    }
}
