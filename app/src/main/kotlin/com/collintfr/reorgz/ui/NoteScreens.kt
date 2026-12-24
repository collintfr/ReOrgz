package com.collintfr.reorgz.ui

import com.collintfr.reorgz.core.AlarmPlan
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Check
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import com.collintfr.orgzly.Way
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import kotlin.math.roundToInt
import kotlin.math.abs
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Query
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil
import com.collintfr.orgzly.splitLines
import com.collintfr.orgzly.toggleCheckbox
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import com.collintfr.reorgz.data.SavedSearch
import java.time.LocalDate

@Composable
fun NotebooksScreen(capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var adding by remember { mutableStateOf(false) }
    if (adding) AskText(R.string.new_notebook, R.string.name, "", R.string.create_notebook, { adding = false }) { name ->
        ui.run { ui.graph.actions.createNotebook(name)?.let { ui.go(Place.Outline(it)) } ?: ui.say(R.string.name_taken) }
    }
    Page(
        stringResource(R.string.notebooks), back = false, fab = { AddButton { capture(Capture()) } },
        actions = { SyncButton(); Press(Icons.Default.Search, R.string.search) { ui.go(Place.Search()) }; Press(Icons.Default.Add, R.string.new_notebook) { adding = true } },
    ) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            val main = books.filterNot { it.isArchive }
            if (main.isEmpty()) item { Text(stringResource(R.string.no_notebooks), Modifier.padding(16.dp)) }
            items(main.size, { main[it].name }) { i -> NotebookRow(main[i], books.any { it.name == main[i].name + Notebook.ARCHIVE_ENDING }) }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

@Composable
private fun NotebookRow(n: Notebook, hasArchive: Boolean) {
    val ui = LocalUi.current
    var menu by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf("") }
    var old by remember { mutableStateOf(false) }
    LaunchedEffect(menu) { if (menu) old = ui.graph.notes.charset(n.name).let { it != null && it != Charsets.UTF_8 } }
    when (ask) {
        "look" -> LookSheet(n) { ask = "" }
        "rename" -> AskText(R.string.rename_notebook, R.string.name, n.name.substringAfterLast('/').removeSuffix(".org"), R.string.rename, { ask = "" }) { name -> ui.run { if (ui.graph.actions.renameNotebook(n.name, name) == null) ui.say(R.string.name_taken) } }
        "delete" -> Ask(stringResource(R.string.delete_notebook_title), stringResource(R.string.delete_notebook_text, n.name), R.string.delete, { ask = "" }) { ui.run { ui.graph.actions.deleteNotebook(n.name); ui.sayWithUndo(R.string.deleted) } }
    }
    ListItem(
        { Text(n.label) }, Modifier.clickable { ui.go(Place.Outline(n.name)) }, leadingContent = { NotebookIcon(n, 28.dp) }, colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        supportingContent = {
            val open = n.doc.entries.count { it.isOpen }
            Text(listOfNotNull(n.name.takeIf { n.doc.title != null }, pluralStringResource(R.plurals.notes, n.doc.entries.size, n.doc.entries.size), pluralStringResource(R.plurals.open_tasks, open, open)).joinToString(" · "))
        },
        trailingContent = {
            Press(Icons.Default.MoreVert, R.string.more_actions) { menu = true }
            DropdownMenu(menu, { menu = false }) {
                fun pick(block: () -> Unit): () -> Unit = { menu = false; block() }
                DropdownMenuItem({ Text(stringResource(R.string.color_and_icon)) }, pick { ask = "look" })
                DropdownMenuItem({ Text(stringResource(R.string.edit_org_text)) }, pick { ui.go(Place.Editor(n.name)) })
                if (hasArchive) DropdownMenuItem({ Text(stringResource(R.string.open_archive)) }, pick { ui.go(Place.Outline(n.name + Notebook.ARCHIVE_ENDING)) })
                if (ui.graph.settings.value.git.on) DropdownMenuItem({ Text(stringResource(R.string.history)) }, pick { ui.go(Place.History(n.name)) })
                if (old) DropdownMenuItem({ Text(stringResource(R.string.convert_utf8)) }, pick { ui.go(Place.Encoding(n.name)) })
                DropdownMenuItem({ Text(stringResource(R.string.rename)) }, pick { ask = "rename" })
                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, pick { ask = "delete" })
            }
        },
    )
}

