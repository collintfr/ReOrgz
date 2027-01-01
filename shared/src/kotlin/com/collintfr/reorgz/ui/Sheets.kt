package com.collintfr.reorgz.ui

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayDialog(start: LocalDate, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(start.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
    DatePickerDialog(onClose, { TextButton({ state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; onClose() }) { Text(stringResource(R.string.use_date)) } }, dismissButton = { Cancel(onClose) }) { DatePicker(state) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(start: LocalTime, onClose: () -> Unit, onPick: (LocalTime) -> Unit) {
    val state = rememberTimePickerState(start.hour, start.minute)
    AlertDialog(onClose, { TextButton({ onPick(LocalTime.of(state.hour, state.minute)); onClose() }) { Text(stringResource(R.string.use_time)) } }, dismissButton = { Cancel(onClose) }, text = { TimePicker(state) })
}

@Composable
fun unitName(unit: TimeUnit, count: Int): String = pluralStringResource(
    when (unit) { TimeUnit.HOUR -> R.plurals.hours; TimeUnit.DAY -> R.plurals.days; TimeUnit.WEEK -> R.plurals.weeks; TimeUnit.MONTH -> R.plurals.months; TimeUnit.YEAR -> R.plurals.years }, count, count,
)

@Composable
fun repeatText(r: Repeater): String = if (r.value == 1) stringResource(
    when (r.unit) { TimeUnit.HOUR -> R.string.every_hour; TimeUnit.DAY -> R.string.every_day; TimeUnit.WEEK -> R.string.every_week; TimeUnit.MONTH -> R.string.every_month; TimeUnit.YEAR -> R.string.every_year },
) else stringResource(R.string.every_n, unitName(r.unit, r.value))

/** A date in words: its day, its time and how often it repeats. */
@Composable
fun stampText(t: Timestamp): String = listOfNotNull(dayAndTime(t), t.repeater?.let { repeatText(it).lowercase() }).joinToString(", ")

@Composable
fun Stepper(value: Int, range: IntRange, label: String, step: Int = 1, onChange: (Int) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    Press(Icons.Default.Remove, R.string.less, enabled = value > range.first) { onChange((value - step).coerceAtLeast(range.first)) }
    Text(label)
    Press(Icons.Default.Add, R.string.more, enabled = value < range.last) { onChange((value + step).coerceAtMost(range.last)) }
}

/** Sets the start and due dates, and says in words what each choice does. */
@OptIn(ExperimentalMaterial3Api::class)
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
    fun day(date: LocalDate) = set(stamp?.copy(date = date) ?: dateStamp(date))

    when (picking) {
        "day" -> DayDialog(stamp?.date ?: today, { picking = "" }, ::day)
        "time" -> TimeDialog(stamp?.time ?: LocalTime.of(9, 0), { picking = "" }) { set((stamp ?: dateStamp(today)).copy(time = it, endTime = null)) }
        "until" -> DayDialog(until ?: today.plusMonths(3), { picking = "" }) { until = it }
    }

    Sheet(stringResource(R.string.when_title), onClose) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!due, { due = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.start_date)) }
            SegmentedButton(due, { due = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.due_date)) }
        }
        Hint(if (due) R.string.due_date_hint else R.string.start_date_hint)

        Chips {
            val saturday = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
            val monday = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            listOf(R.string.today to today, R.string.tomorrow to today.plusDays(1), R.string.this_weekend to saturday, R.string.next_week to monday).forEach { (name, date) ->
                Choice(stamp?.date == date, name) { day(date) }
            }
            Offer(R.string.pick_date) { picking = "day" }
        }
        if (stamp == null) Text(stringResource(R.string.no_date)) else {
            Row2 {
                Text(dayName(stamp.date, today), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton({ set(null) }) { Text(stringResource(R.string.remove_date)) }
            }
            Row2 {
                Offer(stamp.time?.let { clock(stamp.date.atTime(it)) } ?: stringResource(R.string.add_time)) { picking = "time" }
                if (stamp.time != null) TextButton({ set(stamp.copy(time = null, endTime = null)) }) { Text(stringResource(R.string.remove_time)) }
            }
            HorizontalDivider()
            RepeatPart(stamp, until, today, { set(it) }, { until = it }) { picking = "until" }
            if (due) {
                HorizontalDivider()
                val days = stamp.delay?.takeIf { it.unit == TimeUnit.DAY }?.value ?: warningDays()
                Label(R.string.show_early)
                Stepper(days, 0..90, pluralStringResource(R.plurals.days_before, days, days)) { set(stamp.copy(delay = if (it == warningDays()) null else Delay(false, it, TimeUnit.DAY))) }
            }
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(stringResource(R.string.org_text), style = MaterialTheme.typography.labelMedium)
                    Text((if (due) "DEADLINE: " else "SCHEDULED: ") + stamp, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        WideButton(R.string.save_dates) {
            val hasRepeat = start?.repeater != null || end?.repeater != null || entry.events.any { it.from.repeater != null }
            onSave { e -> e.withPlan(Plan.SCHEDULED, start).withPlan(Plan.DEADLINE, end).withRepeatUntil(until.takeIf { hasRepeat }) }
        }
    }
}

@Composable
private fun RepeatPart(stamp: Timestamp, until: LocalDate?, today: LocalDate, onChange: (Timestamp) -> Unit, onUntil: (LocalDate?) -> Unit, pickUntil: () -> Unit) {
    val r = stamp.repeater
    var custom by remember { mutableStateOf(r != null && (r.value > 1 && !(r.value == 2 && r.unit == TimeUnit.WEEK) || r.unit == TimeUnit.HOUR)) }
    fun repeat(value: Int, unit: TimeUnit) = onChange(stamp.copy(repeater = Repeater(r?.kind ?: RepeatKind.NEXT_FUTURE, value, unit, r?.habitLimit)))
    Label(R.string.repeat_question)
    Chips {
        Choice(r == null, R.string.never) { custom = false; onChange(stamp.copy(repeater = null)) }
        listOf(1 to TimeUnit.DAY, 1 to TimeUnit.WEEK, 2 to TimeUnit.WEEK, 1 to TimeUnit.MONTH, 1 to TimeUnit.YEAR).forEach { (n, u) ->
            Choice(!custom && r?.value == n && r.unit == u, repeatText(Repeater(RepeatKind.FROM_DATE, n, u, null))) { custom = false; repeat(n, u) }
        }
        Choice(custom, R.string.other) { custom = true; if (r == null) repeat(3, TimeUnit.DAY) }
    }
    if (r == null) return
    if (custom) {
        Stepper(r.value, 1..365, repeatText(r)) { repeat(it, r.unit) }
        Chips {
            (if (stamp.time != null) TimeUnit.entries else TimeUnit.entries - TimeUnit.HOUR).forEach { u -> Choice(r.unit == u, unitName(u, r.value).substringAfter(' ')) { repeat(r.value, u) } }
        }
    }

    Label(R.string.late_question, Modifier.padding(top = 8.dp))
    // Show real dates: the user finishes this one three days after the next one was due.
    val finish = stamp.shift(1).date.plusDays(3)
    Hint(stringResource(R.string.late_example, shortDay(stamp.date), shortDay(finish)))
    listOf(
        Triple(RepeatKind.NEXT_FUTURE, R.string.late_next, R.string.late_next_about), Triple(RepeatKind.FROM_DATE, R.string.late_every, R.string.late_every_about),
        Triple(RepeatKind.FROM_DONE, R.string.late_from_done, R.string.late_from_done_about),
    ).forEach { (kind, label, about) ->
        val next = stamp.copy(repeater = r.copy(kind = kind))
        Row(Modifier.fillMaxWidth().clickable { onChange(next) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(r.kind == kind, { onChange(next) })
            Column {
                Label(label)
                Text(stringResource(about), style = MaterialTheme.typography.bodyMedium)
                Hint(stringResource(R.string.next_one, shortDay(next.afterDone(finish.atTime(12, 0)).date)))
            }
        }
    }

    Label(R.string.ends_question, Modifier.padding(top = 8.dp))
    Row2 {
        Choice(until == null, R.string.never) { onUntil(null) }
        Choice(until != null, until?.let { stringResource(R.string.last_date, shortDay(it, today)) } ?: stringResource(R.string.pick_last_date)) { pickUntil() }
    }
    if (until != null) Hint(if (until < stamp.date) R.string.ends_too_early else R.string.ends_hint)

    val next = nextDates(stamp, until)
    Label(R.string.next_dates, Modifier.padding(top = 8.dp))
    Text(next.joinToString("\n") { dayAndTime(it) })
}

@Composable
private fun tagAction(tag: String): String? = when (tag) {
    ORG.alarm -> stringResource(R.string.tag_alarm)
    ORG.notify -> stringResource(R.string.tag_notify)
    ORG.nag -> stringResource(R.string.tag_nag)
    ORG.silent -> stringResource(R.string.tag_silent)
    else -> null
}

@Composable
fun TagSheet(start: List<String>, onClose: () -> Unit, onSave: (List<String>) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var tags by remember { mutableStateOf(start) }
    var typed by remember { mutableStateOf("") }
    val recent = remember { ui.graph.settings.value.recentTags - ORG.tags.toSet() }
    val clean = cleanTag(typed)
    fun toggle(tag: String) { tags = if (tag in tags) tags - tag else tags + tag; typed = "" }

    Sheet(stringResource(R.string.set_tags), onClose) {
        if (tags.isNotEmpty()) Chips {
            tags.forEach { t -> InputChip(true, { toggle(t) }, { Text(t) }, trailingIcon = { Icon(Icons.Default.Close, stringResource(R.string.remove_tag, t)) }) }
        }
        OutlinedTextField(
            typed, { v -> if (v.endsWith(" ") || v.endsWith("\n")) cleanTag(v)?.let { tags = (tags + it).distinct(); typed = "" } else typed = v },
            Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.find_or_add_tag)) }, singleLine = true,
        )
        val matches = remember(books, typed) { rankTags(books, recent, typed) - ORG.tags.toSet() }.filter { it !in tags }
        if (clean != null && matches.none { it.equals(clean, true) } && clean !in tags) AssistChip({ toggle(clean) }, { Text(stringResource(R.string.add_tag, clean)) }, leadingIcon = { Icon(Icons.Default.Add, null) })
        val recentMatches = if (typed.isBlank()) matches.filter { it in recent }.take(8) else emptyList()
        for ((name, some) in listOf(R.string.recent_tags to recentMatches, R.string.common_tags to (matches - recentMatches.toSet()).take(24))) if (some.isNotEmpty()) {
            Label(name)
            Chips { some.forEach { t -> Choice(false, t) { toggle(t) } } }
        }
        if (typed.isBlank()) {
            Label(R.string.action_tags)
            ORG.tags.forEach { t ->
                Row(Modifier.fillMaxWidth().clickable { toggle(t) }, Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Choice(t in tags, t) { toggle(t) }
                    Hint(tagAction(t).orEmpty(), Modifier.weight(1f))
                }
            }
        }
        WideButton(R.string.save_tags) { onSave(tags) }
    }
}

