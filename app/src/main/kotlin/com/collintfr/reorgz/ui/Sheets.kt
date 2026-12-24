package com.collintfr.reorgz.ui

import android.media.MediaPlayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Delay
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.RepeatKind
import com.collintfr.orgzly.Repeater
import com.collintfr.orgzly.TimeUnit
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil
import com.collintfr.orgzly.withRepeatUntil
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.alarm.RingService
import com.collintfr.reorgz.alarm.wayName
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Recent
import com.collintfr.reorgz.core.Schedule
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.core.recognition.ObjectCategories
import com.collintfr.reorgz.core.ref
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.TextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDialog(start: LocalDate, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(onClose, { TextButton({ state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; onClose() }) { Text(stringResource(R.string.use_date)) } }, dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } }) { DatePicker(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(start: LocalTime, onClose: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(start.hour, start.minute)
    AlertDialog(onClose, { TextButton({ onPick(LocalTime.of(state.hour, state.minute)); onClose() }) { Text(stringResource(R.string.use_time)) } }, dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } }, text = { TimePicker(state) })
}

@Composable
fun unitName(unit: TimeUnit, count: Int): String = pluralStringResource(
    when (unit) { TimeUnit.HOUR -> R.plurals.hours; TimeUnit.DAY -> R.plurals.days; TimeUnit.WEEK -> R.plurals.weeks; TimeUnit.MONTH -> R.plurals.months; TimeUnit.YEAR -> R.plurals.years }, count, count,
)

@Composable
fun repeatText(r: Repeater): String = if (r.value == 1) stringResource(
    when (r.unit) { TimeUnit.HOUR -> R.string.every_hour; TimeUnit.DAY -> R.string.every_day; TimeUnit.WEEK -> R.string.every_week; TimeUnit.MONTH -> R.string.every_month; TimeUnit.YEAR -> R.string.every_year },
) else stringResource(R.string.every_n, unitName(r.unit, r.value))

@Composable
fun Stepper(value: Int, range: IntRange, label: String, step: Int = 1, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Press(Icons.Default.Remove, R.string.less, enabled = value > range.first) { onChange((value - step).coerceAtLeast(range.first)) }
    Text(label)
    Press(Icons.Default.Add, R.string.more, enabled = value < range.last) { onChange((value + step).coerceAtMost(range.last)) }
}

