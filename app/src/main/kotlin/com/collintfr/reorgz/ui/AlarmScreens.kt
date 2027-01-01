package com.collintfr.reorgz.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** The time now. It changes a few times each minute. */
@Composable
fun rememberNow(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = LocalDateTime.now() } }
    return now
}

/** Every alarm from every notebook, the next one to ring first. */
@Composable
fun AlarmsScreen(capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val now = rememberNow()
    val all = remember(books, settings.reminders, now) { alarmList(books, now, settings.reminders) }
    var open by remember { mutableStateOf<EntryRef?>(null) }
    open?.let { r -> all.firstOrNull { it.ref == r }?.let { EntryMenu(it.entry, r, canOpen = true) { open = null } } }
    val (ahead, quiet) = all.partition { it.next != null }
    val state = ui.graph.alarms.flow.collectAsState().value.state
    // The note of a locked alarm can change or go away, but the alarm still rings.
    val lost = lockedRings(state, now).filter { r -> ahead.none { it.ref == r.ref && it.next?.at == r.at } }
    Page(stringResource(R.string.alarms), back = false, fab = { AddButton(R.string.new_alarm) { capture(Capture(alarm = true)) } }) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Hint(if (all.isEmpty()) R.string.no_alarms else R.string.alarms_hint, Modifier.padding(vertical = 4.dp)) }
            items(lost.size, { "locked$it" }) { LockedRow(lost[it]) }
            items(ahead.size, { ahead[it].ref.handle() }) { AlarmRow(ahead[it], now) { open = ahead[it].ref } }
            if (quiet.isNotEmpty()) item("quiet") { Text(stringResource(R.string.alarms_quiet), Modifier.padding(top = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall) }
            items(quiet.size, { quiet[it].ref.handle() }) { AlarmRow(quiet[it], now) { open = quiet[it].ref } }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun AlarmRow(line: AlarmLine, now: LocalDateTime, onOpen: () -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val e = line.entry
    val color = if (line.next == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    SwitchCard(stringResource(R.string.turn_alarm, plain(e.title)), !isAlarmOff(e), { on -> ui.run { ui.graph.actions.turnAlarm(line.ref, on) } }, onOpen, enabled = !isLocked(line.next, now)) {
        val at = line.next?.at ?: (e.deadline ?: e.scheduled)?.let { t -> t.time?.let(t.date::atTime) }
        if (at != null) Text(Notifications.clock(at), color = color, style = MaterialTheme.typography.headlineSmall)
        Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            books.named(line.ref.notebook)?.let { NotebookIcon(it, 16.dp) }
            Text(plain(e.title), Modifier.weight(1f, fill = false), color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Hint(alarmDetails(line, now))
        // An alarm that rings in days needs no button here. Its menu has one.
        if (line.skipped.isNotEmpty() || line.next?.at?.let { it <= now.plusDays(1) } == true) AlarmChoices(line, now)
    }
}

@Composable
private fun LockedRow(ring: Ring) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surfaceContainer) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(2.dp)) {
        Text(Notifications.clock(ring.at), style = MaterialTheme.typography.headlineSmall)
        Text(plain(ring.ref.title))
        Hint(R.string.locked_changed)
    }
}

@Composable
private fun isLocked(ring: Ring?, now: LocalDateTime): Boolean {
    val data by LocalUi.current.graph.alarms.flow.collectAsState()
    return ring != null && lockedRings(data.state, now).any { it.at == ring.at && it.key() == ring.key() }
}

/** What the user can do about the next ring: skip it, or finish its task early. */
@Composable
fun AlarmChoices(line: AlarmLine, now: LocalDateTime) {
    val ui = LocalUi.current
    val today = now.toLocalDate()
    val next = line.next
    if (line.skipped.isNotEmpty()) {
        val times = line.skipped.map { dayAndClock(it, today) }.joinToString(", ")
        Row(Modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Hint(stringResource(R.string.skipped_rings, times), Modifier.weight(1f, fill = false))
            Offer(R.string.ring_again) { ui.run { ui.graph.actions.ringAgain(line.ref) } }
        }
    }
    if (isLocked(next, now)) Hint(R.string.locked_ring)
    else if (next != null) Chips {
        // The engine skips at once, so the alarm can't ring while the file saves.
        fun end(work: suspend () -> Unit) { if (ui.graph.alarms.skip(next)) ui.run { work() } else ui.say(R.string.locked_ring) }
        Offer(R.string.skip_ring) { end { ui.graph.actions.skipRing(line.ref, next.at) } }
        if (next.hasTask) Offer(R.string.mark_done) { end { ui.graph.actions.finish(line.ref) } }
    }
}

@Composable
private fun dayAndClock(at: LocalDateTime, today: LocalDate): String {
    val day = when (val d = at.toLocalDate()) { today -> stringResource(R.string.today); today.plusDays(1) -> stringResource(R.string.tomorrow); else -> shortDay(d) }
    return stringResource(R.string.day_and_time, day, Notifications.clock(at))
}

/** When it rings, how often, how to stop it, and where the note is. */
@Composable
private fun alarmDetails(line: AlarmLine, now: LocalDateTime): String {
    val e = line.entry
    val today = now.toLocalDate()
    val stamp = e.deadline ?: e.scheduled ?: e.events.firstOrNull()?.from
    val day = when (val d = line.next?.at?.toLocalDate()) { null -> null; today -> stringResource(R.string.today); today.plusDays(1) -> stringResource(R.string.tomorrow); else -> shortDay(d) }
    val problem = if (line.next != null || line.skipped.isNotEmpty() || isAlarmOff(line.entry)) null else stringResource(if (stamp == null) R.string.alarm_no_date else R.string.alarm_past, stamp?.let { shortDay(it.date) }.orEmpty())
    val stop = when (val s = stopMethod(e.property(ORG.alarmDismiss))) {
        null, StopMethod.Button -> null
        is StopMethod.Code -> stringResource(R.string.stops_with_code, s.name)
        is StopMethod.Items -> stringResource(R.string.stops_with_photo, s.names.joinToString(", "))
        is StopMethod.Thing -> stringResource(R.string.stops_with_photo, thingName(s.category))
        StopMethod.Slider -> stringResource(R.string.stop_slider)
        StopMethod.Numbers -> stringResource(R.string.stop_numbers)
        StopMethod.WrittenReason -> stringResource(R.string.stop_reason)
    }
    val days = parseDays(e.property(ORG.alarmDays))
    return listOfNotNull(day, problem, if (days.isNotEmpty()) dayNames(days) else stamp?.repeater?.let { repeatText(it) }, stop, line.ref.notebook.removeSuffix(".org")).joinToString(" · ")
}

@Composable
fun dayNames(days: Set<DayOfWeek>): String =
    if (days == WEEKDAYS) stringResource(R.string.weekdays) else days.sorted().map { shortName(it) }.joinToString(", ")

val WEEKDAYS: Set<DayOfWeek> = DayOfWeek.entries.take(5).toSet()
