package com.collintfr.reorgz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.work.TaskWorker
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

/** How often a task runs, such as "Every day at 7:00" or "Weekdays at 7:00". */
@Composable
fun taskTimes(t: ScheduledTask): String {
    val stamp = t.stamp() ?: return ""
    val clock = Notifications.clock(stamp.start)
    val r = stamp.repeater ?: return stringResource(R.string.day_at, shortDay(stamp.date), clock)
    if (r.unit == TimeUnit.HOUR) return repeatText(r)
    val daily = r.unit == TimeUnit.DAY && r.value == 1
    val often = if (daily && t.days.isNotEmpty()) dayNames(t.days) else if (r.unit == TimeUnit.WEEK) repeatText(r) + ", " + dayNames(setOf(stamp.date.dayOfWeek)) else repeatText(r) + if (t.days.isEmpty()) "" else ", " + dayNames(t.days)
    return stringResource(R.string.day_at, often, clock)
}

/** Everything that Thoughty does on its own at set times. */
@Composable
fun TasksScreen() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    var editing by remember { mutableStateOf<ScheduledTask?>(null) }
    fun save(change: TaskChange) { ui.graph.settings.update { it.copy(tasks = tasksWith(it.tasks, change)) }; ui.graph.timers.arm() }
    fun new(name: String = "", prompt: String = "", every: Repeater? = Repeater(RepeatKind.NEXT_FUTURE, 1, TimeUnit.DAY, null), at: LocalTime = LocalTime.of(8, 0), day: DayOfWeek? = null): ScheduledTask {
        val now = LocalDateTime.now()
        var date = LocalDate.now()
        while (date.atTime(at) <= now || day != null && date.dayOfWeek != day) date = date.plusDays(1)
        return ScheduledTask("task-" + UUID.randomUUID(), name, prompt, at = dateStamp(date).copy(time = at, repeater = every).toString().trim('<', '>'), days = emptySet(), on = true, made = now, last = null)
    }
    editing?.let { t -> TaskSheet(t, settings.tasks.any { it.id == t.id }, { editing = null }, ::save) }
    Page(stringResource(R.string.scheduled_tasks), fab = { AddButton(R.string.new_task) { editing = new() } }) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Hint(R.string.scheduled_tasks_hint, Modifier.padding(vertical = 4.dp)) }
            if (settings.thoughty.model.isBlank()) item { Button({ ui.go(Place.ThoughtySetup) }) { Text(stringResource(R.string.set_up_thoughty)) } }
            items(settings.tasks.size, { settings.tasks[it].id }) { i -> TaskRow(settings.tasks[i], { editing = settings.tasks[i] }) { on -> save(TaskChange(settings.tasks[i].turn(on, LocalDateTime.now()), removes = false, replaces = false)) } }
            item {
                Surface({ ui.go(Place.ThoughtySetup) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.reviews), style = MaterialTheme.typography.titleMedium)
                        val s = settings.thoughty
                        Hint(if (s.reviewEveryDays == 0) stringResource(R.string.reviews_off) else stringResource(R.string.day_at, repeatText(Repeater(RepeatKind.NEXT_FUTURE, s.reviewEveryDays, TimeUnit.DAY, null)), Notifications.clock(LocalDate.now().atTime(s.reviewHour, 0))))
                    }
                }
            }
            if (settings.tasks.isEmpty()) {
                item { Text(stringResource(R.string.task_ideas), Modifier.padding(top = 16.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall) }
                val day = Repeater(RepeatKind.NEXT_FUTURE, 1, TimeUnit.DAY, null)
                val week = Repeater(RepeatKind.NEXT_FUTURE, 1, TimeUnit.WEEK, null)
                items(3) { i ->
                    val name = stringResource(listOf(R.string.idea_morning, R.string.idea_week, R.string.idea_inbox)[i])
                    val prompt = stringResource(listOf(R.string.idea_morning_text, R.string.idea_week_text, R.string.idea_inbox_text)[i])
                    Surface({ editing = when (i) { 0 -> new(name, prompt, day, LocalTime.of(7, 0)); 1 -> new(name, prompt, week, LocalTime.of(17, 0), DayOfWeek.SUNDAY); else -> new(name, prompt, day, LocalTime.of(20, 0)) } }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.padding(16.dp)) { Text(name); Hint(prompt) }
                    }
                }
            }
            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