@Composable
fun wayName(way: StopMethod): String = stringResource(when (way) { StopMethod.Slider -> R.string.stop_slider; StopMethod.Numbers -> R.string.stop_numbers; else -> R.string.stop_reason })

/** The sounds of an alarm, in the order that the user sees them. */
val SOUNDS = linkedMapOf(
    "gentle_guitar" to R.string.sound_guitar, "kalimba" to R.string.sound_kalimba, "classic_alarm" to R.string.sound_classic,
    "alarm_clock" to R.string.sound_clock, "air_horn" to R.string.sound_horn, "rooster" to R.string.sound_rooster,
)

@Composable
fun soundName(id: String): String = SOUNDS[id]?.let { stringResource(it) } ?: id

@Composable
fun SoundPicker(value: String, onChange: (String) -> Unit) {
    val ui = LocalUi.current
    var playing by remember { mutableStateOf<AutoCloseable?>(null) }
    fun quiet() { playing?.close(); playing = null }
    DisposableEffect(Unit) { onDispose { quiet() } }
    Row2 {
        Chips(Modifier.weight(1f)) {
            SOUNDS.keys.forEach { s -> Choice(value == s, soundName(s)) { quiet(); onChange(s) } }
        }
        if (ui.graph.device.playsSounds) Press(if (playing == null) Icons.Default.PlayArrow else Icons.Default.Stop, if (playing == null) R.string.play_sound else R.string.stop_sound) {
            if (playing != null) quiet() else playing = ui.graph.device.play(value) { quiet() }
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
    var on by remember { mutableStateOf(ORG.alarm in entry.tags || stamps.isNotEmpty()) }
    var at by remember { mutableStateOf(entry.property(ORG.alarmAt) ?: stamps.firstOrNull()?.first ?: "deadline") }
    var lead by remember { mutableStateOf(parseLead(entry.property(ORG.alarmLead)).ifEmpty { listOf(0) }) }
    var stop by remember { mutableStateOf(stopMethod(entry.property(ORG.alarmDismiss)) ?: StopMethod.Button) }
    var sound by remember { mutableStateOf(entry.property(ORG.alarmSound) ?: defaults.sound) }
    var snooze by remember { mutableStateOf(entry.property(ORG.alarmSnooze)?.toIntOrNull() ?: defaults.snoozeMinutes) }
    var days by remember { mutableStateOf(parseDays(entry.property(ORG.alarmDays))) }
    var lock by remember { mutableIntStateOf(lockMinutes(entry)) }

    Sheet(stringResource(R.string.set_alarm), onClose) {
        if (stamps.isEmpty()) Trouble(R.string.alarm_needs_date)
        Toggle(R.string.ring_alarm, on) { on = it }
        if (on) {
            if (stamps.size > 1) {
                Label(R.string.ring_at)
                Chips {
                    stamps.forEach { (id, s) ->
                        Choice(at == id, stringResource(when (id) { "deadline" -> R.string.due_when; "scheduled" -> R.string.starts_when; else -> R.string.event_when }, dayAndTime(s, " "))) { at = id }
                    }
                    Choice(at == "all", R.string.every_date) { at = "all" }
                }
            }
            val chosen = stamps.firstOrNull { it.first == at }?.second ?: stamps.firstOrNull()?.second
            if (chosen != null && chosen.time == null) Hint(stringResource(R.string.alarm_all_day, clock(chosen.date.atTime(defaults.allDayTime))))
            Label(R.string.how_early)
            LeadPicker(lead) { lead = it }

            Label(R.string.how_to_stop)
            Chips {
                Choice(stop == StopMethod.Button, R.string.stop_button) { stop = StopMethod.Button }
                // Only the phone can learn a new code or item.
                if (isPhone() || phone.codes.isNotEmpty() || stop is StopMethod.Code) Choice(stop is StopMethod.Code, R.string.stop_code) { stop = StopMethod.Code(phone.codes.firstOrNull()?.name ?: "") }
                Choice(stop is StopMethod.Thing, R.string.stop_object) { stop = StopMethod.Thing("toothbrush") }
                if (isPhone() || phone.items.isNotEmpty() || stop is StopMethod.Items) Choice(stop is StopMethod.Items, R.string.stop_items) { stop = StopMethod.Items(listOfNotNull(phone.items.firstOrNull()?.name)) }
                listOf(StopMethod.Slider, StopMethod.Numbers, StopMethod.WrittenReason).forEach { w -> Choice(stop == w, wayName(w)) { stop = w } }
            }
            when (val s = stop) {
                is StopMethod.Code -> Chips {
                    phone.codes.forEach { c -> Choice(s.name == c.name, c.name) { stop = StopMethod.Code(c.name) } }
                    if (isPhone()) Offer(R.string.add_code) { onClose(); ui.go(Place.Learn(code = true)) }
                }
                is StopMethod.Thing -> {
                    Hint(R.string.stop_object_hint)
                    Chips { cameraThings().forEach { o -> Choice(s.category == o, thingName(o)) { stop = StopMethod.Thing(o) } } }
                }
                is StopMethod.Items -> {
                    Hint(R.string.stop_items_hint)
                    Chips {
                        phone.items.forEach { i -> Choice(i.name in s.names, i.name) { stop = StopMethod.Items(if (i.name in s.names) s.names - i.name else s.names + i.name) } }
                        if (isPhone()) Offer(R.string.add_item) { onClose(); ui.go(Place.Learn(code = false)) }
                    }
                }
                else -> Unit
            }
            Label(R.string.sound)
            SoundPicker(sound) { sound = it }
            Label(R.string.snooze)
            Stepper(snooze, 0..60, if (snooze == 0) stringResource(R.string.snooze_off) else stringResource(R.string.minutes, snooze)) { snooze = it }
            Label(R.string.lock_ring)
            Hint(R.string.lock_ring_hint)
            Chips {
                (listOf(0, 60, 120, 180, 360, 720) + lock).distinct().sorted().forEach { m ->
                    Choice(lock == m, if (m == 0) stringResource(R.string.no_lock) else if (m % 60 == 0) unitName(TimeUnit.HOUR, m / 60) else stringResource(R.string.minutes, m)) { lock = m }
                }
            }
            if (stamps.any { it.second.repeater != null }) {
                Label(R.string.ring_days)
                Hint(R.string.ring_days_hint)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { d -> Choice(days.isEmpty() || d in days, shortName(d)) { days = (days.ifEmpty { DayOfWeek.entries.toSet() }).let { if (d in it) it - d else it + d } } }
                }
            }
        }
        val complete = !on || stop.text().let { stopMethod(it) != null }
        if (!complete) Trouble(if (stop is StopMethod.Code) R.string.choose_code else R.string.choose_item)
        WideButton(R.string.save_alarm, complete) {
            onSave { e ->
                // Write only what differs from the settings, so the org file stays short.
                e.withTags(if (on) (e.tags + ORG.alarm).distinct() else e.tags - ORG.alarm)
                    .withProperty(ORG.alarmOff, null)
                    .withProperty(ORG.alarmSkip, null)
                    .withProperty(ORG.alarmLock, formatLead(listOf(lock)).takeIf { on && lock > 0 })
                    .withProperty(ORG.alarmAt, at.takeIf { on && stamps.size > 1 && it != stamps.first().first })
                    .withProperty(ORG.alarmLead, formatLead(lead).takeIf { on && lead != listOf(0) })
                    .withProperty(ORG.alarmDismiss, stop.text().takeIf { on && stop != StopMethod.Button })
                    .withProperty(ORG.alarmSound, sound.takeIf { on && it != defaults.sound })
                    .withProperty(ORG.alarmSnooze, snooze.toString().takeIf { on && snooze != defaults.snoozeMinutes })
                    .withProperty(ORG.alarmDays, formatDays(days).takeIf { on })
            }
        }
    }
}

@Composable
fun leadName(minutes: Int): String = when {
    minutes == 0 -> stringResource(R.string.on_time)
    minutes % 1440 == 0 -> stringResource(R.string.early, unitName(TimeUnit.DAY, minutes / 1440))
    minutes % 60 == 0 -> stringResource(R.string.early, unitName(TimeUnit.HOUR, minutes / 60))
    else -> stringResource(R.string.early, stringResource(R.string.minutes, minutes))
}

@Composable
fun LeadPicker(lead: List<Int>, onChange: (List<Int>) -> Unit) = Chips {
    (listOf(0, 5, 10, 15, 30, 60, 120, 1440, 2880, 10080) + lead).distinct().sorted().forEach { m ->
        Choice(m in lead, leadName(m)) { (if (m in lead) lead - m else (lead + m).sorted()).takeIf { it.isNotEmpty() }?.let(onChange) }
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
        books.filterNot { it.isArchive() }.forEach { n ->
            if (typed.isBlank() || n.label().contains(typed, true)) TextButton({ onPick(n.name, null) }) { Text(n.label(), style = MaterialTheme.typography.titleMedium) }
            val entries = remember(n) { n.doc.entries().zip(n.refs()) }
            entries.forEach { (e, target) ->
                if (shown < 60 && (if (typed.isBlank()) e.level == 1 && e.state == null else e.title.contains(typed, true))) {
                    if (target != ref) { shown++; TextButton({ onPick(n.name, target) }, Modifier.padding(start = 16.dp)) { Text(target.path.joinToString(" › ") { plain(it) } + if (typed.isBlank()) "" else " (${n.label()})") } }
                }
            }
        }
    }
}
