package com.collintfr.reorgz.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.rememberVectorPainter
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
import io.github.vinceglb.filekit.FileKit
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
import com.sun.jna.Library
import com.sun.jna.Native
import kotlin.system.exitProcess
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** The app's own folder, by the rules that Linux apps follow. */
private fun home(): File = File(System.getenv("XDG_DATA_HOME")?.takeIf { it.startsWith("/") } ?: (System.getProperty("user.home") + "/.local/share"), "reorgz")

/** Two copies would write the same files. A second one shows the window of the first, and ends. */
private class OneCopy(home: File) {
    init { home.mkdirs() }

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

private interface LibC : Library { fun _exit(code: Int) }

/**
 * Ends the app at once. Java's own way first lets each system library clean up. The graphics library then sometimes
 * waits forever for a window thread that Java has already stopped, and the next start would find this copy still there.
 */
private fun end(): Nothing {
    Native.load("c", LibC::class.java)._exit(0)
    exitProcess(0)
}

fun main() {
    val one = OneCopy(home())
    if (!one.isFirst) exitProcess(0)
    FileKit.init("com.collintfr.reorgz")
    val device = DesktopDevice(home(), Bus())
    val graph = DesktopGraph(device)
    graph.start()
    val saved = Store(File(device.home, "window.json"), SavedDesk.serializer(), SavedDesk())
    Toolkit.getDefaultToolkit().systemEventQueue.push(MiddleClicks())
    application(exitProcessOnExit = false) {
        val scope = rememberCoroutineScope()
        val desk = remember { Desk(graph, scope, saved) }
        val state = rememberWindowState(if (saved.value.isMaximized) WindowPlacement.Maximized else WindowPlacement.Floating, size = DpSize(saved.value.width.dp, saved.value.height.dp))
        Window(
            {
                scope.launch {
                    // A letter typed just now reaches its page first.
                    delay(50)
                    // If something can't be saved, the window stays, and the page says why.
                    if (!desk.saveAll()) return@launch
                    val isMaximized = state.placement != WindowPlacement.Floating
                    desk.keep(if (isMaximized) null else state.size.width.value.toInt(), if (isMaximized) null else state.size.height.value.toInt(), isMaximized)
                    state.isMinimized = true
                    graph.finish()
                    exitApplication()
                }
            },
            state, title = device.text(R.string.app_name), icon = rememberVectorPainter(LOGO), onPreviewKeyEvent = desk::onKey,
            onKeyEvent = { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { if (desk.carry.what != null) { desk.carry.letGo(); true } else device.goBack() }
                // Only a typed letter that no text box took gets here.
                else e.type == KeyEventType.Unknown && desk.onLetter(e.utf16CodePoint.toChar())
            },
        ) {
            device.bus.onPress = { chat -> one.calls.tryEmit(Unit); scope.launch { desk.openChat(chat) } }
            LaunchedEffect(Unit) { one.calls.collect { state.isMinimized = false; window.toFront(); window.mostRecentFocusOwner?.requestFocus() } }
            LaunchedEffect(Unit) { graph.listen() }
            DeskView(desk)
        }
    }
    end()
}
