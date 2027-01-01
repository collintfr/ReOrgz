package com.collintfr.reorgz.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import androidx.compose.ui.unit.sp
import java.time.temporal.ChronoUnit
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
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
    if (!settings.syncs) return
    val trouble = data.conflicts.isNotEmpty() || data.deletesWaiting > 0 || data.health.values.any { it.notice(System.currentTimeMillis()) != Notice.NONE }
    if (running != null) Box(Modifier.size(48.dp).clickable { ui.go(Place.Sync) }, Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
    else Press(if (trouble) Icons.Default.SyncProblem else Icons.Default.Sync, R.string.sync, if (trouble) MaterialTheme.colorScheme.error else Color.Unspecified) { ui.go(Place.Sync) }
}

@Composable
fun AddButton(label: Int = R.string.new_note, onClick: () -> Unit) = if (!isPhone()) Offer(stringResource(label), Icons.Default.Add, onClick = onClick) else FloatingActionButton(onClick) { Icon(Icons.Default.Add, stringResource(label)) }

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
    var view by rememberSaveable { mutableStateOf(AgendaView.TODAY) }
    val page = remember(books, view, search, today, settings.agendaDays, settings.upcomingDays, settings.agendaDone) { agendaPage(books, view, settings.agendaDays, today, settings.upcomingDays, search.takeIf { it.isNotEmpty() }, settings.agendaDone) }
    val names = DayPart.entries.associateWith { stringResource(partName(it)) }
    Page(
        stringResource(R.string.agenda), back = false, fab = { if (isPhone()) AddButton { capture(Capture()) } },
        actions = {
            if (isPhone()) SyncButton()
            Box {
                var choosing by remember { mutableStateOf(false) }
                val filters = search.isNotEmpty() || settings.agendaDone
                Press(Icons.Default.FilterList, R.string.filter, if (filters) MaterialTheme.colorScheme.primary else Color.Unspecified) { choosing = true }
                DropdownMenu(choosing, { choosing = false }) {
                    Ticked(stringResource(R.string.show_done), settings.agendaDone) { ui.graph.settings.update { it.copy(agendaDone = !it.agendaDone) } }
                    settings.searches.forEach { s -> Ticked(s.name, search == s.query) { search = if (search == s.query) "" else s.query } }
                }
            }
            if (isPhone()) { Press(Icons.Default.Search, R.string.search) { ui.go(Place.Search()) }; Press(Icons.Default.Settings, R.string.settings) { ui.go(Place.Settings) } }
        },
    ) { space ->
        Column(Modifier.fillMaxSize().padding(space)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                AgendaView.entries.forEachIndexed { i, v ->
                    SegmentedButton(view == v, { view = v }, SegmentedButtonDefaults.itemShape(i, AgendaView.entries.size), icon = {}) { Text(stringResource(viewName(v)), maxLines = 1) }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                if (missing) item { TextButton({ ui.go(Place.PickFolder) }) { Trouble(R.string.check_files) } }
                val isEmpty = page.coming.isEmpty() && page.days.all { it.items.isEmpty() }
                if (isEmpty && view != AgendaView.TODAY) item { Hint(if (view == AgendaView.UPCOMING) R.string.no_upcoming else R.string.no_repeating, Modifier.padding(16.dp)) }
                if (view == AgendaView.UPCOMING) group("coming", { stringResource(R.string.upcoming) }, page.coming, "coming" !in turned, { turned = turned.turn("coming") })
                group("late", { stringResource(R.string.late) }, page.late, "late" !in turned, { turned = turned.turn("late") }, isLate = true)
                page.days.forEach { (day, all) ->
                    val parts = all.groupBy { it.part }
                    if (parts.isEmpty() && (day != today || view != AgendaView.TODAY)) return@forEach
                    stickyHeader(day.toString()) {
                        Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.background) {
                            Text(dayName(day, today), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), if (day == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    if (parts.isEmpty()) item { Text(stringResource(R.string.nothing_today), Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
                    parts.forEach { (part, items) ->
                        val key = "$day$part"
                        val startsOpen = day == today || view == AgendaView.REPEATING || part != DayPart.REPEATING
                        group(key, { names.getValue(part) }, items, startsOpen != (key in turned), { turned = turned.turn(key) })
                    }
                }
                if (view == AgendaView.REPEATING) group("coming", { stringResource(R.string.later) }, page.coming, "coming" !in turned, { turned = turned.turn("coming") })
                item { Spacer(Modifier.height(96.dp)) }
            }
        }
    }
}

fun viewName(view: AgendaView): Int = when (view) { AgendaView.TODAY -> R.string.today; AgendaView.UPCOMING -> R.string.upcoming; AgendaView.REPEATING -> R.string.part_repeating }

/** A line in a menu that is on or off. */
@Composable
private fun Ticked(label: String, on: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    { Text(label) }, onClick, leadingIcon = { Icon(if (on) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, null, Modifier.size(18.dp)) },
)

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
    if (open) items(items.size, { "$key${items[it].ref.handle()}${items[it].kind}${items[it].time}" }, { "task" }) { i ->
        val item = items[i]
        val box = if (isLate) LocalMarks.current.lateRow else MaterialTheme.colorScheme.surfaceContainer
        Box(Modifier.fillMaxWidth().bracket(Piece.MIDDLE, isLate).padding(start = 26.dp, end = 20.dp, bottom = 6.dp)) { EntryRow(item.entry, item.ref, agendaNote(item), lines = 2, box = box, item = item) }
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
    val settings by ui.graph.settings.flow.collectAsState()
    val today = LocalDate.now()
    var span by rememberSaveable { mutableStateOf(Span.MONTH) }
    var dayText by rememberSaveable { mutableStateOf((start ?: today).toString()) }
    val day = LocalDate.parse(dayText)
    val drag = remember { Drag() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val scope = rememberCoroutineScope()

    fun weekStart(d: LocalDate) = settings.weekStart(d)
    /** Each month, week or day is one page, counted from a fixed day. */
    fun pageOf(d: LocalDate): Int = when (span) {
        Span.MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(FIRST_DAY), YearMonth.from(d)).toInt()
        Span.WEEK -> (ChronoUnit.DAYS.between(weekStart(FIRST_DAY), weekStart(d)) / 7).toInt()
        Span.DAY -> ChronoUnit.DAYS.between(FIRST_DAY, d).toInt()
    }
    fun dayOn(page: Int): LocalDate = (page - pageOf(day)).toLong().let { when (span) { Span.MONTH -> day.plusMonths(it); Span.WEEK -> day.plusWeeks(it); Span.DAY -> day.plusDays(it) } }
    val pages = key(span, settings.weekStartsMonday) { rememberPagerState(pageOf(day)) { pageOf(LAST_DAY) } }
    val settled by rememberUpdatedState { page: Int -> if (page != pageOf(day)) dayText = dayOn(page).toString() }
    LaunchedEffect(pages) { snapshotFlow { pages.settledPage }.collect { settled(it) } }
    LaunchedEffect(day, pages) {
        val to = pageOf(day)
        // Slide to the page next door, and go straight to one far away.
        if (to != pages.currentPage) if (abs(to - pages.currentPage) == 1) pages.animateScrollToPage(to) else pages.scrollToPage(to)
    }
    fun go(step: Int) { scope.launch { pages.animateScrollToPage(pages.currentPage + step) } }
    /** The day that the month page must scroll to. */
    var jumpTo by remember { mutableStateOf<LocalDate?>(null) }
    fun jump(to: LocalDate) { if (YearMonth.from(to) == YearMonth.from(day)) jumpTo = to; dayText = to.toString() }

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

    val seen = dayOn(pages.currentPage)
    val month = YearMonth.from(seen)
    var picking by remember { mutableStateOf(false) }
    if (picking) MonthPicker(month, { picking = false }) { m -> dayText = (if (m == YearMonth.from(today)) today else m.atDay(1)).toString() }
    Page(
        when (span) { Span.MONTH -> month.format(DateTimeFormatter.ofPattern("MMMM yyyy")); Span.WEEK -> stringResource(R.string.week_of, shortDay(weekStart(seen))); Span.DAY -> shortDay(seen) },
        back = false, onTitle = { picking = true }, fab = { AddButton { capture(Capture(day = day)) } },
        actions = {
            Press(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.earlier) { go(-1) }
            TextButton({ if (span == Span.MONTH && YearMonth.from(today) == month) jump(today) else dayText = today.toString() }) { Text(stringResource(R.string.today)) }
            Press(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.later) { go(1) }
        },
    ) { space ->
        Box(Modifier.fillMaxSize().padding(space).onGloballyPositioned { origin = it.positionInRoot() }) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                        listOf(Span.MONTH to R.string.month, Span.WEEK to R.string.week, Span.DAY to R.string.day).forEachIndexed { i, (s, name) ->
                            SegmentedButton(span == s, { span = s }, SegmentedButtonDefaults.itemShape(i, 3), icon = {}) { Text(stringResource(name), maxLines = 1) }
                        }
                    }
                    ShowDone(settings.calendarDone) { on -> ui.graph.settings.update { it.copy(calendarDone = on) } }
                }
                // The page follows the finger, so the next month slides in beside this one.
                HorizontalPager(pages, Modifier.weight(1f).fillMaxWidth(), userScrollEnabled = drag.item == null, key = { it }) { page ->
                    val shown = dayOn(page)
                    val live = if (page == pages.currentPage) drag else null
                    when (span) {
                        Span.MONTH -> MonthPage(shown, weekStart(YearMonth.from(shown).atDay(1)), live, ::drop, jumpTo, { jumpTo = null }, ::jump)
                        Span.WEEK -> WeekPage(weekStart(shown), live, ::drop) { d -> dayText = d.toString(); span = Span.DAY }
                        Span.DAY -> Column(Modifier.fillMaxSize()) { DayHours(rememberDays(shown, 1).getValue(shown)) }
                    }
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

private val FIRST_DAY = LocalDate.of(1990, 1, 1)
private val LAST_DAY = LocalDate.of(2100, 1, 1)

@Composable
private fun rememberDays(first: LocalDate, count: Int): Map<LocalDate, List<AgendaItem>> {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val today = LocalDate.now()
    return remember(books, first, count, today, settings.calendarDone) { calendarDays(books, first, count, today, settings.calendarDone).associate { it.day to it.items } }
}

@Composable
private fun TaskBox(item: AgendaItem, drag: Drag?, onDrop: () -> Unit) {
    val books by LocalUi.current.graph.notes.notebooks.collectAsState()
    Draggable(item, drag, onDrop) {
        EntryRow(item.entry, item.ref, agendaNote(item), longPress = false, lines = 2, box = MaterialTheme.colorScheme.surfaceContainer, notebook = books.named(item.ref.notebook), item = item)
    }
}

/** The month's grid, and then each day that has a task. */
@Composable
private fun MonthPage(day: LocalDate, first: LocalDate, drag: Drag?, onDrop: () -> Unit, jumpTo: LocalDate?, onJumped: () -> Unit, onDay: (LocalDate) -> Unit) {
    val books by LocalUi.current.graph.notes.notebooks.collectAsState()
    val today = LocalDate.now()
    val month = YearMonth.from(day)
    val weeks = weeksIn(month, first)
    val days = rememberDays(first, weeks * 7)
    val colors = remember(books) { books.associateBy { it.name } }
    val list = remember(month) { LazyListState() }
    val listed = (1..month.lengthOfMonth()).map { month.atDay(it) }.filter { days.getValue(it).isNotEmpty() || it == day }
    LaunchedEffect(jumpTo, day) {
        val to = jumpTo?.takeIf { it == day } ?: return@LaunchedEffect
        withFrameNanos { }
        // Every day is one heading and its tasks, after the grid.
        list.animateScrollToItem(1 + listed.takeWhile { it < to }.sumOf { 1 + days.getValue(it).size })
        onJumped()
    }
    @Composable fun Grid(live: Drag?) = Column(Modifier.padding(horizontal = 8.dp)) {
        Row(Modifier.fillMaxWidth()) {
            repeat(7) { Text(shortName(first.plusDays(it.toLong()).dayOfWeek), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall) }
        }
        repeat(weeks) { w ->
            Row(Modifier.fillMaxWidth()) {
                repeat(7) { d ->
                    val date = first.plusDays(w * 7L + d)
                    MonthCell(date, days.getValue(date), colors, date == day, date == today, YearMonth.from(date) == month, live, Modifier.weight(1f)) { onDay(date) }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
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
                items(items.size, { "$date${items[it].ref.handle()}${items[it].kind}${items[it].time}" }) { i -> Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp)) { TaskBox(items[i], drag, onDrop) } }
            }
            item { Column { if (listed.any { days.getValue(it).isNotEmpty() }) Hint(R.string.drag_hint, Modifier.padding(16.dp)); Spacer(Modifier.height(80.dp)) } }
        }
        // While the user drags, the month covers the list, so every day is in reach.
        if (drag?.item != null || drag != null && LocalCarry.current?.what?.ref != null) Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 8.dp) { Grid(drag) }
    }
}

@Composable
private fun WeekPage(first: LocalDate, drag: Drag?, onDrop: () -> Unit, onDay: (LocalDate) -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    val days = rememberDays(first, 7)
    val today = LocalDate.now()
    repeat(7) { d ->
        val date = first.plusDays(d.toLong())
        DropDay(date, drag) {
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.width(56.dp).clickable { onDay(date) }.padding(top = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val color = if (date == today) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    Text(shortName(date.dayOfWeek), color = color, style = MaterialTheme.typography.labelMedium)
                    Text(date.dayOfMonth.toString(), color = color, style = MaterialTheme.typography.titleLarge)
                }
                Column(Modifier.weight(1f).heightIn(min = 56.dp).padding(end = 12.dp), Arrangement.spacedBy(6.dp)) { days.getValue(date).forEach { TaskBox(it, drag, onDrop) } }
            }
        }
    }
    Hint(R.string.drag_hint, Modifier.padding(16.dp))
    Spacer(Modifier.height(80.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPicker(month: YearMonth, onClose: () -> Unit, onPick: (YearMonth) -> Unit) {
    var year by remember { mutableStateOf(month.year) }
    AlertDialog(
        onClose, { Cancel(onClose) },
        title = {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Press(Icons.AutoMirrored.Filled.KeyboardArrowLeft, R.string.earlier) { year-- }
                Text(year.toString())
                Press(Icons.AutoMirrored.Filled.KeyboardArrowRight, R.string.later) { year++ }
            }
        },
        text = {
            FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), maxItemsInEachRow = 4) {
                Month.entries.forEach { m -> Choice(month == YearMonth.of(year, m), m.getDisplayName(TextStyle.SHORT, locale())) { onClose(); onPick(YearMonth.of(year, m)) } }
            }
        },
    )
}

@Composable
private fun DropDay(date: LocalDate, drag: Drag?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val ui = LocalUi.current
    if (LocalCarry.current != null) return Box(modifier.catches({ it.ref != null && it.item?.day != date }, 8) { c ->
        ui.run {
            val item = c.item
            if (item != null) ui.graph.actions.reschedule(item.ref, item.kind, item.day, date) else ui.graph.actions.planFor(c.ref!!, date)
            ui.sayWithUndo(R.string.moved_to_day, shortDay(date))
        }
    }) { content() }
    val over = drag != null && drag.target == date
    if (drag != null) DisposableEffect(date) { onDispose { drag.days.remove(date) } }
    Box(modifier.onGloballyPositioned { drag?.days?.set(date, it.boundsInRoot()) }.background(if (over) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(8.dp))) { content() }
}

@Composable
private fun Draggable(item: AgendaItem, drag: Drag?, onDrop: () -> Unit, content: @Composable () -> Unit) {
    var place by remember { mutableStateOf(Offset.Zero) }
    val drop by rememberUpdatedState(onDrop)
    // With a mouse, the row itself moves, and it can go further than this page.
    val carry = LocalCarry.current
    Box(
        Modifier.onGloballyPositioned { place = it.positionInRoot() }.pointerInput(item, drag) {
            if (drag != null && carry == null) detectDragGesturesAfterLongPress(onDragStart = { drag.item = item; drag.at = place + it; drag.moved = 0f }, onDragEnd = { drop() }, onDragCancel = { drag.item = null }) { change, move -> change.consume(); drag.at += move; drag.moved += move.getDistance() }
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
        open.take(2).forEach { Text(plain(it.entry.title), Modifier.fillMaxWidth(), if (it.isFuture || it.due >= LocalDate.now()) notebookColor(books[it.ref.notebook]?.color()) ?: colors.onSurface else LocalMarks.current.late, maxLines = 1, overflow = TextOverflow.Clip, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp)) }
        if (open.size > 2) Text("+${open.size - 2}", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp))
    }
}

/** One day by the hour. Items with no time come first. */
@Composable
private fun ColumnScope.DayHours(items: List<AgendaItem>) = Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
    val (timed, whole) = items.partition { it.time != null }
    whole.forEach { EntryRow(it.entry, it.ref, agendaNote(it), lines = 2, item = it) }
    val from = minOf(7, timed.minOfOrNull { it.time!!.hour } ?: 7)
    val to = maxOf(21, timed.maxOfOrNull { it.time!!.hour } ?: 21)
    for (hour in from..to) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).border(0.5.dp, MaterialTheme.colorScheme.surfaceContainerHighest)) {
            Text(clock(LocalDate.now().atTime(hour, 0)), Modifier.width(72.dp).padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
            Column(Modifier.weight(1f)) {
                timed.filter { it.time!!.hour == hour }.forEach { item -> EntryRow(item.entry, item.ref, agendaNote(item), lines = 2, item = item, lead = { if (ORG.alarm in item.entry.tags) Icon(Icons.Default.Alarm, stringResource(R.string.alarm), Modifier.size(18.dp), MaterialTheme.colorScheme.primary) }) }
            }
        }
    }
    Spacer(Modifier.height(80.dp))
}