@Composable
fun OutlineScreen(name: String, capture: (Capture) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val n = books.firstOrNull { it.name == name }
    var closed by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var chosen by remember { mutableStateOf(emptySet<EntryRef>()) }
    var moving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val arrows = remember { Mutex() }
    val list = rememberLazyListState()
    var ready by rememberSaveable { mutableStateOf(false) }
    val doc = n?.doc
    LaunchedEffect(doc != null) {
        // Start with the lower levels closed in a long notebook.
        if (doc != null && !ready) { ready = true; if (doc.entries.size > 40) closed = doc.entries.indices.filter { doc.entries[it].level == 1 && doc.subtree(it).count() > 1 }.map { n.ref(it).handle } }
    }
    val archive = books.firstOrNull { it.name == name + Notebook.ARCHIVE_ENDING }
    val title = n?.let { if (it.isArchive) stringResource(R.string.archive_of, it.label.removeSuffix(Notebook.ARCHIVE_ENDING).removeSuffix(".org")) else it.label } ?: name
    val refs = remember(doc) { doc?.entries?.indices?.map { n.ref(it) }.orEmpty() }
    // Another app can delete a chosen note.
    val picked = remember(refs, chosen) { refs.filter { it in chosen } }
    fun leave() { chosen = emptySet(); moving = false }
    fun move(way: Way) = ui.run {
        // Fast taps wait for each other, because each move can change the references.
        arrows.withLock {
            val next = ui.graph.actions.arrange(name, chosen, way) ?: return@withLock
            closed = closed.toSet().let { old -> next.filterKeys { it.handle in old }.values.map { it.handle } }
            chosen = chosen.mapNotNull { next[it] }.toSet()
            // A note that moves into a closed heading must stay in view.
            if (way == Way.IN) closed = closed - chosen.map { r -> ui.graph.notes.notebooks.value.find(r)?.let { f -> f.notebook.doc.parentOf(f.index)?.let { p -> f.notebook.ref(p).handle } }.orEmpty() }.toSet()
        }
    }
    // Forget chosen notes that are gone. The lock waits for a move to finish, because the notes change before the selection does.
    LaunchedEffect(refs) {
        arrows.withLock {
            val live = ui.graph.notes.notebooks.value.firstOrNull { it.name == name }
            chosen = chosen.filter { live?.find(it) != null }.toSet()
            if (chosen.isEmpty()) moving = false
        }
    }
    val selecting = chosen.isNotEmpty()
    BackHandler(selecting) { if (moving) moving = false else leave() }
    picked.singleOrNull()?.let { r -> if (menu) EntryMenu(doc!!.entries[refs.indexOf(r)], r) { menu = false; leave() } }
    if (deleting && picked.isNotEmpty()) Ask(pluralStringResource(R.plurals.delete_selected_title, picked.size, picked.size), stringResource(R.string.delete_selected_text), R.string.delete, { deleting = false }) {
        ui.run { val count = ui.graph.actions.clear(name, picked, deletes = true); leave(); ui.offerUndo(ui.context.resources.getQuantityString(R.plurals.deleted_notes, count, count)) }
    }
    Page(
        if (!selecting) title else pluralStringResource(R.plurals.selected, chosen.size, chosen.size),
        lead = if (!selecting) null else ({ if (moving) Press(Icons.Default.Check, R.string.finish_moving) { moving = false } else Press(Icons.Default.Close, R.string.stop_selecting) { leave() } }),
        fab = { if (n?.isArchive == false && !selecting) AddButton { capture(Capture(notebook = name)) } },
        actions = {
            if (moving && selecting) {
                Press(Icons.Default.ArrowUpward, R.string.move_up) { move(Way.UP) }
                Press(Icons.Default.ArrowDownward, R.string.move_down) { move(Way.DOWN) }
                Press(Icons.AutoMirrored.Filled.ArrowBack, R.string.level_up) { move(Way.OUT) }
                Press(Icons.AutoMirrored.Filled.ArrowForward, R.string.level_down) { move(Way.IN) }
            } else if (selecting) {
                Press(Icons.Default.SwapVert, R.string.move_selected) { moving = true }
                if (n?.isArchive == false) Press(Icons.Default.Archive, R.string.archive) {
                    ui.run { val count = ui.graph.actions.clear(name, picked, deletes = false); leave(); ui.offerUndo(ui.context.resources.getQuantityString(R.plurals.archived_notes, count, count)) }
                }
                Press(Icons.Default.Delete, R.string.delete) { deleting = true }
                if (chosen.size == 1) Press(Icons.Default.MoreVert, R.string.more_actions) { menu = true }
            } else {
                if (n?.isArchive == false) Press(Icons.Default.CleaningServices, R.string.archive_done) { ui.run { sweep(ui, name) } }
                if (archive != null) Press(Icons.Default.Archive, R.string.open_archive) { ui.go(Place.Outline(archive.name)) }
                Press(Icons.Default.Code, R.string.edit_org_text) { ui.go(Place.Editor(name)) }
            }
        },
    ) { space ->
        if (doc == null) return@Page Text(stringResource(R.string.note_gone), Modifier.padding(space).padding(16.dp))
        val shown = remember(doc, closed) { buildList { var i = 0; while (i < doc.entries.size) { add(i); i = if (refs[i].handle in closed) doc.subtree(i).last + 1 else i + 1 } } }
        val alongside = remember(refs, picked) { picked.flatMap { doc.subtree(refs.indexOf(it)).drop(1) }.toSet() }
        val intro = doc.preamble.lines().filter { !it.startsWith("#") && it.isNotBlank() }.joinToString("\n")
        val marks = LocalMarks.current
        // Keep the moving notes on the screen.
        LaunchedEffect(shown, refs) {
            if (!moving || picked.isEmpty()) return@LaunchedEffect
            withFrameNanos { }
            val row = shown.indexOf(refs.indexOf(picked.first())) + if (intro.isEmpty()) 0 else 1
            val view = list.layoutInfo
            val seen = view.visibleItemsInfo.firstOrNull { it.index == row }
            if (row >= 0 && (seen == null || seen.offset < 0 || seen.offset + seen.size > view.viewportEndOffset)) list.animateScrollToItem(row, -view.viewportSize.height / 3)
        }
        LazyColumn(Modifier.fillMaxSize().padding(space), list) {
            if (intro.isNotEmpty()) item { Text(rich(intro, name), Modifier.padding(16.dp)) }
            if (doc.entries.isEmpty()) item { Text(stringResource(R.string.empty_notebook), Modifier.padding(16.dp)) }
            items(shown.size, { refs[shown[it]].handle }) { row ->
                val i = shown[row]
                val e = doc.entries[i]
                val ref = refs[i]
                val on = ref in chosen
                val back = if (on) marks.selected else if (i in alongside) marks.alongside else MaterialTheme.colorScheme.background
                fun pick() { chosen = if (on) chosen - ref else chosen + ref; if (chosen.isEmpty()) moving = false }
                Box(Modifier.animateItem()) {
                    SwipeRow(n, i, ref, back, enabled = !selecting) {
                        EntryRow(
                            e, ref, entryNote(e), lines = 6, canOpen = true, modifier = Modifier.semantics { selected = on }.padding(start = ((e.level - 1).coerceAtMost(6) * 18).dp),
                            dense = true, onHold = ::pick, onTap = if (!selecting) null else ::pick,
                            lead = {
                                if (doc.subtree(i).count() > 1) {
                                    val open = ref.handle !in closed
                                    SmallMark(if (open) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, if (open) R.string.close_heading else R.string.open_heading, MaterialTheme.colorScheme.onSurfaceVariant, ARROW) { closed = if (open) closed + ref.handle else closed - ref.handle }
                                } else Spacer(Modifier.width(ARROW))
                            },
                        )
                    }
                }
            }
            if (doc.entries.isNotEmpty()) item { Hint(R.string.hold_hint, Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) }
            item { Spacer(Modifier.height(96.dp)) }
        }
    }
}

