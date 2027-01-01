package com.collintfr.reorgz.desktop

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.res.Texts
import com.collintfr.reorgz.Device
import com.collintfr.reorgz.core.Notice
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.Folder
import com.collintfr.reorgz.data.LOG
import com.collintfr.reorgz.data.PlainFolder
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.ui.Capture
import com.collintfr.reorgz.ui.Place
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import java.io.IOException
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.logging.Level

/** Keeps keys as they are. Only the user's account can read the folder that they are in. */
private object OpenBox : Box {
    override fun lock(data: ByteArray) = data
    override fun unlock(data: ByteArray) = data
}

/** What a Linux computer does in its own way. */
class DesktopDevice(override val home: File, val bus: Surroundings) : Device {
    init {
        // The keys are in here, so nobody else may look inside.
        home.mkdirs()
        Files.setPosixFilePermissions(home.toPath(), PosixFilePermissions.fromString("rwx------"))
        val secrets = File(home, "secrets.json").toPath()
        if (!Files.exists(secrets)) Files.writeString(Files.createFile(secrets, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))), "{}")
    }

    override val box: Box = OpenBox
    override val services = listOf(Service.GIT)
    override val playsSounds = false

    /** Syncs again at this time. The graph sets it. */
    var onRetry: (Long?) -> Unit = {}

    override fun text(id: Int, vararg values: Any): String = Texts.text(id, values)
    override fun count(id: Int, count: Int, vararg values: Any): String = Texts.count(id, count, values)
    override fun openFolder(address: String): Folder? = if (address.isBlank()) null else PlainFolder(File(address))

    override fun isOnline(): Boolean = try {
        NetworkInterface.networkInterfaces().anyMatch { it.isUp && !it.isLoopback && it.interfaceAddresses.isNotEmpty() }
    } catch (_: IOException) { true }

    override fun open(address: String): Boolean = try {
        // The other program must not get the libraries that this one brings.
        ProcessBuilder("xdg-open", address).apply { environment().remove("LD_LIBRARY_PATH") }
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        true
    } catch (e: IOException) { LOG.log(Level.WARNING, "Can't open a link", e); false }

    override fun copy(text: String) = Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    /** The sign in the left bar shows a problem. */
    override fun onSync(service: Service, notice: Notice, detail: String) { }
    override fun retrySync(at: Long?) = onRetry(at)
    override fun hasSeen(chat: String) { bus.hide(chat) }
    override fun play(sound: String, onEnd: () -> Unit): AutoCloseable? = null

    private val backs = mutableListOf<() -> Unit>()
    /** Does what Escape means now. Returns false if it means nothing. */
    fun goBack(): Boolean = backs.lastOrNull()?.let { it(); true } ?: false

    @Composable override fun isDark(): Boolean = bus.isDark
    @Composable override fun colors(isDark: Boolean): ColorScheme? = null
    @Composable override fun OnBack(isOn: Boolean, back: () -> Unit) {
        val now = rememberUpdatedState(back)
        DisposableEffect(isOn) {
            val act = { now.value() }
            if (isOn) backs += act
            onDispose { backs -= act }
        }
    }
    @Composable override fun VoiceButton(onWords: (String) -> Unit) { }
    @Composable override fun ContactsSwitch() { }
    @Composable override fun Screen(place: Place, capture: (Capture) -> Unit) = DesktopScreen(place)
}
