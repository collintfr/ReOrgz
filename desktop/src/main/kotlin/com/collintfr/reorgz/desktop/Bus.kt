package com.collintfr.reorgz.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.collintfr.reorgz.data.LOG
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level
import kotlin.concurrent.thread
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

/** The names of the functions are the ones that every Linux desktop uses. */
@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Notifications")
interface NoticeService : DBusInterface {
    fun Notify(app: String, replaces: UInt32, icon: String, title: String, text: String, actions: @JvmSuppressWildcards List<String>, hints: @JvmSuppressWildcards Map<String, Variant<*>>, millis: Int): UInt32
    fun CloseNotification(id: UInt32)
    fun GetCapabilities(): List<String>

    class ActionInvoked(path: String, val id: UInt32, val key: String) : DBusSignal(path, id, key)
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.portal.Settings")
interface LookService : DBusInterface {
    fun Read(group: String, key: String): Variant<*>

    class SettingChanged(path: String, val group: String, val key: String, val value: Variant<*>) : DBusSignal(path, group, key, value)
}

/** The parts of the user's desktop that the app talks to. */
interface Surroundings {
    /** True if the user chose dark colors for the whole computer. */
    val isDark: Boolean
    /** Runs when the user presses a notification, with the chat that it is about. */
    var onPress: (String) -> Unit

    /** Shows a notification about a chat, in place of the one before it. */
    fun show(chat: String, title: String, text: String, open: String, isQuiet: Boolean)
    fun hide(chat: String)
}

/** Talks to the desktop. Without one that answers, the app works, but it shows no notifications. */
class Bus : Surroundings {
    override var isDark by mutableStateOf(false)
        private set
    override var onPress: (String) -> Unit = {}
    private val shown = ConcurrentHashMap<String, UInt32>()

    private var connection: DBusConnection? = null
    @Volatile private var notices: NoticeService? = null
    @Volatile private var readsMarks = false

    init {
        // A desktop that doesn't answer must not hold up the window.
        thread(isDaemon = true, name = "desktop") { connect() }.join(500)
    }

    private fun connect() {
        val c = attempt("No connection to the desktop") { DBusConnectionBuilder.forSessionBus().withShared(false).build() } ?: return
        connection = c
        attempt("No look of the desktop") {
            isDark = means(c.getRemoteObject("org.freedesktop.portal.Desktop", "/org/freedesktop/portal/desktop", LookService::class.java).Read(APPEARANCE, SCHEME))
            c.addSigHandler(LookService.SettingChanged::class.java) { s -> if (s.group == APPEARANCE && s.key == SCHEME) isDark = means(s.value) }
        }
        attempt("No notifications") {
            val service = c.getRemoteObject("org.freedesktop.Notifications", "/org/freedesktop/Notifications", NoticeService::class.java)
            readsMarks = "body-markup" in service.GetCapabilities()
            c.addSigHandler(NoticeService.ActionInvoked::class.java) { s -> shown.entries.firstOrNull { it.value == s.id }?.let { onPress(it.key) } }
            notices = service
        }
    }

    private fun <T> attempt(trouble: String, work: () -> T): T? = try { work() } catch (e: Exception) { LOG.log(Level.INFO, "$trouble: ${e.message}"); null }

    /** The value can be in one box or in two. 1 means dark. */
    private tailrec fun means(value: Any?): Boolean = if (value is Variant<*>) means(value.value) else value is Number && value.toInt() == 1

    override fun show(chat: String, title: String, text: String, open: String, isQuiet: Boolean) {
        val body = if (readsMarks) text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") else text
        val hints = mapOf<String, Variant<*>>("urgency" to Variant((if (isQuiet) 0 else 1).toByte()), "desktop-entry" to Variant("com.collintfr.reorgz"), "suppress-sound" to Variant(isQuiet))
        attempt("No notification") { notices?.Notify("ReOrgz", shown[chat] ?: UInt32(0), "com.collintfr.reorgz", title, body, listOf("default", open), hints, -1) }?.let { shown[chat] = it }
    }

    override fun hide(chat: String) { shown.remove(chat)?.let { id -> attempt("No notification") { notices?.CloseNotification(id) } } }

    private companion object {
        const val APPEARANCE = "org.freedesktop.appearance"
        const val SCHEME = "color-scheme"
    }
}