/** The room for the arrow of a heading. Notes with no arrow keep it, so each level lines up. */
private val ARROW = 30.dp

private suspend fun sweep(ui: Ui, name: String) {
    val (moved, stayed) = ui.graph.actions.sweep(name)
    val words = ui.context.resources
    val left = if (stayed == 0) "" else " " + words.getQuantityString(R.plurals.sweep_stayed, stayed, stayed)
    if (moved == 0) ui.say(R.string.sweep_nothing, left) else ui.offerUndo(words.getQuantityString(R.plurals.sweep_moved, moved, moved) + left)
}

/**
 * Swipe right to delete a note, or left to archive it. In an archive, left brings it back.
 * Android's own swipe box also counts a short, fast flick. This one counts only the distance.
 */
@Composable
private fun SwipeRow(n: Notebook, index: Int, ref: EntryRef, color: Color, enabled: Boolean, content: @Composable () -> Unit) {
    val ui = LocalUi.current
    var at by remember(ref) { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }
    val inside = n.doc.subtree(index).count() - 1
    fun act(deletes: Boolean) = ui.run {
        val done = if (deletes) R.string.deleted else if (n.isArchive) R.string.restored else R.string.archived
        if (deletes) ui.graph.actions.delete(ref) else if (n.isArchive) ui.graph.actions.restore(ref) else ui.graph.actions.archive(ref)
        ui.offerUndo(ui.text(done) + if (inside == 0) "" else ", " + ui.context.resources.getQuantityString(R.plurals.with_notes_inside, inside, inside))
    }
    // The part that moves can't also measure the drag, so the whole row does.
    Box(
        Modifier.fillMaxWidth().clipToBounds().onSizeChanged { width = it.width }
            .draggable(rememberDraggableState { move -> at += move }, Orientation.Horizontal, enabled, onDragStopped = {
                val end = at
                if (width > 0 && abs(end) > width / 3f) { animate(end, if (end > 0) width.toFloat() else -width.toFloat(), animationSpec = tween(120)) { x, _ -> at = x }; act(end > 0) }
                // The row goes back in place, in case the file can't be saved.
                animate(at, 0f) { x, _ -> at = x }
            }),
    ) {
        if (at != 0f) {
            val deletes = at > 0
            // Yellow archives and red deletes. The color is full when letting go would act.
            val ready = abs(at) > width / 3f
            val page = MaterialTheme.colorScheme.background
            val full = if (deletes) LocalMarks.current.delete else LocalMarks.current.archive
            val back = if (ready) full else lerp(page, full, 0.45f)
            val front = if (!ready) MaterialTheme.colorScheme.onSurface else if (deletes) LocalMarks.current.onDelete else LocalMarks.current.onArchive
            Row(Modifier.matchParentSize().background(back).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp, if (deletes) Alignment.Start else Alignment.End), Alignment.CenterVertically) {
                Icon(if (deletes) Icons.Default.Delete else if (n.isArchive) Icons.Default.Unarchive else Icons.Default.Archive, null, tint = front)
                Text(stringResource(if (deletes) R.string.delete else if (n.isArchive) R.string.restore else R.string.archive), color = front)
            }
        }
        Box(Modifier.fillMaxWidth().offset { IntOffset(at.roundToInt(), 0) }.background(color)) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun States(entry: Entry, onPick: (String?) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    FilterChip(entry.state == null, { onPick(null) }, { Text(stringResource(R.string.plain_note)) })
    entry.keywords.all.forEach { s -> FilterChip(entry.state == s, { onPick(s) }, { Text(stateName(s)) }) }
}

@Composable
fun stateName(state: String): String = when (state) { "TODO" -> stringResource(R.string.state_todo); "DONE" -> stringResource(R.string.state_done); else -> state }

private val MARKS = Regex("""\[\[([^]]+)](?:\[([^]]+)])?]|(https?://[^\s>\])]+)|(?<![\w*])\*(\S(?:[^*\n]*\S)?)\*(?!\w)|(?<![\w/:])/(\S(?:[^/\n]*\S)?)/(?!\w)|(?<![\w=])=(\S(?:[^=\n]*\S)?)=(?!\w)|(?<![\w~])~(\S(?:[^~\n]*\S)?)~(?!\w)|(?<![\w+])\+(\S(?:[^+\n]*\S)?)\+(?!\w)""")

/** Shows org's bold, italic, code, strike and links. Links open if [from] names the notebook. */
@Composable
fun rich(text: String, from: String? = null): AnnotatedString {
    val ui = if (from == null) null else LocalUi.current
    val link = SpanStyle(MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline)
    return buildAnnotatedString {
        var at = 0
        for (m in MARKS.findAll(text)) {
            append(text, at, m.range.first)
            val g = m.groupValues
            when {
                g[1].isNotEmpty() -> if (ui != null && from != null) withLink(LinkAnnotation.Clickable(g[1]) { ui.open(g[1], from) }) { withStyle(link) { append(g[2].ifEmpty { g[1] }) } } else withStyle(SpanStyle(link.color)) { append(g[2].ifEmpty { g[1] }) }
                g[3].isNotEmpty() -> withLink(LinkAnnotation.Url(g[3])) { withStyle(link) { append(g[3]) } }
                g[4].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[4]) }
                g[5].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[5]) }
                g[6].isNotEmpty() || g[7].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = MaterialTheme.colorScheme.surfaceContainerHighest)) { append(g[6] + g[7]) }
                else -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(g[8]) }
            }
            at = m.range.last + 1
        }
        append(text, at, text.length)
    }
}

