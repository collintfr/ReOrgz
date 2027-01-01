package com.collintfr.reorgz.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.*

/** A mouse needs less room than a finger, so everything is a bit smaller than on a phone. */
private const val SIZE = 0.9f

/** Everything in the window. */
@Composable
fun DeskView(desk: Desk) {
    val graph = desk.graph
    val settings by graph.settings.flow.collectAsState()
    val window = LocalWindowInfo.current
    val density = LocalDensity.current
    var pointer by remember { mutableStateOf(IntOffset.Zero) }
    // A click with the middle button comes as one with Ctrl, and only the mouse says so.
    var isCtrl by remember { mutableStateOf(false) }
    SideEffect { desk.isNewTab = { isCtrl || window.keyboardModifiers.isCtrlPressed } }
    LaunchedEffect(Unit) { desk.follow() }
    LaunchedEffect(Unit) { for (why in graph.thoughty.refused) (desk.thoughty ?: desk.current).tell(graph.explain(why)) }
    ReOrgzTheme(graph.device, settings) {
        CompositionLocalProvider(
            LocalDensity provides Density(density.density * SIZE, density.fontScale), LocalFrame provides Frame.TAB, LocalPointer provides { pointer }, LocalCarry provides desk.carry, LocalUi provides desk.current,
        ) {
            Surface(
                Modifier.fillMaxSize().pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).let { e -> isCtrl = e.keyboardModifiers.isCtrlPressed; e.changes.firstOrNull()?.let { pointer = it.position.round() } } } },
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                if (settings.ready) Parts(desk) else SetupView()
                desk.capture?.let { c -> CaptureSheet(c) { desk.capture = null } }
                if (desk.finding) Finder(desk)
                desk.carry.what?.let { Shadow(it.words, desk.carry) }
            }
        }
    }
}

/** What the user drags, next to the mouse. */
@Composable
private fun Shadow(words: String, carry: Carry) = Box(Modifier.fillMaxSize()) {
    Surface(
        Modifier.offset { carry.at.round() + IntOffset(12.dp.roundToPx(), 8.dp.roundToPx()) }.widthIn(max = 240.dp), RoundedCornerShape(10.dp),
        MaterialTheme.colorScheme.run { if (carry.over == null) surfaceContainerHighest else primaryContainer }, shadowElevation = 6.dp,
    ) { Text(words, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun Parts(desk: Desk) = Row(Modifier.fillMaxSize()) {
    if (desk.showsLeftBar) LeftBar(desk) else Rail(desk)
    Column(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, bottom = 8.dp, end = 8.dp)) {
        TabRow(desk)
        Panel(Modifier.fillMaxSize()) { Pages(desk) }
    }
    // One Thoughty is enough.
    if (desk.showsThoughty && desk.shown.none { it.here == Place.Thoughty }) Panel(Modifier.width(400.dp).fillMaxHeight().padding(top = 8.dp, bottom = 8.dp, end = 8.dp)) {
        CompositionLocalProvider(LocalUi provides desk.side, LocalFrame provides Frame.PANEL) { Box(Modifier.asks(desk)) { ThoughtyScreen() } }
    }
}

@Composable
private fun Panel(modifier: Modifier, content: @Composable () -> Unit) =
    Surface(modifier, RoundedCornerShape(14.dp), MaterialTheme.colorScheme.background, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), content = content)

/** Drop a note on Thoughty to ask about it. */
@Composable
private fun Modifier.asks(desk: Desk): Modifier = catches({ it.ref != null && desk.current.canAsk(it.ref!!.notebook) }, 14) { desk.askAbout(it.ref!!) }

/** The pages that the user sees. A page with words that aren't saved yet stays alive behind them. */
@Composable
private fun Pages(desk: Desk) {
    val keep = rememberSaveableStateHolder()
    val tabs = desk.tabs
    val gone = remember { mutableSetOf<UInt>() }
    val line = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    Box(Modifier.fillMaxSize()) {
        for (tab in tabs.all) {
            val isShown = tab == tabs.left || tab == tabs.right
            val ui = desk.ui(tab)
            if (isShown || ui.save != null) key(tab) {
                val half = Modifier.layout { m, c ->
                    val isSplit = tabs.right != null
                    val width = if (isSplit) c.maxWidth / 2 else c.maxWidth
                    val p = m.measure(c.copy(minWidth = width, maxWidth = width))
                    layout(c.maxWidth, c.maxHeight) { if (isShown) p.place(if (tab == tabs.right) c.maxWidth - width else 0, 0) }
                }
                Box(half.pointerInput(tab) {
                    awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press && currentTab(desk.tabs) != tab) desk.act(TabAct.Show(tab)) }
                }) {
                    CompositionLocalProvider(LocalUi provides ui) {
                        val place = ui.here
                        keep.SaveableStateProvider("$tab-$place") {
                            if (place == Place.Thoughty) Box(Modifier.fillMaxSize().asks(desk), Alignment.TopCenter) { Box(Modifier.widthIn(max = 820.dp)) { Show(place) { desk.capture = it } } }
                            else Show(place) { desk.capture = it }
                        }
                    }
                }
            }
        }
        if (desk.carry.what?.tab != null) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.5f).catches({ it.tab != null && it.tab != tabs.right }, 14) { desk.act(TabAct.Split(it.tab!!)) })
        if (tabs.right != null) VerticalDivider(Modifier.align(Alignment.Center), color = line)
    }
    SideEffect { gone += tabs.all }
    LaunchedEffect(tabs.all) { gone.filter { it !in tabs.all }.forEach { t -> gone -= t; keep.removeState("$t-${Place.Agenda}") } }
}

