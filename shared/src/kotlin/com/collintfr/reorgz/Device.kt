package com.collintfr.reorgz

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import com.collintfr.reorgz.core.Notice
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.Folder
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.ui.Capture
import com.collintfr.reorgz.ui.Place
import java.io.File

/** What a phone and a computer do in different ways. Everything else is the same code. */
interface Device {
    /** The folder for the app's own files. */
    val home: File
    /** Keeps the user's passwords and keys safe. */
    val box: Box
    /** The ways to sync that the user can set up here. */
    val services: List<Service>

    fun text(id: Int, vararg values: Any): String
    fun count(id: Int, count: Int, vararg values: Any): String
    /** Returns null if the user must pick a folder. */
    fun openFolder(address: String): Folder?
    fun isOnline(): Boolean
    /** Opens a web address or a file in another app. Returns false if no app can do that. */
    fun open(address: String): Boolean
    fun copy(text: String)
    /** Tells the user that sync needs them, or takes that back. */
    fun onSync(service: Service, notice: Notice, detail: String)
    /** Syncs again at this time, after a failure. */
    fun retrySync(at: Long?)
    /** The user reads this chat now, so its notification can go. */
    fun hasSeen(chat: String)
    val playsSounds: Boolean
    /** Plays an alarm sound once. Returns null if that isn't possible. */
    fun play(sound: String, onEnd: () -> Unit): AutoCloseable?

    /** True if the user chose dark colors for the whole device. */
    @Composable fun isDark(): Boolean
    /** The colors that the user chose for the whole device, if there are any. */
    @Composable fun colors(isDark: Boolean): ColorScheme?
    @Composable fun OnBack(isOn: Boolean, back: () -> Unit)
    /** Turns speech into text. It shows nothing on a device that can't. */
    @Composable fun VoiceButton(onWords: (String) -> Unit)
    /** Lets the user share the contacts of this device. It shows nothing on a device that has none. */
    @Composable fun ContactsSwitch()
    /** The screens that only this device has. */
    @Composable fun Screen(place: Place, capture: (Capture) -> Unit)
}
