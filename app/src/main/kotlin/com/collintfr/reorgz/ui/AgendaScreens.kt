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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import com.collintfr.orgzly.Query
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.Agenda
import com.collintfr.reorgz.core.AgendaItem
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.DayPart
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.Notice
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.abs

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
    // Groups that the user opened or closed. "Repeating" starts closed on later days.
    var turned by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val page = remember(books, search, today, settings.agendaDays, settings.comingDays, settings.agendaDone) { Agenda.page(books, settings.agendaDays, today, settings.comingDays, search.takeIf { it.isNotEmpty() }?.let { Query.parse(it) }, settings.agendaDone) }
    val names = DayPart.entries.associateWith { stringResource(partName(it)) }
    Page(
        stringResource(R.string.agenda), back = false, fab = { AddButton { capture(Capture()) } },
        actions = { SyncButton(); Press(Icons.Default.Search, R.string.search) { ui.go(Place.Search()) }; Press(Icons.Default.Settings, R.string.settings) { ui.go(Place.Settings) } },
    ) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            if (missing) item { TextButton({ ui.go(Place.PickFolder) }) { Text(stringResource(R.string.check_files), color = MaterialTheme.colorScheme.error) } }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    if (settings.searches.isNotEmpty()) FilterChip(search.isEmpty(), { search = "" }, { Text(stringResource(R.string.all)) })
                    settings.searches.forEach { s -> FilterChip(search == s.query, { search = s.query }, { Text(s.name) }) }
                    ShowDone(settings.agendaDone) { on -> ui.graph.settings.update { it.copy(agendaDone = on) } }
                }
            }
            group("coming", { stringResource(R.string.coming_up) }, page.coming, settings.comingOpen, { ui.graph.settings.update { it.copy(comingOpen = !it.comingOpen) } })
            group("late", { stringResource(R.string.late) }, page.late, "late" !in turned, { turned = turned.turn("late") }, isLate = true)
            page.days.forEach { (day, parts) ->
                if (parts.isEmpty() && day != today) return@forEach
                stickyHeader(day.toString()) {
                    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                        Text(dayName(day, today), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                    }
                }
                if (parts.isEmpty()) item { Text(stringResource(R.string.nothing_today), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                parts.forEach { (part, items) ->
                    val key = "$day$part"
                    val startsOpen = day == today || part != DayPart.REPEATING
                    group(key, { names.getValue(part) }, items, startsOpen != (key in turned), { turned = turned.turn(key) })
                }
            }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/** The tick box for finished tasks. */
@Composable
private fun ShowDone(on: Boolean, onChange: (Boolean) -> Unit) = FilterChip(
    on, { onChange(!on) }, { Text(stringResource(R.string.show_done)) },
    leadingIcon = { Icon(if (on) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, null, Modifier.size(18.dp)) },
)

private fun List<String>.turn(key: String) = if (key in this) this - key else this + key

fun partName(part: DayPart): Int = when (part) { DayPart.NO_TIME -> R.string.part_no_time; DayPart.WITH_TIME -> R.string.part_with_time; DayPart.REPEATING -> R.string.part_repeating }

private enum class Piece { TOP, MIDDLE, END }

/** Draws one piece of the line that holds a group together. The pieces of all rows join into one bracket. */
@Composable
private fun Modifier.bracket(piece: Piece, isLate: Boolean): Modifier {
    val line = MaterialTheme.colorScheme.outline
    val back = LocalMarks.current.lateBack
    return drawBehind {
        val stroke = 1.5.dp.toPx()
        val x = 16.dp.toPx() + stroke / 2
        val right = size.width - 12.dp.toPx()
        val round = 10.dp.toPx()
        val hook = 12.dp.toPx()
        val y = when (piece) { Piece.TOP -> size.height / 2; Piece.MIDDLE -> 0f; Piece.END -> size.height - 10.dp.toPx() }
        if (isLate) when (piece) {
            Piece.TOP -> { drawRoundRect(back, Offset(x, y), Size(right - x, size.height - y + round), CornerRadius(round)) }
            Piece.MIDDLE -> drawRect(back, Offset(x, 0f), Size(right - x, size.height))
            Piece.END -> { drawRect(back, Offset(x, 0f), Size(right - x, (y - round).coerceAtLeast(0f))); drawRoundRect(back, Offset(x, y - 2 * round), Size(right - x, 2 * round), CornerRadius(round)) }
        }
        val path = Path()
        when (piece) {
            Piece.TOP -> { path.moveTo(x + hook, y); path.lineTo(x + round, y); path.quadraticTo(x, y, x, y + round); path.lineTo(x, size.height) }
            Piece.MIDDLE -> { path.moveTo(x, 0f); path.lineTo(x, size.height) }
            Piece.END -> { path.moveTo(x, 0f); path.lineTo(x, y - round); path.quadraticTo(x, y, x + round, y); path.lineTo(x + hook, y) }
        }
        drawPath(path, line, style = Stroke(stroke))
    }
}

/** A group of tasks with its name on top and a bracket at its side. */
private fun LazyListScope.group(key: String, name: @Composable () -> String, items: List<AgendaItem>, open: Boolean, onTurn: () -> Unit, isLate: Boolean = false) {
    if (items.isEmpty()) return
    item("$key-top", "top") {
        Row(Modifier.fillMaxWidth().clipToBounds().bracket(Piece.TOP, isLate).clickable(onClick = onTurn).padding(start = 32.dp, end = 20.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val back = if (isLate) LocalMarks.current.lateBack else MaterialTheme.colorScheme.background
            Row(Modifier.background(back, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                Text(name(), style = MaterialTheme.typography.titleSmall)
                if (!open || isLate) Text(items.size.toString(), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, stringResource(if (open) R.string.close_group else R.string.open_group), Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (open) items(items.size, { "$key${items[it].ref.handle}${items[it].kind}${items[it].time}" }, { "task" }) { i ->
        val item = items[i]
        val box = if (isLate) LocalMarks.current.lateRow else MaterialTheme.colorScheme.surfaceContainer
        Box(Modifier.fillMaxWidth().bracket(Piece.MIDDLE, isLate).padding(start = 26.dp, end = 20.dp, bottom = 6.dp)) { EntryRow(item.entry, item.ref, agendaNote(item), lines = 2, box = box) }
    }
    item("$key-end", "end") { Box(Modifier.fillMaxWidth().height(20.dp).clipToBounds().bracket(Piece.END, isLate)) }
}

enum class Span { MONTH, WEEK, DAY }

/** Knows where each day is on the screen, so the user can drop a task on it. */
private class Drag {
    val days = mutableStateMapOf<LocalDate, Rect>()
    var item by mutableStateOf<AgendaItem?>(null)
    var at by mutableStateOf(Offset.Zero)
    /** How far the finger went. A small shake isn't a move, so it never changes a date. */
    var moved = 0f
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
    val days = remember(books, first, count, today, settings.calendarDone) { Agenda.build(books, first, count, today, everyDate = true, showDone = settings.calendarDone) }
    fun go(step: Long) { drag.days.clear(); dayText = when (span) { Span.MONTH -> day.plusMonths(step); Span.WEEK -> day.plusWeeks(step); Span.DAY -> day.plusDays(step) }.toString() }
    val shake = with(LocalDensity.current) { 40.dp.toPx() }
    fun drop() {
        val item = drag.item
        val to = drag.target
        drag.item = null
        if (item != null && to != null && to != item.day && drag.moved > shake) ui.run {
            ui.graph.actions.reschedule(item.ref, item.kind, item.day, to)
            ui.sayWithUndo(R.string.moved_to_day, shortDay(to))
        }
    }

    val colors = remember(books) { books.associateBy { it.name } }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    if (picking) MonthPicker(month, { picking = false }) { m -> dayText = (if (m == YearMonth.from(today)) today else m.atDay(1)).toString() }
    // The month page lists each day that has a task, and the day that the user picked.
    val listed = if (span != Span.MONTH) emptyList() else (1..month.lengthOfMonth()).map { month.atDay(it) }.filter { days.getValue(it).isNotEmpty() || it == day }
    fun jump(to: LocalDate) {
        dayText = to.toString()
        if (YearMonth.from(to) != month) return
        val before = (1 until to.dayOfMonth).map { month.atDay(it) }.filter { days.getValue(it).isNotEmpty() }
        // Every day is one heading and its tasks, after the grid.
        scope.launch { withFrameNanos { }; list.animateScrollToItem(1 + before.sumOf { 1 + days.getValue(it).size }) }
    }
    @Composable fun Task(item: AgendaItem) = Draggable(item, drag, ::drop) {
        EntryRow(item.entry, item.ref, agendaNote(item), longPress = false, lines = 2, box = MaterialTheme.colorScheme.surfaceContainer, notebook = colors[item.ref.notebook])
    }
    @Composable fun Grid(live: Drag?) = Column(Modifier.padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { Text(first.plusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, locale), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
        }
        repeat(weeks) { w ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { d ->
                    val date = first.plusDays(w * 7L + d)
                    MonthCell(date, days.getValue(date), colors, date == day, date == today, YearMonth.from(date) == month, live, Modifier.weight(1f)) { jump(date) }
                }
            }
        }
    }

    Page(
        when (span) { Span.MONTH -> month.format(DateTimeFormatter.ofPattern("MMMM yyyy")); Span.WEEK -> stringResource(R.string.week_of, shortDay(first)); Span.DAY -> shortDay(day) },
        back = false, onTitle = { picking = true }, fab = { AddButton { capture(Capture(day = day)) } },
        actions = {
            Press(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.earlier) { go(-1) }
            TextButton({ if (span == Span.MONTH && YearMonth.from(today) == month) jump(today) else dayText = today.toString() }) { Text(stringResource(R.string.today)) }
            Press(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.later) { go(1) }
        },
    ) { space ->
        Box(Modifier.fillMaxSize().padding(space).onGloballyPositioned { origin = it.positionInRoot() }.swipe(span to day) { go(it) }) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        listOf(Span.MONTH to R.string.month, Span.WEEK to R.string.week, Span.DAY to R.string.day).forEachIndexed { i, (s, name) ->
                            SegmentedButton(span == s, { drag.days.clear(); span = s }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(stringResource(name), maxLines = 1) }
                        }
                    }
                    ShowDone(settings.calendarDone) { on -> drag.days.clear(); ui.graph.settings.update { it.copy(calendarDone = on) } }
                }
                when (span) {
                    Span.MONTH -> Box(Modifier.weight(1f)) {
                        LaunchedEffect(month) { list.scrollToItem(0) }
                        LazyColumn(Modifier.fillMaxSize(), list) {
                            item("grid") { Grid(null) }
                            listed.forEach { date ->
                                val items = days.getValue(date)
                                item("day$date") {
                                    Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, bottom = 6.dp)) {
                                        Text(dayName(date, today), color = if (date == day) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall)
                                        if (items.isEmpty()) Hint(R.string.agenda_empty, Modifier.padding(top = 6.dp))
                                    }
                                }
                                items(items.size, { "$date${items[it].ref.handle}${items[it].kind}${items[it].time}" }) { i -> Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) { Task(items[i]) } }
                            }
                            item { Column { if (listed.any { days.getValue(it).isNotEmpty() }) Hint(R.string.drag_hint, Modifier.padding(16.dp)); Spacer(Modifier.height(80.dp)) } }
                        }
                        // While the user drags, the month covers the list, so every day is in reach.
                        if (drag.item != null) Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) { Grid(drag) }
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
                                    Column(Modifier.weight(1f).heightIn(min = 56.dp).padding(end = 12.dp), Arrangement.spacedBy(6.dp)) { days.getValue(date).forEach { Task(it) } }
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

/** Calls [onSwipe] with 1 for a swipe to the left and -1 for one to the right. */
@Composable
private fun Modifier.swipe(key: Any, onSwipe: (Long) -> Unit): Modifier {
    val now by rememberUpdatedState(onSwipe)
    return pointerInput(key) {
        var sum = 0f
        detectHorizontalDragGestures(onDragStart = { sum = 0f }, onDragEnd = { if (abs(sum) > 72.dp.toPx()) now(if (sum < 0) 1 else -1) }) { change, x -> change.consume(); sum += x }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPicker(month: YearMonth, onClose: () -> Unit, onPick: (YearMonth) -> Unit) {
    var year by remember { mutableStateOf(month.year) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    AlertDialog(
        onClose, { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        title = {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Press(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.earlier) { year-- }
                Text(year.toString())
                Press(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.later) { year++ }
            }
        },
        text = {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), maxItemsInEachRow = 4) {
                Month.entries.forEach { m -> FilterChip(month == YearMonth.of(year, m), { onClose(); onPick(YearMonth.of(year, m)) }, { Text(m.getDisplayName(TextStyle.SHORT, locale)) }) }
            }
        },
    )
}

@Composable
private fun DropDay(date: LocalDate, drag: Drag?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val over = drag?.target == date
    Box(modifier.onGloballyPositioned { drag?.days?.set(date, it.boundsInRoot()) }.background(if (over) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(8.dp))) { content() }
}

@Composable
private fun Draggable(item: AgendaItem, drag: Drag, onDrop: () -> Unit, content: @Composable () -> Unit) {
    var place by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.onGloballyPositioned { place = it.positionInRoot() }.pointerInput(item) {
            detectDragGesturesAfterLongPress(onDragStart = { drag.item = item; drag.at = place + it; drag.moved = 0f }, onDragEnd = onDrop, onDragCancel = { drag.item = null }) { change, move -> change.consume(); drag.at += move; drag.moved += move.getDistance() }
        },
    ) { content() }
}

@Composable
private fun MonthCell(date: LocalDate, items: List<AgendaItem>, books: Map<String, Notebook>, chosen: Boolean, isToday: Boolean, inMonth: Boolean, drag: Drag?, modifier: Modifier, onClick: () -> Unit) = DropDay(date, drag, modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().height(62.dp).clip(RoundedCornerShape(8.dp)).then(if (chosen) Modifier.border(1.5.dp, colors.primary, RoundedCornerShape(8.dp)) else Modifier).clickable(onClick = onClick).padding(2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(24.dp).background(if (isToday) colors.primary else Color.Transparent, CircleShape), Alignment.Center) {
            Text(date.dayOfMonth.toString(), color = if (isToday) colors.onPrimary else if (inMonth) colors.onSurface else colors.outline, style = MaterialTheme.typography.labelLarge)
        }
        val open = items.filter { !it.entry.isDone }
        open.take(2).forEach { Text(plain(it.entry.title), Modifier.fillMaxWidth(), if (it.isFuture || it.due >= LocalDate.now()) notebookColor(books[it.ref.notebook]?.color) ?: colors.onSurface else LocalMarks.current.late, maxLines = 1, overflow = TextOverflow.Clip, style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(11f, androidx.compose.ui.unit.TextUnitType.Sp))) }
        if (open.size > 2) Text("+${open.size - 2}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall.copy(fontSize = androidx.compose.ui.unit.TextUnit(9f, androidx.compose.ui.unit.TextUnitType.Sp), lineHeight = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp)))
    }
}

/** One day by the hour. Items with no time come first. */
@Composable
private fun ColumnScope.DayHours(items: List<AgendaItem>) = Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
    val (timed, whole) = items.partition { it.time != null }
    whole.forEach { EntryRow(it.entry, it.ref, agendaNote(it), lines = 2) }
    val from = minOf(7, timed.minOfOrNull { it.time!!.hour } ?: 7)
    val to = maxOf(21, timed.maxOfOrNull { it.time!!.hour } ?: 21)
    for (hour in from..to) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).border(0.5.dp, MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Text(Notifications.clock(LocalDate.now().atTime(hour, 0)), Modifier.width(72.dp).padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Column(Modifier.weight(1f)) {
                timed.filter { it.time!!.hour == hour }.forEach { item -> EntryRow(item.entry, item.ref, agendaNote(item), lines = 2, lead = { if (AppTags.ALARM in item.entry.tags) Icon(Icons.Default.Alarm, stringResource(R.string.alarm), Modifier.size(18.dp), MaterialTheme.colorScheme.primary) }) }
            }
        }
    }
    Spacer(Modifier.height(80.dp))
}