/** What a tab or a row in the left bar says about a page. */
@Composable
fun nameOf(desk: Desk, place: Place): String = when (place) {
    Place.Agenda -> stringResource(R.string.agenda)
    is Place.Calendar -> stringResource(R.string.calendar)
    Place.Alarms -> stringResource(R.string.alarms)
    Place.Contacts -> stringResource(R.string.contacts)
    Place.Thoughty -> stringResource(R.string.thoughty)
    Place.Tasks -> stringResource(R.string.scheduled_tasks)
    Place.Sync, Place.GitSetup -> stringResource(R.string.sync)
    Place.ThoughtySetup, Place.ThoughtyWork -> stringResource(R.string.thoughty_settings)
    Place.Services, is Place.SignIn -> stringResource(R.string.services)
    is Place.Calendars -> stringResource(R.string.calendars)
    is Place.Search -> place.query.ifBlank { stringResource(R.string.search) }
    is Place.Note -> plain(place.ref.title)
    is Place.Outline -> desk.graph.notes.notebooks.collectAsState().value.named(place.notebook)?.label() ?: place.notebook
    is Place.Editor -> place.ref?.let { plain(it.title) } ?: place.notebook
    is Place.History -> place.notebook
    is Place.Encoding -> place.notebook
    is Place.Person -> place.contact.name.ifBlank { place.contact.addresses.firstOrNull().orEmpty() }
    else -> stringResource(R.string.settings)
}

fun signOf(place: Place): ImageVector = when (place) {
    Place.Agenda -> Icons.Default.Checklist
    is Place.Calendar, is Place.Calendars -> Icons.Default.CalendarMonth
    Place.Alarms -> Icons.Default.Alarm
    Place.Contacts, is Place.Person -> Icons.Default.Person
    Place.Thoughty, Place.ThoughtyWork, Place.ThoughtySetup -> Icons.Default.AutoAwesome
    Place.Tasks -> Icons.Default.Schedule
    is Place.Search -> Icons.Default.Search
    Place.Sync, Place.GitSetup, is Place.Conflict -> Icons.Default.Sync
    is Place.Outline -> Icons.AutoMirrored.Filled.MenuBook
    is Place.Note -> Icons.Default.Description
    is Place.Editor -> Icons.Default.Code
    is Place.History -> Icons.Default.History
    else -> Icons.Default.Settings
}

