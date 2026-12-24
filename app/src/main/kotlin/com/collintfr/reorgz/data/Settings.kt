package com.collintfr.reorgz.data

import com.collintfr.reorgz.core.thoughty.ScheduledTask
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.collintfr.reorgz.core.Moment
import com.collintfr.reorgz.core.ReminderSettings
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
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
data class WidgetLook(val days: Int = 7, val rows: Int = 0, val textSize: Int = 14, val search: String = "", val showBackground: Boolean = true, val showDone: Boolean = false)

@Serializable
data class AppSettings(
    val folder: String = "", val ready: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM, val phoneColors: Boolean = true, val pureBlack: Boolean = true,
    val inbox: String = "inbox.org", val agendaDays: Int = 7,
    /** How many days ahead "Coming up" looks. 0 hides it. */
    val comingDays: Int = 14, val comingOpen: Boolean = true, val showText: Boolean = true,
    val agendaDone: Boolean = false, val calendarDone: Boolean = false,
    val weekStartsMonday: Boolean = true,
    val reminders: ReminderSettings = ReminderSettings(), val thoughty: ThoughtySettings = ThoughtySettings(),
    val webDav: WebDavSettings = WebDavSettings(), val git: GitSettings = GitSettings(), val syncthing: SyncthingSettings = SyncthingSettings(),
    val syncMinutes: Int = 30, val checkUpdates: Boolean = true,
    val recentTags: List<String> = emptyList(),
    val searches: List<SavedSearch> = emptyList(),
    val widgets: Map<Int, WidgetLook> = emptyMap(),
    val lastSummary: Moment? = null, val lastReview: Moment? = null,
    /** Reminders from Thoughty that are still to come. */
    val coming: List<SentReminder> = emptyList(),
    val tasks: List<ScheduledTask> = emptyList(),
)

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
        const val MODEL = "model"
        const val VOICE = "voice"
    }
}
