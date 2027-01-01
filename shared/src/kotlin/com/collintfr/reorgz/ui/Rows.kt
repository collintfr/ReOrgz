package com.collintfr.reorgz.ui

import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.AlarmOff
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R

private val LINK = Regex("""\[\[([^]]+)](?:\[([^]]+)])?]""")
private val CHECKBOX = Regex("""^(\s*)[-+] \[([ xX-])] """)
private val BULLET = Regex("""^(\s*)[-+] """)
private val DATE = Regex("""<\d{4}-\d{2}-\d{2}[^>\n]*>""")
/** A heading without org's link marks and dates. */
fun plain(title: String): String = title.replace(LINK) { it.groupValues[2].ifEmpty { it.groupValues[1] } }
    .replace(DATE, "").replace("--", "").trim().ifEmpty { title }

@Composable
fun Tag(name: String) {
    val acts = name in ORG.tags
    Surface(shape = RoundedCornerShape(6.dp), color = if (acts) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(name, Modifier.padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelMedium, color = if (acts) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun StateMark(entry: Entry, small: Boolean = false, onClick: () -> Unit) {
    if (entry.state == null) return Spacer(Modifier.width(if (small) 4.dp else 12.dp))
    val icon = if (entry.isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked
    val label = if (entry.isDone) R.string.mark_open else R.string.mark_done
    if (small) SmallMark(icon, label, stateColor(entry), onClick = onClick) else Press(icon, label, tint = stateColor(entry), onClick = onClick)
}

/** A small button for a full list. It is as tall as one line of text. */
@Composable
fun SmallMark(icon: ImageVector, label: Int, tint: Color, width: Dp = 36.dp, onClick: () -> Unit) = Box(Modifier.size(width, 34.dp).clip(CircleShape).clickable(onClick = onClick), Alignment.Center) {
    Icon(icon, stringResource(label), Modifier.size(22.dp), tint)
}

@Composable
fun stateColor(entry: Entry): Color = LocalMarks.current.let { if (entry.isDone) it.done else if (entry.state == "TODO") it.todo else it.otherState }

/** The start of a note's text. "Show more" opens the rest if [canOpen]. */
@Composable
fun Description(entry: Entry, lines: Int, canOpen: Boolean = false) {
    val text = remember(entry) { entry.text.lines().filter { it.isNotBlank() }.joinToString("\n") { it.replace(CHECKBOX) { m -> m.groupValues[1] + if (m.groupValues[2] in "xX") "☑ " else "☐ " }.replace(BULLET, "$1• ") } }
    if (text.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    var cut by remember { mutableStateOf(false) }
    Text(
        rich(text), Modifier.padding(top = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (open) Int.MAX_VALUE else lines, overflow = TextOverflow.Ellipsis,
        style = MaterialTheme.typography.bodyMedium, onTextLayout = { if (!open) cut = it.hasVisualOverflow },
    )
    if (canOpen && (cut || open)) Text(
        stringResource(if (open) R.string.show_less else R.string.show_more), Modifier.clickable { open = !open }.padding(vertical = 6.dp),
        MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge,
    )
}

/** One entry in any list. A tap opens it, and a long press shows its actions. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun EntryRow(
    entry: Entry, ref: EntryRef, note: CharSequence = "", lead: @Composable () -> Unit = {}, modifier: Modifier = Modifier, longPress: Boolean = true,
    /** The lines of text to show under the title. */
    lines: Int = 0, canOpen: Boolean = false,
    /** Fills a rounded box behind the row. */
    box: Color? = null, notebook: Notebook? = null,
    /** Puts the rows close together. */
    dense: Boolean = false,
    /** These take the place of opening the note and of showing its actions. */
    onTap: (() -> Unit)? = null, onHold: (() -> Unit)? = null,
    /** The row as it stands on one day, so that the user can drag it to another day. */
    item: AgendaItem? = null,
) {
    val ui = LocalUi.current
    var menu by remember { mutableStateOf(false) }
    fun tap() = if (onTap != null) onTap() else ui.go(Place.Note(ref))
    val click = if (longPress) Modifier.combinedClickable(onLongClick = { if (onHold != null) onHold() else menu = true }, onClick = ::tap) else Modifier.clickable(onClick = ::tap)
    val menuClick = if (isPhone()) Modifier else Modifier.onRightClick { menu = true }
    val fresh by ui.graph.notes.fresh.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    Row(modifier.fillMaxWidth().then(if (box == null) Modifier else Modifier.clip(RoundedCornerShape(14.dp)).background(box)).then(menuClick).then(click).carries { Carried(plain(entry.title), ref, item) }.padding(end = 12.dp).padding(vertical = if (dense) 0.dp else 2.dp), verticalAlignment = if (dense) Alignment.Top else Alignment.CenterVertically) {
        lead()
        StateMark(entry, dense) { toggle(ui, ref, entry) }
        Column(Modifier.weight(1f).padding(vertical = if (dense) 5.dp else 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                entry.priority?.let { Text("$it  ", color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.labelLarge) }
                Text(
                    plain(entry.title).ifEmpty { stringResource(R.string.no_title) }, Modifier.weight(1f, fill = false), maxLines = 3, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (entry.isDone) TextDecoration.LineThrough else null, color = if (entry.isDone) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                )
                if (ref in fresh) {
                    val name = stringResource(R.string.new_or_changed)
                    Box(Modifier.padding(start = 8.dp).size(9.dp).background(LocalMarks.current.fresh, CircleShape).semantics { contentDescription = name })
                }
            }
            val custom = entry.state?.takeIf { it != "TODO" && it != "DONE" }
            if (note.isNotEmpty() || notebook != null || entry.tags.isNotEmpty() || custom != null) FlowRow(Modifier.padding(top = 2.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(3.dp)) {
                notebook?.let { NotebookIcon(it, 16.dp) }
                custom?.let { Text(it, color = LocalMarks.current.otherState, style = MaterialTheme.typography.labelMedium) }
                if (note.isNotEmpty()) Text(note as? AnnotatedString ?: AnnotatedString(note.toString()), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                entry.tags.forEach { Tag(it) }
            }
            if (lines > 0 && settings.showText) Description(entry, lines, canOpen)
        }
    }
    if (menu) EntryMenu(entry, ref, onSelect = onHold) { menu = false }
}

fun toggle(ui: Ui, ref: EntryRef, entry: Entry) = ui.run {
    val next = ui.graph.actions.toggle(ref) ?: return@run
    val after = ui.graph.notes.find(next)?.entry
    val date = after?.takeIf { !entry.isDone && !it.isDone }?.let { it.deadline ?: it.scheduled }
    // A repeating task stays open and moves to its next date.
    if (date != null) ui.sayWithUndo(R.string.done_next_date, shortDay(date.date)) else ui.sayWithUndo(if (entry.isDone) R.string.marked_open else R.string.marked_done)
}

@Composable
fun agendaNote(i: AgendaItem, showNotebook: Boolean = true): AnnotatedString {
    val time = i.time?.let { t -> clock(i.due.atTime(t)) + (i.endTime?.let { "–" + clock(i.due.atTime(it)) } ?: "") }
    val when_ = when {
        i.daysLate > 0 -> pluralStringResource(R.plurals.days_late, i.daysLate.toInt(), i.daysLate.toInt())
        i.daysLeft > 0 -> pluralStringResource(R.plurals.due_in_days, i.daysLeft.toInt(), i.daysLeft.toInt())
        i.kind == DateKind.DEADLINE -> stringResource(R.string.due)
        else -> null
    }
    val repeat = listOfNotNull(i.entry.deadline, i.entry.scheduled).firstNotNullOfOrNull { it.repeater }?.let { repeatText(it) }
    val parts = listOfNotNull(time, when_, if (i.repeats) repeat ?: stringResource(R.string.repeats) else null, if (showNotebook) i.ref.notebook.removeSuffix(".org") else null)
    val late = LocalMarks.current.late
    return buildAnnotatedString {
        parts.forEachIndexed { n, part ->
            if (n > 0) append(" · ")
            if (i.daysLate > 0 && part == when_) withStyle(SpanStyle(late)) { append(part) } else append(part)
        }
    }
}

@Composable
fun entryNote(e: Entry): String = listOfNotNull(
    e.scheduled?.let { stringResource(R.string.starts_when, dayAndTime(it, " ")) },
    e.deadline?.let { stringResource(R.string.due_when, dayAndTime(it, " ")) },
).joinToString(" · ")

@Composable
private fun Action(icon: ImageVector, label: Int, onClick: () -> Unit) = if (!isPhone()) DropdownMenuItem({ Text(stringResource(label)) }, onClick, Modifier.height(36.dp), leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) }) else ListItem(
    { Text(stringResource(label)) }, Modifier.clickable(onClick = onClick), leadingContent = { Icon(icon, null, Modifier.size(22.dp)) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent),
)

enum class Panel { WHEN, TAGS, ALARM, MOVE }

/** Everything the user can do to one entry. */
@Composable
fun EntryMenu(entry: Entry, ref: EntryRef, canOpen: Boolean = false, onSelect: (() -> Unit)? = null, onClose: () -> Unit) {
    val ui = LocalUi.current
    var panel by remember { mutableStateOf<Panel?>(null) }
    var deleting by remember { mutableStateOf(false) }
    if (panel != null) return EntryPanel(panel!!, entry, ref, onClose)
    if (deleting) return DeleteQuestion(entry, ref, onClose)
    val states: @Composable () -> Unit = { States(entry) { s -> ui.run { ui.graph.actions.setState(ref, s) }; onClose() } }
    val actions: @Composable ColumnScope.() -> Unit = {
        if (canOpen) Action(Icons.AutoMirrored.Filled.OpenInNew, R.string.open_note) { onClose(); ui.go(Place.Note(ref)) }
        ui.onNewTab?.let { open -> Action(Icons.Default.Tab, R.string.open_new_tab) { onClose(); open(Place.Note(ref)) } }
        if (onSelect != null && !isPhone()) Action(Icons.Default.CheckCircleOutline, R.string.select) { onClose(); onSelect() }
        if (ui.canAsk(ref.notebook)) Action(Icons.Default.AutoAwesome, R.string.ask_thoughty) { onClose(); ui.askAbout(listOf(ref)) }
        Action(Icons.Default.Event, R.string.set_dates) { panel = Panel.WHEN }
        Action(Icons.AutoMirrored.Filled.Label, R.string.set_tags) { panel = Panel.TAGS }
        Action(Icons.Default.Alarm, R.string.set_alarm) { panel = Panel.ALARM }
        if (ORG.alarm in entry.tags) {
            val now = rememberNow()
            val book = ui.graph.notes.notebook(ref.notebook)
            val next = remember(book, now) { book?.let { b -> alarmList(listOf(b), now, ui.graph.settings.value.reminders).firstOrNull { it.ref == ref }?.next } }
            if (next != null && !ui.graph.alarms.isLocked(next)) Action(Icons.Default.AlarmOff, R.string.skip_ring) {
                if (ui.graph.alarms.skip(next)) ui.run { ui.graph.actions.skipRing(ref, next.at) }
                onClose()
            }
        }
        Action(Icons.AutoMirrored.Filled.DriveFileMove, R.string.move) { panel = Panel.MOVE }
        Action(Icons.Default.Code, R.string.edit_org_text) { onClose(); ui.go(Place.Editor(ref.notebook, ref)) }
        Action(if (ref.isArchived) Icons.Default.Unarchive else Icons.Default.Archive, if (ref.isArchived) R.string.restore else R.string.archive) { onClose(); ui.archive(ref) }
        Action(Icons.Default.Delete, R.string.delete) { deleting = true }
    }
    if (isPhone()) Sheet(plain(entry.title), onClose) { states(); Column(content = actions) }
    else PointerMenu(onClose) { Box(Modifier.padding(horizontal = 14.dp)) { states() }; actions() }
}

@Composable
fun DeleteQuestion(entry: Entry, ref: EntryRef, onClose: () -> Unit, after: () -> Unit = {}) {
    val ui = LocalUi.current
    Ask(stringResource(R.string.delete_entry_title), stringResource(R.string.delete_entry_text, plain(entry.title)), R.string.delete, onClose) {
        after()
        ui.delete(ref)
    }
}

@Composable
fun EntryPanel(panel: Panel, entry: Entry, ref: EntryRef, onClose: () -> Unit, onChange: (EntryRef?) -> Unit = {}) {
    val ui = LocalUi.current
    var alarm by remember { mutableStateOf<EntryRef?>(null) }
    alarm?.let { a ->
        val now = ui.graph.notes.find(a)?.entry ?: return onClose()
        return AlarmSheet(now, onClose) { e -> ui.run { onChange(ui.graph.actions.change(a) { e(it) }) }; onClose() }
    }
    when (panel) {
        Panel.WHEN -> WhenSheet(entry, onClose) { change -> ui.run { onChange(ui.graph.actions.change(ref, change)) }; onClose() }
        Panel.TAGS -> TagSheet(entry.tags, onClose) { tags ->
            // A new alarm needs settings, so show them next.
            val askAlarm = ORG.alarm in tags && ORG.alarm !in entry.tags
            ui.run {
                val next = ui.graph.actions.setTags(ref, tags)
                onChange(next)
                if (askAlarm) alarm = next else onClose()
            }
        }
        Panel.ALARM -> AlarmSheet(entry, onClose) { change -> ui.run { onChange(ui.graph.actions.change(ref) { change(it) }) }; onClose() }
        Panel.MOVE -> MoveSheet(ref, onClose) { notebook, parent -> ui.run { onChange(ui.graph.actions.move(ref, notebook, parent)); ui.sayWithUndo(R.string.moved) }; onClose() }
    }
}