@Composable
private fun TabRow(desk: Desk) = Row(Modifier.padding(bottom = 6.dp).height(34.dp).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    for (tab in desk.tabs.all) key(tab) { TabView(desk, tab) }
    SmallPress(Icons.Default.Add, R.string.new_tab) { desk.openTab(Place.Agenda) }
}

@Composable
private fun TabView(desk: Desk, tab: UInt) {
    val c = MaterialTheme.colorScheme
    val tabs = desk.tabs
    val place = desk.ui(tab).here
    val isCurrent = tab == currentTab(tabs)
    val isShown = isCurrent || tab == tabs.left || tab == tabs.right
    var menu by remember { mutableStateOf(false) }
    val name = nameOf(desk, place)
    Row(
        Modifier.catches({ it.tab != null && it.tab != tab }) { desk.act(TabAct.Move(it.tab!!, desk.tabs.all.indexOf(tab).toUInt())) }.widthIn(max = 210.dp).fillMaxHeight().clip(RoundedCornerShape(10.dp)).background(if (isCurrent) c.surfaceContainerHighest else if (isShown) c.surfaceContainerHigh else Color.Transparent)
            .onRightClick { menu = true }.clickable(role = Role.Tab) { if (desk.isNewTab()) desk.close(tab) else desk.act(TabAct.Show(tab)) }.carries { Carried(name, tab = tab) }.semantics { selected = isShown }.padding(start = 12.dp, end = 4.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        Icon(signOf(place), null, Modifier.size(15.dp), if (isCurrent) c.primary else c.onSurfaceVariant)
        Text(name, Modifier.weight(1f, false), if (isShown) c.onSurface else c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
        SmallPress(Icons.Default.Close, R.string.close_tab, 14.dp) { desk.close(tab) }
        if (menu) PointerMenu({ menu = false }) {
            MenuItems { menu = false }.run {
                if (tab != tabs.right) Item(R.string.show_right) { desk.act(TabAct.Split(tab)) }
                if (tabs.right != null) Item(R.string.show_one) { desk.act(TabAct.Join) }
                Item(R.string.close_tab) { desk.close(tab) }
            }
        }
    }
}

/** A small button with only a sign. */
@Composable
fun SmallPress(icon: ImageVector, label: Int, size: Dp = 18.dp, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant, onClick: () -> Unit) {
    val words = stringResource(label)
    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = words }.padding(6.dp)) { Icon(icon, null, Modifier.size(size), tint) }
}

/** What a key does anywhere in the window. */
fun Desk.onKey(e: KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown || !graph.settings.value.ready) return false
    if (e.key == Key.DirectionLeft && e.isAltPressed) { current.let { ui -> if (ui.save != null) ui.run { ui.save?.invoke() } else ui.back() }; return true }
    if (!e.isCtrlPressed || e.isAltPressed) return false
    // A question or a menu comes first.
    if (covers.intValue > 0) return false
    when (e.key) {
        Key.K -> finding = true
        Key.N -> capture = Capture()
        Key.T -> openTab(Place.Agenda)
        Key.W -> close(currentTab(tabs))
        Key.Tab -> act(TabAct.Next(e.isShiftPressed))
        Key.B -> showsLeftBar = !showsLeftBar
        Key.J -> showsThoughty = !showsThoughty
        Key.S -> current.let { ui -> ui.save?.let { save -> ui.run { save() } } }
        else -> return false
    }
    return true
}

/** What a typed letter does when no text box takes it. */
fun Desk.onLetter(letter: Char): Boolean {
    if (covers.intValue > 0 || finding || capture != null) return false
    val decide = thoughty?.decide ?: return false
    when (letter) { 'a' -> decide(true); 'r' -> decide(false); else -> return false }
    return true
}
