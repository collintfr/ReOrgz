package com.collintfr.reorgz.data

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class SavedSearch(val name: String, val query: String)

@Serializable
data class WebDavSettings(val on: Boolean = false, val url: String = "", val user: String = "", val certificate: String = "")

@Serializable
data class GitSettings(
    val on: Boolean = false, val url: String = "", val branch: String = "main", val user: String = "",
    val authorName: String = "ReOrgz", val authorEmail: String = "reorgz@localhost", val knownHosts: Map<String, String> = emptyMap(),
) {
    val usesSsh: Boolean get() = url.startsWith("ssh://") || Regex("^[^/@]+@[^/:]+:.*").matches(url)
}

@Serializable
data class SyncthingSettings(val on: Boolean = false, val url: String = "https://127.0.0.1:8384")

/** How one widget looks. The calendar uses only [showDone]. [rows] 0 means as many as fit. */
@Serializable
data class WidgetLook(val days: Int = 7, val rows: Int = 0, val textSize: Int = 14, val search: String = "", val showBackground: Boolean = true, val showDone: Boolean = false, val view: SavedAgendaView = AgendaView.TODAY)

@Serializable
data class AppSettings(
    val folder: String = "", val ready: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM, val phoneColors: Boolean = true, val pureBlack: Boolean = true,
    val inbox: String = "inbox.org", val agendaDays: Int = 7,
    /** How many days ahead "Upcoming" looks. */
    val comingDays: Int = 14, val showText: Boolean = true,
    val agendaDone: Boolean = false, val calendarDone: Boolean = false,
    val weekStartsMonday: Boolean = true,
    val reminders: SavedReminders = defaultReminders(),
    /** The address of the user's own server, which runs Thoughty. */
    val server: String = "",
    /** Keeps a connection to the server while the app is closed, so that news comes right away. */
    val staysConnected: Boolean = false,
    /** Sends the phone's contacts to the server. */
    val sendsContacts: Boolean = false,
    /** The speech service. The rest is from before Thoughty moved to the server. */
    val thoughty: SavedThoughty = defaultThoughty(),
    val webDav: WebDavSettings = WebDavSettings(), val git: GitSettings = GitSettings(), val syncthing: SyncthingSettings = SyncthingSettings(),
    val syncMinutes: Int = 30, val checkUpdates: Boolean = true,
    val recentTags: List<String> = emptyList(),
    val searches: List<SavedSearch> = emptyList(),
    val widgets: Map<Int, WidgetLook> = emptyMap(),
    val lastSummary: Moment? = null,
    /** Reminders and tasks from before Thoughty moved to the server. */
    val coming: List<SavedSentReminder> = emptyList(),
    val tasks: List<SavedTask> = emptyList(),
) {
    /** Before it was a view of its own, 0 hid this group. */
    val upcomingDays: Int get() = if (comingDays == 0) 14 else comingDays

    /** True if the user turned on a way to sync. */
    val syncs: Boolean get() = webDav.on || git.on || syncthing.on

    /** The first day of the week that [day] is in. */
    fun weekStart(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(if (weekStartsMonday) DayOfWeek.MONDAY else DayOfWeek.SUNDAY))
}

fun Store<AppSettings>.updateReminders(change: (ReminderSettings) -> ReminderSettings) { update { it.copy(reminders = change(it.reminders)) } }

/** How many weeks a calendar needs for [month], if [first] is the first day that it shows. */
fun weeksIn(month: YearMonth, first: LocalDate): Int = (ChronoUnit.DAYS.between(first, month.atEndOfMonth()) / 7 + 1).toInt()

/** Locks and unlocks small pieces of data. */
interface Box {
    fun lock(data: ByteArray): ByteArray
    fun unlock(data: ByteArray): ByteArray
}

/** Uses a key that never leaves the phone's secure hardware. */
class PhoneBox : Box {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    override fun lock(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(data)
    }

    override fun unlock(data: ByteArray): ByteArray =
        Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12)) }.doFinal(data, 12, data.size - 12)

    private companion object {
        const val ALIAS = "reorgz"
        const val MODE = "AES/GCM/NoPadding"
    }
}

/** Passwords and keys. The file holds them locked, and backups leave it out. */
class Secrets(file: File, private val box: Box) {
    private val store = Store(file, MapSerializer(String.serializer(), String.serializer()), emptyMap())

    operator fun get(name: String): String =
        store.value[name]?.let { runCatching { String(box.unlock(Base64.getDecoder().decode(it))) }.getOrNull() }.orEmpty()

    operator fun set(name: String, value: String) {
        store.update { if (value.isEmpty()) it - name else it + (name to Base64.getEncoder().encodeToString(box.lock(value.toByteArray()))) }
    }

    fun has(name: String): Boolean = name in store.value

    companion object {
        const val WEBDAV = "webdav"
        const val GIT_TOKEN = "git.token"
        const val GIT_KEY = "git.key"
        const val SYNCTHING = "syncthing"
        const val SERVER = "server"
        /** From before Thoughty moved to the server. */
        const val MODEL = "model"
        const val VOICE = "voice"
    }
}
