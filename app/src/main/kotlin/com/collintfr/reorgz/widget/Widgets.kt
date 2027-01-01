package com.collintfr.reorgz.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextDecoration
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.app
import com.collintfr.reorgz.ui.MainActivity
import com.collintfr.reorgz.ui.color
import com.collintfr.reorgz.ui.partName
import com.collintfr.reorgz.ui.plain
import com.collintfr.reorgz.ui.viewName
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as NameStyle

object Widgets {
    fun update(context: Context) {
        context.app.graph.scope.launch {
            AgendaWidget().updateAll(context)
            CalendarWidget().updateAll(context)
            CaptureWidget().updateAll(context)
        }
    }

    fun open(context: Context, code: String, fill: Intent.() -> Unit): Intent = MainActivity.intent(context).setAction(code).apply(fill)
    fun open(context: Context, code: String, screen: String): Intent = open(context, code) { putExtra(MainActivity.SCREEN, screen) }
}

@Composable
private fun background(graph: Graph): ColorProvider {
    val settings by graph.settings.flow.collectAsState()
    val theme = GlanceTheme.colors.widgetBackground
    if (!settings.pureBlack) return theme
    val context = LocalContext.current
    return ColorProvider(day = theme.getColor(context), night = Color.Black)
}

@Composable
private fun style(size: Int, color: ColorProvider = GlanceTheme.colors.onSurface, bold: Boolean = false, strike: Boolean = false, align: TextAlign? = null) = TextStyle(
    color = color, fontSize = size.sp, fontWeight = if (bold) FontWeight.Medium else FontWeight.Normal,
    textDecoration = if (strike) TextDecoration.LineThrough else null, textAlign = align,
)

@Composable
private fun IconButton(icon: Int, label: Int, action: Action, size: Dp = 36.dp) {
    Box(GlanceModifier.size(size).clickable(action), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), LocalContext.current.getString(label), GlanceModifier.size(20.dp), colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
    }
}

private fun GlanceModifier.lateBack(isLate: Boolean) = if (isLate) background(color(SHADES.lateBack)) else this

private fun color(shade: Shade) = ColorProvider(day = shade.color(false), night = shade.color(true))

/** A widget that shows notes. Its [Content] gets the number that Android gives the widget. */
abstract class NotesWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val graph = context.app.graph
        val number = runCatching { GlanceAppWidgetManager(context).getAppWidgetId(id) }.getOrDefault(0)
        if (!graph.notes.loaded.value) graph.notes.reload()
        provideContent { GlanceTheme { Content(graph, number) } }
    }

    @Composable
    abstract fun Content(graph: Graph, number: Int)
}

/** The agenda. It takes any size, and the user sets its days, rows and text size. */
class AgendaWidget : NotesWidget() {
    private sealed interface Line {
        data class Day(val date: LocalDate) : Line
        data class Group(val name: String, val isLate: Boolean) : Line
        data class Item(val item: AgendaItem, val isLate: Boolean) : Line
    }

