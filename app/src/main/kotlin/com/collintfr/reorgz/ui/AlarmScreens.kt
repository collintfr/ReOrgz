package com.collintfr.reorgz.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Entry
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.AlarmLine
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.core.recognition.ObjectCategories
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle

/** Every alarm from every notebook, the next one to ring first. */
@Composable
fun AlarmsScreen(capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(20_000); now = LocalDateTime.now() } }
    val all = remember(books, settings.reminders, now) { AlarmPlan.list(books, now, settings.reminders) }
    var open by remember { mutableStateOf<EntryRef?>(null) }
    open?.let { r -> all.firstOrNull { it.ref == r }?.let { EntryMenu(it.entry, r, canOpen = true) { open = null } } }
    val (ahead, quiet) = all.partition { it.next != null }
    Page(stringResource(R.string.alarms), back = false, fab = { AddButton(R.string.new_alarm) { capture(Capture(alarm = true)) } }) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Hint(if (all.isEmpty()) R.string.no_alarms else R.string.alarms_hint, Modifier.padding(vertical = 4.dp)) }
            items(ahead.size, { ahead[it].ref.handle }) { AlarmRow(ahead[it], now) { open = ahead[it].ref } }
            if (quiet.isNotEmpty()) item("quiet") { Text(stringResource(R.string.alarms_quiet), Modifier.padding(top = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall) }
            items(quiet.size, { quiet[it].ref.handle }) { AlarmRow(quiet[it], now) { open = quiet[it].ref } }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun AlarmRow(line: AlarmLine, now: LocalDateTime, onOpen: () -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val colors = MaterialTheme.colorScheme
    val e = line.entry
    val faded = line.next == null
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), colors.surfaceContainer) {
        Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                val at = line.next?.at ?: (e.deadline ?: e.scheduled)?.let { t -> t.time?.let(t.date::atTime) }
                if (at != null) Text(Notifications.clock(at), color = if (faded) colors.onSurfaceVariant else colors.onSurface, style = MaterialTheme.typography.headlineSmall)
                Row(Modifier, Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    books.firstOrNull { it.name == line.ref.notebook }?.let { NotebookIcon(it, 16.dp) }
                    Text(plain(e.title), Modifier.weight(1f, fill = false), if (faded) colors.onSurfaceVariant else colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Hint(alarmDetails(line, now))
            }
            val name = stringResource(R.string.turn_alarm, plain(e.title))
            Switch(!line.isOff, { on -> ui.run { ui.graph.actions.turnAlarm(line.ref, on) } }, Modifier.semantics { contentDescription = name })
        }
    }
}

/** When it rings, how often, how to stop it, and where the note is. */
@Composable
private fun alarmDetails(line: AlarmLine, now: LocalDateTime): String {
    val e = line.entry
    val today = now.toLocalDate()
    val stamp = e.deadline ?: e.scheduled ?: e.events.firstOrNull()?.from
    val day = when (val d = line.next?.at?.toLocalDate()) { null -> null; today -> stringResource(R.string.today); today.plusDays(1) -> stringResource(R.string.tomorrow); else -> shortDay(d) }
    val problem = if (line.next != null || line.isOff) null else stringResource(if (stamp == null) R.string.alarm_no_date else R.string.alarm_past, stamp?.let { shortDay(it.date) }.orEmpty())
    val stop = when (val s = StopMethod.parse(e.property(AppTags.ALARM_DISMISS))) {
        null, StopMethod.Button -> null
        is StopMethod.Code -> stringResource(R.string.stops_with_code, s.name)
        is StopMethod.Items -> stringResource(R.string.stops_with_photo, s.names.joinToString(", "))
        is StopMethod.Thing -> stringResource(R.string.stops_with_photo, ObjectCategories.displayName(s.category))
        StopMethod.Slider -> stringResource(R.string.stop_slider)
        StopMethod.Numbers -> stringResource(R.string.stop_numbers)
        StopMethod.WrittenReason -> stringResource(R.string.stop_reason)
    }
    val days = AlarmPlan.parseDays(e.property(AppTags.ALARM_DAYS))
    return listOfNotNull(day, problem, if (days.isNotEmpty()) dayNames(days) else stamp?.repeater?.let { repeatText(it) }, stop, line.ref.notebook.removeSuffix(".org")).joinToString(" · ")
}

@Composable
fun dayNames(days: Set<DayOfWeek>): String {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    return if (days == WEEKDAYS) stringResource(R.string.weekdays) else days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }
}

val WEEKDAYS: Set<DayOfWeek> = DayOfWeek.entries.take(5).toSet()
