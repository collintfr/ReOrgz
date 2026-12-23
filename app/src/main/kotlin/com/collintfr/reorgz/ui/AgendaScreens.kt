package com.collintfr.reorgz.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Query
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.AgendaItem
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.Notice
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

@Composable
fun SyncButton() {
    val ui = LocalUi.current
    val running by ui.graph.syncer.running.collectAsState()
    val data by ui.graph.syncData.flow.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    if (!settings.webDav.on && !settings.git.on && !settings.syncthing.on) return
    val trouble = data.conflicts.isNotEmpty() || data.deletesWaiting > 0 || data.health.values.any { it.notice(System.currentTimeMillis()) != Notice.NONE }
    if (running != null) Box(Modifier.size(48.dp).clickable { ui.go(Place.Sync) }, Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
    else Press(if (trouble) Icons.Default.SyncProblem else Icons.Default.Sync, R.string.sync, if (trouble) MaterialTheme.colorScheme.error else Color.Unspecified) { ui.go(Place.Sync) }
}

@Composable
fun AddButton(onClick: () -> Unit) = FloatingActionButton(onClick) { Icon(Icons.Default.Add, stringResource(R.string.new_note)) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AgendaScreen(capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val missing by ui.graph.notes.missing.collectAsState()
    var search by rememberSaveable { mutableStateOf("") }
    val today = LocalDate.now()
    val days = remember(books, search, today, settings.agendaDays) { Agenda.build(books, today, settings.agendaDays, today, search.takeIf { it.isNotEmpty() }?.let { Query.parse(it) }) }
    Page(
        stringResource(R.string.agenda), back = false, fab = { AddButton { capture(Capture()) } },
        actions = { SyncButton(); Press(Icons.Default.Search, R.string.search) { ui.go(Place.Search()) }; Press(Icons.Default.Settings, R.string.settings) { ui.go(Place.Settings) } },
    ) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            if (missing) item { TextButton({ ui.go(Place.PickFolder) }) { Text(stringResource(R.string.check_files), color = MaterialTheme.colorScheme.error) } }
            if (settings.searches.isNotEmpty()) item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    FilterChip(search.isEmpty(), { search = "" }, { Text(stringResource(R.string.all)) })
                    settings.searches.forEach { s -> FilterChip(search == s.query, { search = s.query }, { Text(s.name) }) }
                }
            }
            days.forEach { (day, items) ->
                if (items.isEmpty() && day != today) return@forEach
                stickyHeader(day.toString()) {
                    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                        Text(dayName(day, today), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleSmall)
                    }
                }
                if (items.isEmpty()) item { Text(stringResource(R.string.nothing_today), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                items(items.size, { "${day}${items[it].ref.handle}${items[it].kind}${items[it].time}" }) { i ->
                    val item = items[i]
                    EntryRow(item.entry, item.ref, agendaNote(item), item.daysLate > 0, { Spacer(Modifier.width(4.dp)) })
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

enum class Span { MONTH, WEEK, DAY }

/** Knows where each day is on the screen, so the user can drop a task on it. */
private class Drag {
    val days = mutableStateMapOf<LocalDate, Rect>()
    var item by mutableStateOf<AgendaItem?>(null)
    var at by mutableStateOf(Offset.Zero)
    val target: LocalDate? get() = if (item == null) null else days.entries.firstOrNull { it.value.contains(at) }?.key
}

@Composable
fun CalendarScreen(start: LocalDate?, capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val today = LocalDate.now()
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    var dayText by rememberSaveable { mutableStateOf((start ?: today).toString()) }
    val day = LocalDate.parse(dayText)
    val drag = remember { Drag() }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    var origin by remember { mutableStateOf(Offset.Zero) }

    fun weekStart(d: LocalDate) = d.minusDays((if (settings.weekStartsMonday) d.dayOfWeek.value - 1 else d.dayOfWeek.value % 7).toLong())
    val month = YearMonth.from(day)
    val first = when (span) { Span.MONTH -> weekStart(month.atDay(1)); Span.WEEK -> weekStart(day); Span.DAY -> day }
    val weeks = ((month.atEndOfMonth().toEpochDay() - first.toEpochDay()) / 7 + 1).toInt()
    val count = when (span) { Span.MONTH -> weeks * 7; Span.WEEK -> 7; Span.DAY -> 1 }
    val days = remember(books, first, count, today) { Agenda.build(books, first, count, today, everyDate = true, showDone = true) }
    fun go(step: Long) { drag.days.clear(); dayText = when (span) { Span.MONTH -> day.plusMonths(step); Span.WEEK -> day.plusWeeks(step); Span.DAY -> day.plusDays(step) }.toString() }
    fun drop() {
        val item = drag.item
        val to = drag.target
        drag.item = null
        if (item != null && to != null && to != item.day) ui.run {
            ui.graph.actions.reschedule(item.ref, item.kind, item.day, to)
            ui.sayWithUndo(R.string.moved_to_day, shortDay(to))
        }
    }

    Page(
        when (span) { Span.MONTH -> month.format(DateTimeFormatter.ofPattern("MMMM yyyy")); Span.WEEK -> stringResource(R.string.week_of, shortDay(first)); Span.DAY -> shortDay(day) },
        back = false, fab = { AddButton { capture(Capture(day = day)) } },
        actions = {
            Press(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.earlier) { go(-1) }
            TextButton({ dayText = today.toString() }) { Text(stringResource(R.string.today)) }
            Press(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.later) { go(1) }
        },
    ) { space ->
        Box(Modifier.fillMaxSize().padding(space).onGloballyPositioned { origin = it.positionInRoot() }) {
            Column(Modifier.fillMaxSize()) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                    listOf(Span.MONTH to R.string.month, Span.WEEK to R.string.week, Span.DAY to R.string.day).forEachIndexed { i, (s, name) ->
                        SegmentedButton(span == s, { drag.days.clear(); span = s }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(stringResource(name)) }
                    }
                }
                when (span) {
                    Span.MONTH -> {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                            repeat(7) { Text(first.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, locale), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
                        }
                        repeat(weeks) { w ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                                repeat(7) { d ->
                                    val date = first.plusDays(w * 7L + d)
                                    MonthCell(date, days.getValue(date), date == day, date == today, YearMonth.from(date) == month, drag, Modifier.weight(1f)) { dayText = date.toString() }
                                }
                            }
                        }
                        Text(dayName(day, today), Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            val items = days[day].orEmpty()
                            if (items.isEmpty()) Text(stringResource(R.string.agenda_empty), Modifier.padding(16.dp))
                            items.forEach { Draggable(it, drag, ::drop) { EntryRow(it.entry, it.ref, agendaNote(it), longPress = false) } }
                            if (items.isNotEmpty()) Hint(R.string.drag_hint, Modifier.padding(16.dp))
                            Spacer(Modifier.height(80.dp))
                        }
                    }
                    Span.WEEK -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        repeat(7) { d ->
                            val date = first.plusDays(d.toLong())
                            DropDay(date, drag) {
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Column(Modifier.width(56.dp).clickable { dayText = date.toString(); span = Span.DAY }.padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        val color = if (date == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                        Text(date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale), color = color, style = MaterialTheme.typography.labelMedium)
                                        Text(date.dayOfMonth.toString(), color = color, style = MaterialTheme.typography.titleLarge)
                                    }
                                    Column(Modifier.weight(1f).heightIn(min = 56.dp)) { days.getValue(date).forEach { Draggable(it, drag, ::drop) { EntryRow(it.entry, it.ref, agendaNote(it), longPress = false) } } }
                                }
                            }
                        }
                        Hint(R.string.drag_hint, Modifier.padding(16.dp))
                        Spacer(Modifier.height(80.dp))
                    }
                    Span.DAY -> DayHours(days.getValue(day))
                }
            }
            drag.item?.let { item ->
                Surface(Modifier.offset { IntOffset((drag.at.x - origin.x).toInt() - 80, (drag.at.y - origin.y).toInt() - 120) }, RoundedCornerShape(12.dp), MaterialTheme.colorScheme.primaryContainer, shadowElevation = 8.dp) {
                    Text(plain(item.entry.title), Modifier.padding(12.dp).width(160.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DropDay(date: LocalDate, drag: Drag, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val over = drag.target == date
    Box(modifier.onGloballyPositioned { drag.days[date] = it.boundsInRoot() }.background(if (over) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(8.dp))) { content() }
}

@Composable
private fun Draggable(item: AgendaItem, drag: Drag, onDrop: () -> Unit, content: @Composable () -> Unit) {
    var place by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.onGloballyPositioned { place = it.positionInRoot() }.pointerInput(item) {
            detectDragGesturesAfterLongPress(onDragStart = { drag.item = item; drag.at = place + it }, onDragEnd = onDrop, onDragCancel = { drag.item = null }) { change, move -> change.consume(); drag.at += move }
        },
    ) { content() }
}

@Composable
private fun MonthCell(date: LocalDate, items: List<AgendaItem>, chosen: Boolean, isToday: Boolean, inMonth: Boolean, drag: Drag, modifier: Modifier, onClick: () -> Unit) = DropDay(date, drag, modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(8.dp)).then(if (chosen) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(8.dp)) else Modifier).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(24.dp).background(if (isToday) colors.primary else Color.Transparent, CircleShape), Alignment.Center) {
            Text(date.dayOfMonth.toString(), color = if (isToday) colors.onPrimary else if (inMonth) colors.onSurface else colors.outline, style = MaterialTheme.typography.labelLarge)
        }
        val open = items.filter { !it.entry.isDone }
        open.take(2).forEach { Text(plain(it.entry.title), Modifier.fillMaxWidth(), if (it.isFuture || it.due >= LocalDate.now()) colors.primary else colors.error, maxLines = 1, overflow = TextOverflow.Clip, style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp))) }
        if (open.size > 2) Text("+${open.size - 2}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)))
    }
}

/** One day by the hour. Items with no time come first. */
@Composable
private fun ColumnScope.DayHours(items: List<AgendaItem>) = Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
    val (timed, whole) = items.partition { it.time != null }
    whole.forEach { EntryRow(it.entry, it.ref, agendaNote(it)) }
    val from = minOf(7, timed.minOfOrNull { it.time!!.hour } ?: 7)
    val to = maxOf(21, timed.maxOfOrNull { it.time!!.hour } ?: 21)
    for (hour in from..to) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).border(0.5.dp, MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Text(Notifications.clock(LocalDate.now().atTime(hour, 0)), Modifier.width(72.dp).padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Column(Modifier.weight(1f)) {
                timed.filter { it.time!!.hour == hour }.forEach { item -> EntryRow(item.entry, item.ref, agendaNote(item), lead = { if (AppTags.ALARM in item.entry.tags) Icon(Icons.Default.Alarm, stringResource(R.string.alarm), Modifier.size(18.dp), MaterialTheme.colorScheme.primary) }) }
            }
        }
    }
    Spacer(Modifier.height(80.dp))
}