private val BOX = Regex("""^(\s*)([-+]|\d+[.)])\s+\[([ Xx-])]\s?(.*)$""")

@Composable
private fun Body(entry: Entry, from: String, onToggle: (Int) -> Unit) = Column {
    entry.body.splitLines().map { it.trimEnd('\n', '\r') }.dropLastWhile { it.isBlank() }.forEachIndexed { i, line ->
        val box = BOX.find(line)
        if (box == null) Text(rich(line, from), style = if (line.trimStart().startsWith("|") || line.trimStart().startsWith("#+")) MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge)
        else {
            val on = box.groupValues[3] in listOf("X", "x")
            Row(Modifier.fillMaxWidth().clickable { onToggle(i) }.padding(start = (box.groupValues[1].length * 6).dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (on) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank, stringResource(if (on) R.string.mark_open else R.string.mark_done), Modifier.size(22.dp), MaterialTheme.colorScheme.primary)
                Text(rich(box.groupValues[4], from), Modifier.padding(start = 8.dp), textDecoration = if (on) TextDecoration.LineThrough else null)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoteScreen(start: EntryRef) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val loaded by ui.graph.notes.loaded.collectAsState()
    val ref = start
    val found = remember(books, ref) { books.find(ref) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    if (found == null) return Page(ref.title) { if (loaded) Text(stringResource(R.string.note_gone), Modifier.padding(it).padding(16.dp)) }
    val e = found.entry
    LaunchedEffect(ref, found.entry) { ui.graph.notes.seen(ref) }
    // A new title or notebook changes the reference, so follow it.
    fun follow(next: EntryRef?) { if (next != null && next != ref) ui.replace(Place.Note(next)) }

    panel?.let { EntryPanel(it, e, ref, { panel = null }, ::follow) }
    if (deleting) DeleteQuestion(e, ref, { deleting = false }) { ui.back() }

    ColumnPage(found.notebook.label, actions = {
        if (!editing) Press(Icons.Default.Edit, R.string.edit) { editing = true }
        Press(Icons.Default.MoreVert, R.string.more_actions) { menu = true }
        DropdownMenu(menu, { menu = false }) {
            fun pick(block: () -> Unit): () -> Unit = { menu = false; block() }
            DropdownMenuItem({ Text(stringResource(R.string.edit_org_text)) }, pick { ui.go(Place.Editor(ref.notebook, ref)) })
            DropdownMenuItem({ Text(stringResource(R.string.move)) }, pick { panel = Panel.MOVE })
            DropdownMenuItem({ Text(stringResource(R.string.show_in_notebook)) }, pick { ui.go(Place.Outline(ref.notebook)) })
            if (found.notebook.isArchive) DropdownMenuItem({ Text(stringResource(R.string.restore)) }, pick { ui.back(); ui.run { ui.graph.actions.restore(ref); ui.sayWithUndo(R.string.restored) } })
            else DropdownMenuItem({ Text(stringResource(R.string.archive)) }, pick { ui.back(); ui.run { ui.graph.actions.archive(ref); ui.sayWithUndo(R.string.archived) } })
            DropdownMenuItem({ Text(stringResource(R.string.delete)) }, pick { deleting = true })
        }
    }) {
        if (ref.path.size > 1) Hint(ref.path.dropLast(1).joinToString(" › ") { plain(it) })
        if (editing) {
            var title by rememberSaveable { mutableStateOf(e.title) }
            var text by rememberSaveable { mutableStateOf(e.text) }
            Field(R.string.title, title) { title = it }
            Field(R.string.text, text, lines = 6) { text = it }
            Row2 {
                Button({ editing = false; ui.run { follow(ui.graph.actions.change(ref) { old -> old.withHeadline(title = title.trim()).let { if (text == e.text) it else it.withText(text) } }) } }, enabled = title.isNotBlank()) { Text(stringResource(R.string.save_note)) }
                TextButton({ editing = false }) { Text(stringResource(R.string.cancel)) }
            }
        } else Text(rich(e.title, ref.notebook), Modifier.fillMaxWidth().clickable { editing = true }.padding(vertical = 8.dp), style = MaterialTheme.typography.headlineSmall)

        States(e) { s -> ui.run { ui.graph.actions.setState(ref, s)?.let { next -> follow(next); val after = ui.graph.notes.notebooks.value.find(next)?.entry; if (s != null && e.keywords.isDone(s) && after?.isDone == false) (after.deadline ?: after.scheduled)?.let { ui.sayWithUndo(R.string.done_next_date, shortDay(it.date)) } } } }
        FlowRow(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            if (e.scheduled == null && e.deadline == null) AssistChip({ panel = Panel.WHEN }, { Text(stringResource(R.string.set_dates)) }, leadingIcon = { Icon(Icons.Default.Event, null, Modifier.size(18.dp)) })
            listOfNotNull(e.scheduled?.let { it to R.string.starts_when }, e.deadline?.let { it to R.string.due_when }).forEach { (s, label) ->
                AssistChip({ panel = Panel.WHEN }, { Text(stringResource(label, listOfNotNull(shortDay(s.date), s.time?.let { com.collintfr.reorgz.alarm.Notifications.clock(s.date.atTime(it)) }, s.repeater?.let { repeatText(it).lowercase() }).joinToString(", "))) }, leadingIcon = { Icon(Icons.Default.Event, null, Modifier.size(18.dp)) })
            }
            AssistChip({ panel = Panel.ALARM }, { Text(stringResource(if (AppTags.ALARM in e.tags) R.string.alarm_on else R.string.set_alarm)) }, leadingIcon = { Icon(Icons.Default.Alarm, null, Modifier.size(18.dp), if (AppTags.ALARM in e.tags) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) })
            AssistChip({ panel = Panel.TAGS }, { Text(e.tags.joinToString(", ").ifEmpty { stringResource(R.string.set_tags) }) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Label, null, Modifier.size(18.dp)) })
            var pickPriority by remember { mutableStateOf(false) }
            AssistChip({ pickPriority = true }, {
                Text(e.priority?.let { stringResource(R.string.priority_is, it.toString()) } ?: stringResource(R.string.priority))
                DropdownMenu(pickPriority, { pickPriority = false }) {
                    (listOf(null) + listOf('A', 'B', 'C')).forEach { p -> DropdownMenuItem({ Text(p?.toString() ?: stringResource(R.string.none)) }, { pickPriority = false; ui.run { ui.graph.actions.change(ref) { it.withHeadline(priority = p) } } }) }
                }
            })
        }
        e.repeatUntil?.let { Hint(stringResource(R.string.repeats_until, shortDay(it))) }
        if (!editing) {
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            if (e.text.isEmpty()) TextButton({ editing = true }) { Text(stringResource(R.string.add_text)) }
            else Body(e, ref.notebook) { line -> ui.run { ui.graph.actions.change(ref) { it.toggleCheckbox(line) } } }
        }
        val children = found.notebook.doc.childrenOf(found.index)
        if (children.isNotEmpty()) {
            Heading(R.string.notes_inside)
            children.forEach { c -> EntryRow(found.notebook.doc.entries[c], found.notebook.ref(c), entryNote(found.notebook.doc.entries[c])) }
        }
        var adding by remember { mutableStateOf(false) }
        if (adding) AskText(R.string.new_inside, R.string.title, "", R.string.add_note, { adding = false }) { t -> ui.run { ui.graph.actions.add(ref.notebook, ref) { k -> Entry.create(1, t, keywords = k) } } }
        TextButton({ adding = true }) { Text(stringResource(R.string.new_inside)) }
        val shown = e.properties.filterNot { it.name.startsWith("ALARM_") || it.name == "REPEAT_UNTIL" }
        if (shown.isNotEmpty()) {
            Heading(R.string.properties)
            shown.forEach { Hint("${it.name}: ${it.value}") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CaptureSheet(start: Capture, onClose: () -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings = ui.graph.settings.value
    val lines = start.text.trim().lines()
    var title by rememberSaveable { mutableStateOf(lines.first().take(200)) }
    var text by rememberSaveable { mutableStateOf(if (lines.first().length > 200) start.text.trim() else lines.drop(1).joinToString("\n").trim()) }
    var isTask by rememberSaveable { mutableStateOf(start.text.isEmpty()) }
    var notebook by rememberSaveable { mutableStateOf(start.notebook ?: settings.inbox) }
    var parent by remember { mutableStateOf<EntryRef?>(null) }
    // The dates, tags and alarm of the new entry, before it goes into a notebook.
    var draft by remember { mutableStateOf(Entry.create(1, "x", tags = if (start.alarm) listOf(AppTags.ALARM) else emptyList()).let { e -> if (start.day == null) e else e.withPlan("SCHEDULED", Timestamp(start.day)) }) }
    var panel by remember { mutableStateOf(if (start.alarm) Panel.WHEN else null) }
    val focus = remember { FocusRequester() }

    when (panel) {
        Panel.WHEN -> return WhenSheet(draft, { panel = null }) { draft = it(draft); panel = if (start.alarm && AlarmPlan.isPlain(draft)) Panel.ALARM else null }
        Panel.TAGS -> return TagSheet(draft.tags, { panel = null }) { tags -> val ask = AppTags.ALARM in tags && AppTags.ALARM !in draft.tags; draft = draft.withHeadline(tags = tags); panel = if (ask) Panel.ALARM else null }
        Panel.ALARM -> return AlarmSheet(draft, { panel = null }) { draft = it(draft); panel = null }
        Panel.MOVE -> return MoveSheet(null, { panel = null }) { n, p -> notebook = n; parent = p; panel = null }
        null -> Unit
    }
    Sheet(stringResource(R.string.new_note), onClose) {
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.title)) })
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.text)) }, minLines = 2, maxLines = 8)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(isTask, { isTask = !isTask }, { Text(stringResource(R.string.task)) })
            val date = draft.scheduled ?: draft.deadline
            FilterChip(date != null, { panel = Panel.WHEN }, { Text(date?.let { shortDay(it.date) } ?: stringResource(R.string.set_dates)) })
            FilterChip(draft.tags.isNotEmpty(), { panel = Panel.TAGS }, { Text(draft.tags.joinToString(", ").ifEmpty { stringResource(R.string.set_tags) }) })
            val label = books.firstOrNull { it.name == notebook }?.label ?: notebook.removeSuffix(".org")
            FilterChip(false, { panel = Panel.MOVE }, { Text(stringResource(R.string.save_in, listOfNotNull(label, parent?.let { plain(it.title) }).joinToString(" › "))) })
        }
        Button({
            onClose()
            ui.run {
                val made = ui.graph.actions.add(notebook, parent) { k ->
                    draft.withKeywords(k).withHeadline(title = title.trim(), state = if (isTask) k.todo.first() else null).let { if (text.isBlank()) it else it.withText(text) }
                }
                ui.graph.actions.useTags(draft.tags)
                ui.sayWithUndo(if (made == null) R.string.not_saved else R.string.note_saved)
            }
        }, Modifier.fillMaxWidth(), enabled = title.isNotBlank()) { Text(stringResource(R.string.save_note)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(start: String) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    var text by rememberSaveable { mutableStateOf(start) }
    var saving by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val hits = remember(books, text) {
        val q = Query.parse(text)
        if (text.isBlank()) emptyList() else books.filter { !it.isArchive || "b." in text }.flatMap { n -> n.doc.entries.indices.filter { q.matches(n.doc, it, n.name, today) }.map { Query.Target(n.doc, it, n.name, today) to n } }.sortedWith { a, b -> q.comparator().compare(a.first, b.first) }
    }
    if (saving) AskText(R.string.save_search, R.string.name, "", R.string.save_search, { saving = false }) { name -> ui.graph.settings.update { it.copy(searches = it.searches.filter { s -> s.name != name } + SavedSearch(name, text)) } }
    Page(stringResource(R.string.search)) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search_label)) }, singleLine = true)
                    FlowRow(Modifier.padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
                        settings.searches.forEach { s ->
                            FilterChip(text == s.query, { text = s.query }, { Text(s.name) })
                        }
                        if (text.isNotBlank() && settings.searches.none { it.query == text }) AssistChip({ saving = true }, { Text(stringResource(R.string.save_search)) })
                        if (settings.searches.any { it.query == text }) AssistChip({ ui.graph.settings.update { it.copy(searches = it.searches.filter { s -> s.query != text }) } }, { Text(stringResource(R.string.delete_search)) })
                    }
                    if (text.isBlank()) {
                        Heading(R.string.search_examples)
                        listOf("it.todo" to R.string.example_open, "s.today" to R.string.example_today, "d.7d .it.done" to R.string.example_due, "t.work" to R.string.example_tag, "b.home bill" to R.string.example_words, "p.a o.d" to R.string.example_priority).forEach { (q, about) ->
                            Row(Modifier.fillMaxWidth().clickable { text = q }.padding(vertical = 8.dp), Arrangement.spacedBy(12.dp)) { Text(q, Modifier.width(110.dp), fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary); Hint(about) }
                        }
                    } else Hint(pluralStringResource(R.plurals.results, hits.size, hits.size))
                }
            }
            items(hits.size) { i -> val (t, n) = hits[i]; val e = n.doc.entries[t.index]; EntryRow(e, n.ref(t.index), listOf(entryNote(e), n.label).filter { it.isNotEmpty() }.joinToString(" · ")) }
        }
    }
}
