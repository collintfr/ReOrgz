package com.collintfr.reorgz.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.collintfr.reorgz.R
import com.collintfr.reorgz.data.Store
import java.awt.AWTEvent
import java.awt.EventQueue
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.FileChannel
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.StandardOpenOption
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The app's own folder, by the rules that Linux apps follow. */
private fun home(): File = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: (System.getProperty("user.home") + "/.local/share"), "reorgz")

/** Two copies would write the same files. A second one shows the window of the first, and ends. */
private class OneCopy(home: File) {
    private val address = UnixDomainSocketAddress.of(File(home, "window").path)
    private val lock = FileChannel.open(File(home, "lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock()
    val isFirst = lock != null
    val calls = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        if (isFirst) {
            address.path.toFile().delete()
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address)
            thread(isDaemon = true, name = "one copy") { while (true) { server.accept().close(); calls.tryEmit(Unit) } }
        } else runCatching { SocketChannel.open(address).close() }
    }
}

/** Turns a click with the middle button into one with Ctrl, which opens a new tab. */
private class MiddleClicks : EventQueue() {
    override fun dispatchEvent(event: AWTEvent) = super.dispatchEvent(
        if (event is MouseEvent && event.button == MouseEvent.BUTTON2 && event.id in MouseEvent.MOUSE_FIRST..MouseEvent.MOUSE_LAST) event.run {
            val isDown = if (id == MouseEvent.MOUSE_RELEASED) 0 else InputEvent.BUTTON1_DOWN_MASK
            MouseEvent(component, id, `when`, modifiersEx and InputEvent.BUTTON2_DOWN_MASK.inv() or InputEvent.CTRL_DOWN_MASK or isDown, x, y, xOnScreen, yOnScreen, clickCount, false, MouseEvent.BUTTON1)
        } else event,
    )
}

fun main() {
    val device = DesktopDevice(home())
    val one = OneCopy(device.home)
    if (!one.isFirst) exitProcess(0)
    val graph = DesktopGraph(device)
    graph.start()
    val saved = Store(File(device.home, "window.json"), SavedDesk.serializer(), SavedDesk())
    Toolkit.getDefaultToolkit().systemEventQueue.push(MiddleClicks())
    application {
        val scope = rememberCoroutineScope()
        val desk = remember { Desk(graph, scope, saved) }
        val state = rememberWindowState(if (saved.value.isMaximized) WindowPlacement.Maximized else WindowPlacement.Floating, size = DpSize(saved.value.width.dp, saved.value.height.dp))
        Window(
            {
                scope.launch {
                    // If something can't be saved, the window stays, and the page says why.
                    if (!desk.saveAll()) return@launch
                    val isMaximized = state.placement != WindowPlacement.Floating
                    desk.keep(if (isMaximized) null else state.size.width.value.toInt(), if (isMaximized) null else state.size.height.value.toInt(), isMaximized)
                    state.isMinimized = true
                    graph.finish()
                    exitApplication()
                }
            },
            state, title = device.text(R.string.app_name), onPreviewKeyEvent = desk::onKey,
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) device.goBack()
                // Only a typed letter that no text box took gets here.
                else e.type == KeyEventType.Unknown && desk.onLetter(e.utf16CodePoint.toChar())
            },
        ) {
            LaunchedEffect(Unit) { one.calls.collect { state.isMinimized = false; window.toFront(); window.requestFocus() } }
            LaunchedEffect(Unit) {
                graph.settings.flow.map { it.server }.distinctUntilChanged().collectLatest {
                    graph.thoughty.isOpen.value = true
                    try { graph.thoughty.follow(); awaitCancellation() } finally { graph.thoughty.isOpen.value = false }
                }
            }
            DeskView(desk)
        }
    }
}
