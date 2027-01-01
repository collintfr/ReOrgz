package com.collintfr.reorgz.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.*
import kotlinx.coroutines.delay

val PAGES = listOf(Place.Agenda, Place.Calendar(), Place.Alarms, Place.Contacts, Place.Thoughty)
private const val CHATS_AT_FIRST = 6
private const val CHATS_MORE = 20

/** One row of the left bar. */
@Composable
private fun Line(
    words: String, icon: ImageVector? = null, isOn: Boolean = false, tint: Color? = null, deep: Int = 0, modifier: Modifier = Modifier, drag: Modifier = Modifier, onRight: (() -> Unit)? = null,
    lead: (@Composable () -> Unit)? = null, end: (@Composable (Boolean) -> Unit)? = null, onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val touches = remember { MutableInteractionSource() }
    val isOver by touches.collectIsHoveredAsState()
    Row(
        modifier.fillMaxWidth().height(34.dp).clip(RoundedCornerShape(10.dp)).background(if (isOn) c.secondaryContainer else Color.Transparent).hoverable(touches)
            .then(if (onRight != null) Modifier.onRightClick(onRight) else Modifier).clickable(role = Role.Button, onClick = onClick).then(drag).semantics { selected = isOn }.padding(start = (10 + deep * 18).dp, end = 4.dp),
        Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
    ) {
        lead?.invoke()
        icon?.let { Icon(it, null, Modifier.size(18.dp), tint ?: if (isOn) c.onSecondaryContainer else c.onSurfaceVariant) }
        Text(words, Modifier.weight(1f), if (isOn) c.onSecondaryContainer else c.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        end?.invoke(isOver)
    }
}

/** The keys for something, in gray. */
@Composable
private fun Keys(keys: String) = MaterialTheme.colorScheme.let { c ->
    Text(keys, Modifier.padding(end = 4.dp).clip(RoundedCornerShape(5.dp)).background(c.surfaceContainerHighest).padding(horizontal = 6.dp, vertical = 2.dp), c.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun Head(words: Int, add: Int, onAdd: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(words), Modifier.weight(1f), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    SmallPress(Icons.Default.Add, add, 16.dp, onClick = onAdd)
}

@Composable
private fun needsYou(desk: Desk): Boolean = desk.graph.thoughty.data.collectAsState().value.state.chats.any { it.need.isNotEmpty() }

/** Every menu of the app: the pages, the notebooks with their headings, and the chats. */
@Composable
fun LeftBar(desk: Desk) = Column(Modifier.width(264.dp).fillMaxHeight().padding(horizontal = 10.dp, vertical = 8.dp)) {
    val here = desk.current.here
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        SyncButton()
        SmallPress(Icons.Default.Menu, R.string.hide_left_bar) { desk.showsLeftBar = false }
    }
    Line(stringResource(R.string.search), Icons.Default.Search, end = { Keys("Ctrl K") }) { desk.finding = true }
    Line(stringResource(R.string.new_note), Icons.Default.EditNote, end = { Keys("Ctrl N") }) { desk.capture = Capture() }
    Spacer(Modifier.height(8.dp))
    val hand = needsYou(desk)
    PAGES.forEach { p ->
        val isThoughty = p == Place.Thoughty
        PageLine(desk, p, p::class == here::class, if (isThoughty) LocalMarks.current.thoughty else null, isThoughty && hand)
    }
    LazyColumn(Modifier.weight(1f)) {
        notebooks(desk, here)
        chats(desk, here)
    }
    PageLine(desk, Place.Settings, here == Place.Settings, null, false)
}

@Composable
private fun PageLine(desk: Desk, page: Place, isOn: Boolean, tint: Color?, hand: Boolean) {
    var menu by remember { mutableStateOf(false) }
    Line(nameOf(desk, page), signOf(page), isOn, tint, onRight = { menu = true }, end = { if (hand) Box(Modifier.padding(end = 6.dp)) { Hand(15.dp) } }) { desk.open(page) }
    if (menu) PointerMenu({ menu = false }) { MenuItems { menu = false }.Item(R.string.open_new_tab) { desk.openTab(page) } }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.notebooks(desk: Desk, here: Place) {
    item("notebooks") {
        val ui = LocalUi.current
        var adding by remember { mutableStateOf(false) }
        if (adding) AskText(R.string.new_notebook, R.string.name, "", R.string.create_notebook, { adding = false }) { name ->
            ui.run { ui.graph.actions.createNotebook(name)?.let { desk.open(Place.Outline(it)) } ?: ui.say(R.string.name_taken) }
        }
        Head(R.string.notebooks, R.string.new_notebook) { adding = true }
    }
    val books = desk.graph.notes.notebooks
    item("books") {
        val all by books.collectAsState()
        Column { all.filterNot { it.isArchive() }.forEach { n -> key(n.name) { NotebookLines(desk, n, here) } } }
    }
}

@Composable
private fun NotebookLines(desk: Desk, n: Notebook, here: Place) {
    val isOpen = n.name in desk.openNotebooks
    var menu by remember { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    val label = stringResource(if (isOpen) R.string.close_notebook else R.string.open_notebook)
    NotebookMenu(n, menu, { menu = false }) { items ->
        PointerMenu({ menu = false }) { MenuItems { menu = false }.run { Item(R.string.open_new_tab) { desk.openTab(Place.Outline(n.name)) }; items() } }
    }
    val carry = LocalCarry.current
    val spot = remember { Any() }
    // Wait a moment over a closed notebook, and it opens, so that a heading can take the note.
    if (!isOpen && carry?.what?.ref != null && carry.under == spot) LaunchedEffect(Unit) { delay(700); desk.openNotebooks += n.name }
    Line(
        n.label(), isOn = here == Place.Outline(n.name), modifier = Modifier.catches({ c -> c.ref?.let { it.notebook != n.name || it.path.size > 1 } == true }, key = spot) { desk.move(it.ref!!, n.name, null) }, onRight = { menu = true },
        lead = {
            Icon(
                if (isOpen) Icons.Default.ExpandMore else Icons.Default.ChevronRight, label,
                Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).clickable { desk.openNotebooks = if (isOpen) desk.openNotebooks - n.name else desk.openNotebooks + n.name }, c.onSurfaceVariant,
            )
            NotebookIcon(n, 20.dp)
        },
    ) { desk.open(Place.Outline(n.name)) }
    if (!isOpen) return
    // Rust copies these for each call, so ask only once for each version of the notebook.
    val headings = remember(n) { n.doc.entries().zip(n.refs()).filter { (e, _) -> e.level <= 2 && !e.isDone } }
    headings.take(HEADINGS).forEach { (e, ref) -> key(ref.handle()) { HeadingLine(desk, e, ref, here == Place.Note(ref)) } }
    if (headings.size > HEADINGS) Line(stringResource(R.string.show_more), deep = 2) { desk.open(Place.Outline(n.name)) }
}

private const val HEADINGS = 40

@Composable
private fun HeadingLine(desk: Desk, e: com.collintfr.orgzly.Entry, ref: EntryRef, isOn: Boolean) {
    var menu by remember { mutableStateOf(false) }
    fun takes(r: EntryRef) = r.notebook != ref.notebook || r != ref && ref.path.take(r.path.size) != r.path && r.path.dropLast(1) != ref.path
    val spot = Modifier.catches({ it.ref?.let(::takes) == true }) { desk.move(it.ref!!, ref.notebook, ref) }
    Line(plain(e.title), isOn = isOn, deep = 1 + e.level, modifier = spot, drag = Modifier.carries { Carried(plain(e.title), ref) }, onRight = { menu = true }) { desk.open(Place.Note(ref)) }
    if (menu) EntryMenu(e, ref) { menu = false }
}

private fun androidx.compose.foundation.lazy.LazyListScope.chats(desk: Desk, here: Place) {
    item("chats") { Head(R.string.chats, R.string.new_chat) { desk.newChat() } }
    item("chat list") {
        val link by desk.graph.thoughty.data.collectAsState()
        var count by remember { mutableIntStateOf(CHATS_AT_FIRST) }
        // The ones that need you come first. The rest keep their order.
        val all = remember(link.state.chats) { link.state.chats.sortedByDescending { it.need.isNotEmpty() } }
        Column {
            if (all.isEmpty()) Hint(R.string.no_chats, Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
            all.take(count).forEach { c -> key(c.id) { ChatLine(desk, c, desk.thoughty != null && c.id == link.state.chat.id) } }
            if (all.size > count) Line(stringResource(R.string.show_more), tint = MaterialTheme.colorScheme.primary) { count += CHATS_MORE }
        }
    }
}

@Composable
private fun ChatLine(desk: Desk, chat: PastChat, isOn: Boolean) {
    val ui = LocalUi.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (renaming) RenameChat(chat.id, chat.title) { renaming = false }
    if (deleting) Ask(stringResource(R.string.delete_chat_title), stringResource(R.string.delete_chat_text), R.string.delete, { deleting = false }) { ui.act(Act.DeleteChat(chat.id)) }
    Line(chat.title, isOn = isOn, onRight = { menu = true }, end = { isOver ->
        if (isOver) SmallPress(Icons.Default.Close, R.string.delete_chat, 14.dp, LocalMarks.current.cross) { deleting = true }
        else if (chat.need.isNotEmpty()) Box(Modifier.padding(end = 6.dp)) { Hand(15.dp) }
    }) { desk.openChat(chat.id) }
    if (menu) PointerMenu({ menu = false }) { MenuItems { menu = false }.run { Item(R.string.rename) { renaming = true }; Item(R.string.delete) { deleting = true } } }
}

/** The left bar when it is hidden: only the signs. */
@Composable
fun Rail(desk: Desk) = Column(Modifier.width(56.dp).fillMaxHeight().padding(vertical = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
    val c = MaterialTheme.colorScheme
    val here = desk.current.here
    @Composable fun one(icon: ImageVector, label: String, isOn: Boolean = false, hand: Boolean = false, act: () -> Unit) =
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (isOn) c.secondaryContainer else Color.Transparent).clickable(role = Role.Button, onClick = act).semantics { contentDescription = label }, Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), if (icon == Icons.Default.AutoAwesome) LocalMarks.current.thoughty else if (isOn) c.onSecondaryContainer else c.onSurfaceVariant)
            if (hand) Box(Modifier.align(Alignment.TopEnd)) { Hand(13.dp) }
        }
    one(Icons.Default.Menu, stringResource(R.string.show_left_bar)) { desk.showsLeftBar = true }
    one(Icons.Default.Search, stringResource(R.string.search)) { desk.finding = true }
    one(Icons.Default.EditNote, stringResource(R.string.new_note)) { desk.capture = Capture() }
    Spacer(Modifier.height(8.dp))
    val hand = needsYou(desk)
    PAGES.forEach { p -> one(signOf(p), nameOf(desk, p), p::class == here::class, hand && p == Place.Thoughty) { desk.open(p) } }
    one(Icons.AutoMirrored.Filled.MenuBook, stringResource(R.string.notebooks), here is Place.Notebooks) { desk.open(Place.Notebooks) }
    Spacer(Modifier.weight(1f))
    SyncButton()
    one(Icons.Default.Settings, stringResource(R.string.settings), here == Place.Settings) { desk.open(Place.Settings) }
}