/** Sets the start and due dates, and says in words what each choice does. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WhenSheet(entry: Entry, onClose: () -> Unit, onSave: ((Entry) -> Entry) -> Unit) {
    val today = LocalDate.now()
    var due by remember { mutableStateOf(entry.deadline != null && entry.scheduled == null) }
    var start by remember { mutableStateOf(entry.scheduled) }
    var end by remember { mutableStateOf(entry.deadline) }
    var until by remember { mutableStateOf(entry.repeatUntil) }
    var picking by remember { mutableStateOf("") }
    val stamp = if (due) end else start
    fun set(next: Timestamp?) { if (due) end = next else start = next }
    fun day(date: LocalDate) = set(stamp?.copy(date = date) ?: Timestamp(date))

    when (picking) {
        "day" -> DayDialog(stamp?.date ?: today, { picking = "" }, ::day)
        "time" -> TimeDialog(stamp?.time ?: LocalTime.of(9, 0), { picking = "" }) { set((stamp ?: Timestamp(today)).copy(time = it, endTime = null)) }
        "until" -> DayDialog(until ?: today.plusMonths(3), { picking = "" }) { until = it }
    }

    Sheet(stringResource(R.string.when_title), onClose) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!due, { due = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.start_date)) }
            SegmentedButton(due, { due = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.due_date)) }
        }
        Hint(if (due) R.string.due_date_hint else R.string.start_date_hint)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val saturday = today.plusDays((6L - today.dayOfWeek.value + 7) % 7)
            val monday = today.plusDays(8L - today.dayOfWeek.value)
            listOf(R.string.today to today, R.string.tomorrow to today.plusDays(1), R.string.this_weekend to saturday, R.string.next_week to monday).forEach { (name, date) ->
                FilterChip(stamp?.date == date, { day(date) }, { Text(stringResource(name)) })
            }
            AssistChip({ picking = "day" }, { Text(stringResource(R.string.pick_date)) })
        }
        if (stamp == null) Text(stringResource(R.string.no_date)) else {
            Row2 {
                Text(dayName(stamp.date, today), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({ set(null) }) { Text(stringResource(R.string.remove_date)) }
            }
            Row2 {
                AssistChip({ picking = "time" }, { Text(stamp.time?.let { Notifications.clock(stamp.date.atTime(it)) } ?: stringResource(R.string.add_time)) })
                if (stamp.time != null) TextButton({ set(stamp.copy(time = null, endTime = null)) }) { Text(stringResource(R.string.remove_time)) }
            }
            HorizontalDivider()
            RepeatPart(stamp, until, today, { set(it) }, { until = it }) { picking = "until" }
            if (due) {
                HorizontalDivider()
                val days = stamp.delay?.takeIf { it.unit == TimeUnit.DAY }?.value ?: Agenda.WARNING_DAYS.toInt()
                Text(stringResource(R.string.show_early), style = MaterialTheme.typography.titleSmall)
                Stepper(days, 0..90, pluralStringResource(R.plurals.days_before, days, days)) { set(stamp.copy(delay = if (it == Agenda.WARNING_DAYS.toInt()) null else Delay(false, it, TimeUnit.DAY))) }
            }
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(stringResource(R.string.org_text), style = MaterialTheme.typography.labelMedium)
                    Text((if (due) "DEADLINE: " else "SCHEDULED: ") + stamp, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Button({
            val hasRepeat = start?.repeater != null || end?.repeater != null || entry.events.any { it.from.repeater != null }
            onSave { e -> e.withPlan("SCHEDULED", start).withPlan("DEADLINE", end).withRepeatUntil(until.takeIf { hasRepeat }) }
        }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_dates)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RepeatPart(stamp: Timestamp, until: LocalDate?, today: LocalDate, onChange: (Timestamp) -> Unit, onUntil: (LocalDate?) -> Unit, pickUntil: () -> Unit) {
    val r = stamp.repeater
    var custom by remember { mutableStateOf(r != null && (r.value > 1 && !(r.value == 2 && r.unit == TimeUnit.WEEK) || r.unit == TimeUnit.HOUR)) }
    fun repeat(value: Int, unit: TimeUnit) = onChange(stamp.copy(repeater = Repeater(r?.kind ?: RepeatKind.NEXT_FUTURE, value, unit, r?.habitLimit)))
    Text(stringResource(R.string.repeat_question), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(r == null, { custom = false; onChange(stamp.copy(repeater = null)) }, { Text(stringResource(R.string.never)) })
        listOf(1 to TimeUnit.DAY, 1 to TimeUnit.WEEK, 2 to TimeUnit.WEEK, 1 to TimeUnit.MONTH, 1 to TimeUnit.YEAR).forEach { (n, u) ->
            FilterChip(!custom && r?.value == n && r.unit == u, { custom = false; repeat(n, u) }, { Text(repeatText(Repeater(RepeatKind.FROM_DATE, n, u))) })
        }
        FilterChip(custom, { custom = true; if (r == null) repeat(3, TimeUnit.DAY) }, { Text(stringResource(R.string.other)) })
    }
    if (r == null) return
    if (custom) {
        Stepper(r.value, 1..365, repeatText(r)) { repeat(it, r.unit) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (stamp.time != null) TimeUnit.entries else TimeUnit.entries - TimeUnit.HOUR).forEach { u -> FilterChip(r.unit == u, { repeat(r.value, u) }, { Text(unitName(u, r.value).substringAfter(' ')) }) }
        }
    }

    Text(stringResource(R.string.late_question), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    // Show real dates: the user finishes this one three days after the next one was due.
    val finish = stamp.shift().date.plusDays(3)
    Hint(stringResource(R.string.late_example, shortDay(stamp.date), shortDay(finish)))
    listOf(
        Triple(RepeatKind.NEXT_FUTURE, R.string.late_next, R.string.late_next_about), Triple(RepeatKind.FROM_DATE, R.string.late_every, R.string.late_every_about),
        Triple(RepeatKind.FROM_DONE, R.string.late_from_done, R.string.late_from_done_about),
    ).forEach { (kind, label, about) ->
        Row(Modifier.fillMaxWidth().clickable { onChange(stamp.copy(repeater = r.copy(kind = kind))) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(r.kind == kind, { onChange(stamp.copy(repeater = r.copy(kind = kind))) })
            Column {
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(about), style = MaterialTheme.typography.bodyMedium)
                Hint(stringResource(R.string.next_one, shortDay(stamp.copy(repeater = r.copy(kind = kind)).afterDone(finish.atTime(12, 0)).date)))
            }
        }
    }

    Text(stringResource(R.string.ends_question), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Row2 {
        FilterChip(until == null, { onUntil(null) }, { Text(stringResource(R.string.never)) })
        FilterChip(until != null, pickUntil, { Text(until?.let { stringResource(R.string.last_date, shortDay(it, today)) } ?: stringResource(R.string.pick_last_date)) })
    }
    if (until != null) Hint(if (until < stamp.date) R.string.ends_too_early else R.string.ends_hint)

    val next = Schedule.preview(stamp, until)
    Text(stringResource(R.string.next_dates), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Text(next.joinToString("\n") { shortDay(it.date, today) + (it.time?.let { t -> ", " + Notifications.clock(it.date.atTime(t)) } ?: "") })
}

@Composable
private fun tagAction(tag: String): String? = when (tag) {
    AppTags.ALARM -> stringResource(R.string.tag_alarm)
    AppTags.NOTIFY -> stringResource(R.string.tag_notify)
    AppTags.NAG -> stringResource(R.string.tag_nag)
    AppTags.SILENT -> stringResource(R.string.tag_silent)
    else -> null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagSheet(start: List<String>, onClose: () -> Unit, onSave: (List<String>) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var tags by remember { mutableStateOf(start) }
    var typed by remember { mutableStateOf("") }
    val counts = remember(books) { Recent.countTags(books) - AppTags.all.toSet() }
    val recent = remember { ui.graph.settings.value.recentTags - AppTags.all.toSet() }
    val clean = Entry.cleanTag(typed)
    fun toggle(tag: String) { tags = if (tag in tags) tags - tag else tags + tag; typed = "" }

    Sheet(stringResource(R.string.set_tags), onClose) {
        if (tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach { t -> InputChip(true, { toggle(t) }, { Text(t) }, trailingIcon = { androidx.compose.material3.Icon(Icons.Default.Close, stringResource(R.string.remove_tag, t)) }) }
        }
        OutlinedTextField(
            typed, { v -> if (v.endsWith(" ") || v.endsWith("\n")) Entry.cleanTag(v)?.let { tags = (tags + it).distinct(); typed = "" } else typed = v },
            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.find_or_add_tag)) }, singleLine = true,
        )
        val matches = Recent.rank(recent, counts, typed).filter { it !in tags }
        if (clean != null && matches.none { it.equals(clean, true) } && clean !in tags) AssistChip({ toggle(clean) }, { Text(stringResource(R.string.add_tag, clean)) }, leadingIcon = { androidx.compose.material3.Icon(Icons.Default.Add, null) })
        val recentMatches = if (typed.isBlank()) matches.filter { it in recent }.take(8) else emptyList()
        if (recentMatches.isNotEmpty()) {
            Text(stringResource(R.string.recent_tags), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { recentMatches.forEach { t -> FilterChip(false, { toggle(t) }, { Text(t) }) } }
        }
        val others = (matches - recentMatches.toSet()).take(24)
        if (others.isNotEmpty()) {
            Text(stringResource(R.string.common_tags), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { others.forEach { t -> FilterChip(false, { toggle(t) }, { Text(t) }) } }
        }
        if (typed.isBlank()) {
            Text(stringResource(R.string.action_tags), style = MaterialTheme.typography.titleSmall)
            AppTags.all.forEach { t ->
                Row(Modifier.fillMaxWidth().clickable { toggle(t) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    FilterChip(t in tags, { toggle(t) }, { Text(t) })
                    Hint(tagAction(t).orEmpty(), Modifier.weight(1f))
                }
            }
        }
        Button({ onSave(tags) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.save_tags)) }
    }
}

@Composable
fun soundName(id: String): String = when (id) {
    "gentle_guitar" -> stringResource(R.string.sound_guitar)
    "kalimba" -> stringResource(R.string.sound_kalimba)
    "classic_alarm" -> stringResource(R.string.sound_classic)
    "alarm_clock" -> stringResource(R.string.sound_clock)
    "air_horn" -> stringResource(R.string.sound_horn)
    "rooster" -> stringResource(R.string.sound_rooster)
    else -> id
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundPicker(value: String, onChange: (String) -> Unit) {
    val ui = LocalUi.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    fun quiet() { player?.release(); player = null }
    DisposableEffect(Unit) { onDispose { quiet() } }
    Row2 {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RingService.SOUNDS.keys.forEach { s -> FilterChip(value == s, { quiet(); onChange(s) }, { Text(soundName(s)) }) }
        }
        Press(if (player == null) Icons.Default.PlayArrow else Icons.Default.Stop, if (player == null) R.string.play_sound else R.string.stop_sound) {
            if (player != null) quiet() else player = MediaPlayer.create(ui.context, RingService.SOUNDS[value] ?: R.raw.gentle_guitar)?.apply { setOnCompletionListener { quiet() }; start() }
        }
    }
}

/** Sets an alarm. The entry's own dates decide when it rings. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlarmSheet(entry: Entry, onClose: () -> Unit, onSave: ((Entry) -> Entry) -> Unit) {
    val ui = LocalUi.current
    val phone by ui.graph.alarms.flow.collectAsState()
    val defaults = ui.graph.settings.value.reminders
    val stamps = listOfNotNull(entry.deadline?.let { "deadline" to it }, entry.scheduled?.let { "scheduled" to it }) + listOfNotNull(entry.events.firstOrNull()?.let { "event" to it.from })
    var on by remember { mutableStateOf(AppTags.ALARM in entry.tags || stamps.isNotEmpty()) }
    var at by remember { mutableStateOf(entry.property(AppTags.ALARM_AT) ?: stamps.firstOrNull()?.first ?: "deadline") }
    var lead by remember { mutableStateOf(AlarmPlan.parseLead(entry.property(AppTags.ALARM_LEAD)).ifEmpty { listOf(0) }) }
    var stop by remember { mutableStateOf(StopMethod.parse(entry.property(AppTags.ALARM_DISMISS)) ?: StopMethod.Button) }
    var sound by remember { mutableStateOf(entry.property(AppTags.ALARM_SOUND) ?: defaults.sound) }
    var snooze by remember { mutableStateOf(entry.property(AppTags.ALARM_SNOOZE)?.toIntOrNull() ?: defaults.snoozeMinutes) }
    var days by remember { mutableStateOf(AlarmPlan.parseDays(entry.property(AppTags.ALARM_DAYS))) }

    Sheet(stringResource(R.string.set_alarm), onClose) {
        if (stamps.isEmpty()) Text(stringResource(R.string.alarm_needs_date), color = MaterialTheme.colorScheme.error)
        Toggle(R.string.ring_alarm, on) { on = it }
        if (on) {
            if (stamps.size > 1) {
                Text(stringResource(R.string.ring_at), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stamps.forEach { (id, s) ->
                        FilterChip(at == id, { at = id }, { Text(stringResource(when (id) { "deadline" -> R.string.due_when; "scheduled" -> R.string.starts_when; else -> R.string.event_when }, shortDay(s.date) + (s.time?.let { " " + Timestamp.clock(it) } ?: ""))) })
                    }
                    FilterChip(at == "all", { at = "all" }, { Text(stringResource(R.string.every_date)) })
                }
            }
            val chosen = stamps.firstOrNull { it.first == at }?.second ?: stamps.firstOrNull()?.second
            if (chosen != null && chosen.time == null) Hint(stringResource(R.string.alarm_all_day, Notifications.clock(chosen.date.atTime(defaults.allDayTime))))
            Text(stringResource(R.string.how_early), style = MaterialTheme.typography.titleSmall)
            LeadPicker(lead) { lead = it }

            Text(stringResource(R.string.how_to_stop), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(stop == StopMethod.Button, { stop = StopMethod.Button }, { Text(stringResource(R.string.stop_button)) })
                FilterChip(stop is StopMethod.Code, { stop = StopMethod.Code(phone.codes.firstOrNull()?.name ?: "") }, { Text(stringResource(R.string.stop_code)) })
                FilterChip(stop is StopMethod.Thing, { stop = StopMethod.Thing("toothbrush") }, { Text(stringResource(R.string.stop_object)) })
                FilterChip(stop is StopMethod.Items, { stop = StopMethod.Items(listOfNotNull(phone.items.firstOrNull()?.name)) }, { Text(stringResource(R.string.stop_items)) })
                listOf(StopMethod.Slider, StopMethod.Numbers, StopMethod.WrittenReason).forEach { w -> FilterChip(stop == w, { stop = w }, { Text(wayName(w)) }) }
            }
            when (val s = stop) {
                is StopMethod.Code -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    phone.codes.forEach { c -> FilterChip(s.name == c.name, { stop = StopMethod.Code(c.name) }, { Text(c.name) }) }
                    AssistChip({ onClose(); ui.go(Place.Learn(code = true)) }, { Text(stringResource(R.string.add_code)) })
                }
                is StopMethod.Thing -> {
                    Hint(R.string.stop_object_hint)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { ObjectCategories.ids.forEach { o -> FilterChip(s.category == o, { stop = StopMethod.Thing(o) }, { Text(ObjectCategories.displayName(o)) }) } }
                }
                is StopMethod.Items -> {
                    Hint(R.string.stop_items_hint)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        phone.items.forEach { i -> FilterChip(i.name in s.names, { stop = StopMethod.Items(if (i.name in s.names) s.names - i.name else s.names + i.name) }, { Text(i.name) }) }
                        AssistChip({ onClose(); ui.go(Place.Learn(code = false)) }, { Text(stringResource(R.string.add_item)) })
                    }
                }
                else -> Unit
            }
            Text(stringResource(R.string.sound), style = MaterialTheme.typography.titleSmall)
            SoundPicker(sound) { sound = it }
            Text(stringResource(R.string.snooze), style = MaterialTheme.typography.titleSmall)
            Stepper(snooze, 0..60, if (snooze == 0) stringResource(R.string.snooze_off) else stringResource(R.string.minutes, snooze)) { snooze = it }
            if (stamps.any { it.second.repeater != null }) {
                Text(stringResource(R.string.ring_days), style = MaterialTheme.typography.titleSmall)
                Hint(R.string.ring_days_hint)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
                    DayOfWeek.entries.forEach { d -> FilterChip(days.isEmpty() || d in days, { days = (days.ifEmpty { DayOfWeek.entries.toSet() }).let { if (d in it) it - d else it + d } }, { Text(d.getDisplayName(TextStyle.SHORT, locale)) }) }
                }
            }
        }
        val complete = !on || stop.text.let { StopMethod.parse(it) != null }
        if (!complete) Text(stringResource(if (stop is StopMethod.Code) R.string.choose_code else R.string.choose_item), color = MaterialTheme.colorScheme.error)
        Button({
            onSave { e ->
                // Write only what differs from the settings, so the org file stays short.
                e.withHeadline(tags = if (on) (e.tags + AppTags.ALARM).distinct() else e.tags - AppTags.ALARM)
                    .withProperty(AppTags.ALARM_OFF, null)
                    .withProperty(AppTags.ALARM_AT, at.takeIf { on && stamps.size > 1 && it != stamps.first().first })
                    .withProperty(AppTags.ALARM_LEAD, AlarmPlan.formatLead(lead).takeIf { on && lead != listOf(0) })
                    .withProperty(AppTags.ALARM_DISMISS, stop.text.takeIf { on && stop != StopMethod.Button })
                    .withProperty(AppTags.ALARM_SOUND, sound.takeIf { on && it != defaults.sound })
                    .withProperty(AppTags.ALARM_SNOOZE, snooze.toString().takeIf { on && snooze != defaults.snoozeMinutes })
                    .withProperty(AppTags.ALARM_DAYS, AlarmPlan.formatDays(days).takeIf { on })
            }
        }, Modifier.fillMaxWidth(), enabled = complete) { Text(stringResource(R.string.save_alarm)) }
    }
}

@Composable
fun leadName(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.on_time)
    minutes % 1440 == 0 -> stringResource(R.string.early, unitName(TimeUnit.DAY, minutes / 1440))
    minutes % 60 == 0 -> stringResource(R.string.early, unitName(TimeUnit.HOUR, minutes / 60))
    else -> stringResource(R.string.early, stringResource(R.string.minutes, minutes))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LeadPicker(lead: List<Int>, onChange: (List<Int>) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    (listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080) + lead).distinct().sorted().forEach { m ->
        FilterChip(m in lead, { (if (m in lead) lead - m else (lead + m).sorted()).takeIf { it.isNotEmpty() }?.let(onChange) }, { Text(leadName(m)) })
    }
}

/** Chooses a notebook, and a heading in it if the user wants one. */
@Composable
fun MoveSheet(ref: EntryRef?, onClose: () -> Unit, onPick: (String, EntryRef?) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var typed by remember { mutableStateOf("") }
    Sheet(stringResource(R.string.move_to), onClose) {
        OutlinedTextField(typed, { typed = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.find_place)) }, singleLine = true)
        var shown = 0
        books.filterNot { it.isArchive }.forEach { n ->
            if (typed.isBlank() || n.label.contains(typed, true)) TextButton({ onPick(n.name, null) }) { Text(n.label, style = MaterialTheme.typography.titleMedium) }
            n.doc.entries.forEachIndexed { i, e ->
                if (shown < 60 && (if (typed.isBlank()) e.level == 1 && e.state == null else e.title.contains(typed, true))) {
                    val target = n.ref(i)
                    if (target != ref) { shown++; TextButton({ onPick(n.name, target) }, Modifier.padding(start = 16.dp)) { Text(target.path.joinToString(" › ") { plain(it) } + if (typed.isBlank()) "" else " (${n.label})") } }
                }
            }
        }
    }
}
