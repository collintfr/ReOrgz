package com.collintfr.reorgz

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.alarm.RingService
import com.collintfr.reorgz.core.Notice
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.Folder
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.ui.Capture
import com.collintfr.reorgz.ui.PhoneScreen
import com.collintfr.reorgz.ui.Place
import com.collintfr.reorgz.work.SyncWorker
import java.io.File

/** What only an Android phone can do. */
class PhoneDevice(private val app: ReOrgzApp) : Device {
    override val home: File get() = app.filesDir
    override val box: Box get() = ReOrgzApp.box
    override val services = listOf(Service.SYNCTHING, Service.WEBDAV, Service.GIT)
    override val playsSounds = true

    override fun text(id: Int, vararg values: Any): String = app.getString(id, *values)
    override fun count(id: Int, count: Int, vararg values: Any): String = app.resources.getQuantityString(id, count, *values)
    override fun openFolder(address: String): Folder? = ReOrgzApp.openFolder(app, address)

    override fun isOnline(): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java)
        return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    override fun open(address: String): Boolean {
        val place = address.toUri()
        val intent = Intent(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (place.scheme == "content") intent.setDataAndType(place, app.contentResolver.getType(place)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) else intent.data = place
        return try { app.startActivity(intent); true } catch (_: ActivityNotFoundException) { false }
    }

    override fun copy(text: String) = app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ReOrgz", text))
    override fun onSync(service: Service, notice: Notice, detail: String) = Notifications.sync(app, service, notice, detail)
    override fun retrySync(at: Long?) = SyncWorker.retry(app, at)
    override fun hasSeen(chat: String) = Notifications.thoughtyDone(app, chat)

    override fun play(sound: String, onEnd: () -> Unit): AutoCloseable? {
        val player = MediaPlayer.create(app, RingService.FILES[sound] ?: R.raw.gentle_guitar) ?: return null
        player.setOnCompletionListener { onEnd() }
        player.start()
        return AutoCloseable { player.release() }
    }

    @Composable
    override fun isDark(): Boolean = isSystemInDarkTheme()

    @Composable
    override fun colors(isDark: Boolean): ColorScheme = LocalContext.current.let { if (isDark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }

    @Composable
    override fun OnBack(isOn: Boolean, back: () -> Unit) = BackHandler(isOn, back)

    @Composable
    override fun VoiceButton(onWords: (String) -> Unit) = com.collintfr.reorgz.ui.VoiceButton(onWords)

    @Composable
    override fun ContactsSwitch() = com.collintfr.reorgz.ui.ContactsSwitch()

    @Composable
    override fun Screen(place: Place, capture: (Capture) -> Unit) = PhoneScreen(place)
}