@Composable
private fun TaskRow(t: ScheduledTask, onOpen: () -> Unit, onTurn: (Boolean) -> Unit) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surfaceContainer) {
    Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(t.name, style = MaterialTheme.typography.titleMedium)
            Text(taskTimes(t), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Hint(t.next()?.let { stringResource(R.string.next_run, shortTime(it)) } ?: t.last?.takeIf { t.on }?.let { stringResource(R.string.last_run, shortTime(it)) } ?: stringResource(R.string.task_off))
        }
        val name = stringResource(R.string.turn_task, t.name)
        Switch(t.on && t.next() != null, onTurn, Modifier.semantics { contentDescription = name }, enabled = t.next() != null || !t.on)
    }
}

fun shortTime(at: LocalDateTime): String = shortDay(at.toLocalDate()) + ", " + Notifications.clock(at)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskSheet(task: ScheduledTask, isOld: Boolean, onClose: () -> Unit, onSave: (TaskChange) -> Unit) {
    val ui = LocalUi.current
    val today = LocalDate.now()
    var name by remember { mutableStateOf(task.name) }
    var prompt by remember { mutableStateOf(task.prompt) }
    var stamp by remember { mutableStateOf(task.stamp() ?: dateStamp(today).copy(time = LocalTime.of(8, 0))) }
    var days by remember { mutableStateOf(task.days) }
    var picking by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    when (picking) {
        "day" -> DayDialog(stamp.date, { picking = "" }) { stamp = stamp.copy(date = it) }
        "time" -> TimeDialog(stamp.time ?: LocalTime.of(8, 0), { picking = "" }) { stamp = stamp.copy(time = it) }
    }
    if (removing) return Ask(stringResource(R.string.delete_task_title), stringResource(R.string.delete_task_text), R.string.delete, { removing = false }) { onSave(TaskChange(task, removes = true, replaces = false)); onClose() }
    val made = ScheduledTask(task.id, name.trim(), prompt.trim(), stamp.toString().trim('<', '>'), days, on = true, made = LocalDateTime.now(), last = null)
    Sheet(stringResource(if (isOld) R.string.scheduled_task else R.string.new_task), onClose) {
        Field(R.string.name, name) { name = it }
        Field(R.string.task_prompt, prompt, R.string.task_prompt_hint, lines = 3) { prompt = it }
        Text(stringResource(R.string.how_often), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            fun set(value: Int, unit: TimeUnit?, only: Set<DayOfWeek> = emptySet()) { stamp = stamp.copy(repeater = unit?.let { Repeater(RepeatKind.NEXT_FUTURE, value, it, null) }); days = only }
            val r = stamp.repeater
            FilterChip(r == null, { set(1, null) }, { Text(stringResource(R.string.once)) })
            FilterChip(r?.unit == TimeUnit.HOUR, { set(1, TimeUnit.HOUR) }, { Text(stringResource(R.string.every_hour)) })
            FilterChip(r?.unit == TimeUnit.DAY && days != WEEKDAYS, { set(1, TimeUnit.DAY) }, { Text(stringResource(R.string.every_day)) })
            FilterChip(r?.unit == TimeUnit.DAY && days == WEEKDAYS, { set(1, TimeUnit.DAY, WEEKDAYS) }, { Text(stringResource(R.string.weekdays)) })
            FilterChip(r?.unit == TimeUnit.WEEK, { set(1, TimeUnit.WEEK) }, { Text(stringResource(R.string.every_week)) })
            FilterChip(r?.unit == TimeUnit.MONTH, { set(1, TimeUnit.MONTH) }, { Text(stringResource(R.string.every_month)) })
        }
        stamp.repeater?.let { r -> Stepper(r.value, 1..60, repeatText(r)) { stamp = stamp.copy(repeater = r.copy(value = it)) } }
        Row2 {
            AssistChip({ picking = "day" }, { Text(if (stamp.repeater == null) shortDay(stamp.date) else stringResource(R.string.from_day, shortDay(stamp.date))) })
            AssistChip({ picking = "time" }, { Text(Notifications.clock(stamp.start)) })
        }
        val next = made.next()
        val isFull = made.name.isNotEmpty() && made.prompt.isNotEmpty()
        // An edit keeps the task on or off.
        val saved = made.copy(on = task.on)
        if (next == null) Text(stringResource(R.string.task_past), color = MaterialTheme.colorScheme.error) else Hint(stringResource(R.string.next_run, shortTime(next)))
        Row2 {
            Button({ onSave(TaskChange(saved, removes = false, replaces = false)); onClose() }, enabled = next != null && isFull) { Text(stringResource(R.string.save_task)) }
            if (isOld) {
                OutlinedButton({ onSave(TaskChange(saved, removes = false, replaces = false)); TaskWorker.start(ui.context, saved); ui.say(R.string.task_started); onClose() }, enabled = isFull) { Text(stringResource(R.string.run_now)) }
                TextButton({ removing = true }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
