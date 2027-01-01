package com.collintfr.reorgz.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.collintfr.reorgz.R

/** What is around a page: all of a phone, a tab of the desktop app, or the panel at its side. */
enum class Frame { PHONE, TAB, PANEL }

val LocalFrame = staticCompositionLocalOf { Frame.PHONE }

@Composable
fun isPhone(): Boolean = LocalFrame.current == Frame.PHONE

/** How many menus and questions lie over the pages. Keys that act on a page must wait for them. */
val covers = mutableIntStateOf(0)

@Composable
internal fun Covers() = DisposableEffect(Unit) { covers.intValue++; onDispose { covers.intValue-- } }

/** The last place of the mouse, so that a menu opens there. */
val LocalPointer = staticCompositionLocalOf { { IntOffset.Zero } }

/** Runs [act] when the user presses the right mouse button. */
@Composable
fun Modifier.onRightClick(act: () -> Unit): Modifier {
    val now = rememberUpdatedState(act)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed && event.changes.none { it.isConsumed }) { event.changes.forEach { it.consume() }; now.value() }
            }
        }
    }
}

/** Ctrl+Enter saves, from any line of a text box. */
internal fun Modifier.savesWithCtrlEnter(save: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    (e.isCtrlPressed && e.type == KeyEventType.KeyDown && e.key == Key.Enter).also { if (it) save() }
}

/** With a real keyboard, Enter sends the text, and Shift+Enter starts a new line. */
@Composable
internal fun Modifier.sendsWithEnter(send: () -> Unit): Modifier = if (isPhone()) this else onPreviewKeyEvent { e ->
    (e.key == Key.Enter || e.key == Key.NumPadEnter) && !e.isShiftPressed && e.type == KeyEventType.KeyDown && run { send(); true }
}

/** A page on a desktop. It is smaller than on a phone, and the left bar has what every page would repeat. */
@Composable
internal fun DesktopPage(title: String, lead: (@Composable () -> Unit)?, onTitle: (() -> Unit)?, actions: @Composable RowScope.() -> Unit, fab: @Composable () -> Unit, bottom: @Composable () -> Unit, content: @Composable (PaddingValues) -> Unit) {
    val ui = LocalUi.current
    val isPanel = LocalFrame.current == Frame.PANEL
    val goesBack = lead == null && ui.places.size > 1
    Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth().padding(start = if (goesBack || lead != null) 6.dp else 20.dp, end = 10.dp, top = 6.dp, bottom = 4.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                if (lead != null) lead() else if (goesBack) Press(Icons.AutoMirrored.Filled.ArrowBack, R.string.back) { ui.back() }
                if (isPanel) Icon(Icons.Default.AutoAwesome, null, Modifier.padding(end = 10.dp).size(18.dp), LocalMarks.current.thoughty)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Row(if (onTitle == null) Modifier else Modifier.clickable(onClick = onTitle), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (isPanel) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
                        if (onTitle != null) Icon(Icons.Default.ArrowDropDown, null)
                    }
                }
                actions()
                fab()
                ui.onHide?.let { hide -> Press(Icons.Default.Close, R.string.hide_thoughty, onClick = hide) }
            }
        },
        bottomBar = bottom, snackbarHost = { SnackbarHost(ui.snack) }, content = content,
    )
}

/** What slides up from the bottom of a phone is a window in the middle on a desktop. */
@Composable
internal fun DesktopSheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = Dialog(onClose, DialogProperties()) {
    Covers()
    Surface(Modifier.widthIn(max = 520.dp).fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.heightIn(max = 720.dp).verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            content()
        }
    }
}

/** A menu that opens where the user pressed the right mouse button. */
@Composable
fun PointerMenu(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Covers()
    val pointer = LocalPointer.current
    val place = remember {
        val at = pointer()
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(at.x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)), at.y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)))
        }
    }
    Popup(place, onClose, PopupProperties(focusable = true)) {
        Surface(Modifier.width(280.dp), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp), content = content)
        }
    }
}

/** Tells the page's [Ui] how to save what the user typed, for as long as something [changed]. */
@Composable
internal fun SavesItself(changed: Boolean, save: suspend () -> Boolean) {
    val ui = LocalUi.current
    val now = rememberUpdatedState(save)
    DisposableEffect(changed) {
        val act: suspend () -> Boolean = { now.value() }
        if (changed) ui.save = act
        onDispose { if (ui.save === act) ui.save = null }
    }
}