    @Composable
    override fun Content(graph: Graph, number: Int) {
        val context = LocalContext.current
        val books by graph.notes.notebooks.collectAsState()
        val settings by graph.settings.flow.collectAsState()
        val look = settings.widgets[number] ?: WidgetLook()
        val today = LocalDate.now()
        val query = look.search.takeIf { it.isNotBlank() }
        val page = agendaPage(books, look.view, look.days, today, settings.upcomingDays, query, look.showDone)
        var left = if (look.rows > 0) look.rows else 200
        fun group(name: Int, items: List<AgendaItem>, isLate: Boolean = false): List<Line> {
            val shown = items.take(left)
            left -= shown.size
            return if (shown.isEmpty()) emptyList() else listOf(Line.Group(context.getString(name), isLate)) + shown.map { Line.Item(it, isLate) }
        }
        val isUpcoming = look.view == AgendaView.UPCOMING
        val lines = (if (isUpcoming) group(R.string.upcoming, page.coming) else emptyList()) + group(R.string.late, page.late, isLate = true) + page.days.flatMap { (day, parts) ->
            parts.groupBy { it.part }.flatMap { (part, items) -> group(partName(part), items) }.let { if (it.isEmpty()) it else listOf(Line.Day(day)) + it }
        } + (if (isUpcoming) emptyList() else group(R.string.later, page.coming))
        val size = LocalSize.current
        val small = size.height < 90.dp
        val narrow = size.width < 160.dp
        var frame = GlanceModifier.fillMaxSize().cornerRadius(16.dp).padding(horizontal = if (narrow) 6.dp else 12.dp, vertical = 6.dp)
        if (look.showBackground) frame = frame.background(background(graph))
        Column(frame) {
            if (!small) Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    today.format(DateTimeFormatter.ofPattern(if (narrow) "EEE d" else if (size.width < 260.dp) "EEE d MMM" else "EEEE, d MMMM")), style = style(look.textSize + 2, GlanceTheme.colors.primary, bold = true), maxLines = 1,
                    modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity(Widgets.open(context, "agenda", MainActivity.AGENDA))),
                )
                // A tap goes to the next view.
                if (!narrow) Text(
                    context.getString(viewName(look.view)), style = style(look.textSize, GlanceTheme.colors.onSecondaryContainer, bold = true), maxLines = 1,
                    modifier = GlanceModifier.cornerRadius(12.dp).background(GlanceTheme.colors.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp).clickable(actionRunCallback<ViewCallback>()),
                )
                IconButton(R.drawable.ic_add, R.string.new_note, actionStartActivity(Widgets.open(context, "capture", MainActivity.CAPTURE)))
            }
            if (lines.isEmpty()) Text(context.getString(R.string.agenda_empty), style = style(look.textSize, GlanceTheme.colors.onSurfaceVariant), modifier = GlanceModifier.padding(top = 8.dp))
            LazyColumn(GlanceModifier.fillMaxSize()) {
                items(lines.size) { i ->
                    when (val line = lines[i]) {
                        is Line.Day -> if (line.date != today) Text(
                            dayName(context, line.date, today), style = style((look.textSize - 2).coerceAtLeast(9), GlanceTheme.colors.primary, bold = true), maxLines = 1,
                            modifier = GlanceModifier.padding(top = 8.dp, bottom = 2.dp),
                        ) else Spacer(GlanceModifier.height(2.dp))
                        is Line.Group -> Text(
                            line.name, style = style((look.textSize - 2).coerceAtLeast(9), if (line.isLate) color(SHADES.late) else GlanceTheme.colors.onSurfaceVariant, bold = true), maxLines = 1,
                            modifier = GlanceModifier.fillMaxWidth().padding(start = 8.dp, top = 5.dp, bottom = 1.dp).lateBack(line.isLate),
                        )
                        // A widget can't draw a bracket, so a plain line holds each group together.
                        is Line.Item -> Row(GlanceModifier.fillMaxWidth().lateBack(line.isLate)) {
                            Box(GlanceModifier.width(2.dp).fillMaxHeight().background(GlanceTheme.colors.outline)) {}
                            Spacer(GlanceModifier.width(6.dp))
                            ItemRow(line.item, look.textSize, narrow)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ItemRow(i: AgendaItem, size: Int, narrow: Boolean) {
        val context = LocalContext.current
        val late = i.daysLate > 0
        Row(GlanceModifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            if (i.entry.state != null) {
                Image(
                    ImageProvider(if (i.entry.isDone) R.drawable.ic_done else R.drawable.ic_open), context.getString(R.string.mark_done),
                    GlanceModifier.size((size + 8).dp).clickable(actionRunCallback<DoneCallback>(actionParametersOf(DoneCallback.REF to Store.json.encodeToString(EntryRefJson, i.ref)))),
                    colorFilter = ColorFilter.tint(color(if (i.entry.isDone) SHADES.done else if (i.entry.state == "TODO") SHADES.todo else SHADES.otherState)),
                )
                Spacer(GlanceModifier.width(6.dp))
            }
            Column(GlanceModifier.defaultWeight().clickable(actionStartActivity(Widgets.open(context, "open" + i.ref.handle()) { putExtra(MainActivity.OPEN, i.ref.handle()) }))) {
                Text(plain(i.entry.title), style = style(size, strike = i.entry.isDone), maxLines = if (narrow) 1 else 2)
                val note = listOfNotNull(
                    i.time?.let { Notifications.clock(i.due.atTime(it)) },
                    if (late) context.resources.getQuantityString(R.plurals.days_late, i.daysLate.toInt(), i.daysLate.toInt()) else null,
                    if (i.daysLeft > 0) context.resources.getQuantityString(R.plurals.due_in_days, i.daysLeft.toInt(), i.daysLeft.toInt()) else null,
                ).joinToString(" · ")
                if (note.isNotEmpty()) Text(note, style = style((size - 3).coerceAtLeast(9), if (late) color(SHADES.late) else GlanceTheme.colors.onSurfaceVariant), maxLines = 1)
            }
            if (ORG.alarm in i.entry.tags && !narrow) Image(ImageProvider(R.drawable.ic_alarm), context.getString(R.string.alarm), GlanceModifier.size((size + 2).dp), colorFilter = ColorFilter.tint(GlanceTheme.colors.primary))
        }
    }
}

private val SHADES = shades()

private fun dayName(context: Context, day: LocalDate, today: LocalDate): String =
    if (day == today.plusDays(1)) context.getString(R.string.tomorrow) else day.format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))

/** Shows the next view in one agenda widget. */
class ViewCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val number = GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        context.app.graph.settings.update { s ->
            val look = s.widgets[number] ?: WidgetLook()
            s.copy(widgets = s.widgets + (number to look.copy(view = AgendaView.entries[(look.view.ordinal + 1) % AgendaView.entries.size])))
        }
        AgendaWidget().update(context, glanceId)
    }
}

class DoneCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        parameters[REF]?.let { context.app.graph.actions.toggle(Store.json.decodeFromString(EntryRefJson, it)) }
        AgendaWidget().update(context, glanceId)
    }

    companion object { val REF = ActionParameters.Key<String>("ref") }
}

/** A month. Small widgets show dots, and large ones show titles. */
class CalendarWidget : NotesWidget() {
    @Composable
    override fun Content(graph: Graph, number: Int) {
        val context = LocalContext.current
        val books by graph.notes.notebooks.collectAsState()
        val settings by graph.settings.flow.collectAsState()
        val today = LocalDate.now()
        val month = YearMonth.from(today).plusMonths(currentState(MONTHS) ?: 0)
        val first = settings.weekStart(month.atDay(1))
        val weeks = weeksIn(month, first)
        val days = calendarDays(books, first, weeks * 7, today, settings.widgets[number]?.showDone == true).associate { it.day to it.items }
        val size = LocalSize.current
        val cell = (size.height - 64.dp) / weeks
        val titles = if (size.width < 220.dp) 0 else ((cell.value - 18) / 13).toInt().coerceIn(0, 5)
        Column(GlanceModifier.fillMaxSize().cornerRadius(16.dp).background(background(graph)).padding(8.dp)) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(R.drawable.ic_back, R.string.previous_month, actionRunCallback<MonthCallback>(actionParametersOf(MonthCallback.STEP to -1L)), 32.dp)
                Text(
                    month.format(DateTimeFormatter.ofPattern(if (size.width < 220.dp) "MMM yyyy" else "MMMM yyyy")), style = style(15, GlanceTheme.colors.primary, bold = true, align = TextAlign.Center), maxLines = 1,
                    modifier = GlanceModifier.defaultWeight().clickable(actionRunCallback<MonthCallback>(actionParametersOf(MonthCallback.STEP to 0L))),
                )
                IconButton(R.drawable.ic_forward, R.string.next_month, actionRunCallback<MonthCallback>(actionParametersOf(MonthCallback.STEP to 1L)), 32.dp)
            }
            Row(GlanceModifier.fillMaxWidth()) {
                repeat(7) { d -> Text(first.plusDays(d.toLong()).dayOfWeek.getDisplayName(NameStyle.NARROW, context.resources.configuration.locales[0]), GlanceModifier.defaultWeight(), style(11, GlanceTheme.colors.onSurfaceVariant, align = TextAlign.Center)) }
            }
            repeat(weeks) { w ->
                Row(GlanceModifier.fillMaxWidth().defaultWeight()) {
                    repeat(7) { d ->
                        val day = first.plusDays(w * 7L + d)
                        val items = days.getValue(day)
                        val color = when { day == today -> GlanceTheme.colors.onPrimary; YearMonth.from(day) != month -> GlanceTheme.colors.outline; else -> GlanceTheme.colors.onSurface }
                        Column(
                            GlanceModifier.defaultWeight().fillMaxHeight().padding(1.dp).clickable(actionStartActivity(Widgets.open(context, "day$day") { putExtra(MainActivity.DAY, day.toString()) })),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val mark = if (day == today) GlanceModifier.cornerRadius(10.dp).background(GlanceTheme.colors.primary) else GlanceModifier
                            Text(day.dayOfMonth.toString(), mark.padding(horizontal = if (size.width < 260.dp) 1.dp else 5.dp), style(if (size.width < 220.dp) 11 else 12, color, bold = day == today, align = TextAlign.Center), maxLines = 1)
                            if (titles > 0) items.take(titles).forEach { Text(plain(it.entry.title), GlanceModifier.fillMaxWidth(), style(9, if (it.entry.isDone) GlanceTheme.colors.outline else GlanceTheme.colors.primary), maxLines = 1) }
                            else if (items.any { !it.entry.isDone }) Box(GlanceModifier.size(5.dp).cornerRadius(3.dp).background(GlanceTheme.colors.primary)) {}
                        }
                    }
                }
            }
        }
    }

    companion object { val MONTHS = longPreferencesKey("months") }
}

class MonthCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val step = parameters[STEP] ?: 0
        updateAppWidgetState(context, glanceId) { it[CalendarWidget.MONTHS] = if (step == 0L) 0 else (it[CalendarWidget.MONTHS] ?: 0) + step }
        CalendarWidget().update(context, glanceId)
    }

    companion object { val STEP = ActionParameters.Key<Long>("step") }
}

class CaptureWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
        GlanceTheme {
            val wide = LocalSize.current.width >= 140.dp
            val write = actionStartActivity(Widgets.open(context, "capture", MainActivity.CAPTURE))
            val frame = GlanceModifier.fillMaxSize().cornerRadius(24.dp).background(background(context.app.graph))
            // With room for one button only, the whole widget is that button.
            if (!wide) Box(frame.clickable(write), contentAlignment = Alignment.Center) { IconButton(R.drawable.ic_add, R.string.new_note, write) }
            else Row(frame.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(R.drawable.ic_add, R.string.new_note, write)
                Text(context.getString(R.string.new_note), GlanceModifier.defaultWeight().clickable(write), style(15), maxLines = 1)
                IconButton(R.drawable.ic_mic, R.string.voice_note, actionStartActivity(Widgets.open(context, "voice", MainActivity.VOICE)))
            }
        }
    }
}

class AgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = AgendaWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        context.app.graph.settings.update { it.copy(widgets = it.widgets - appWidgetIds.toSet()) }
    }
}

class CalendarWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = CalendarWidget() }
class CaptureWidgetReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget = CaptureWidget() }

/** The number that Android gives each widget. */
fun Intent.widgetNumber(): Int = getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
