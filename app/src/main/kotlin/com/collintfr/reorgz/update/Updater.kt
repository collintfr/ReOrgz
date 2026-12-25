package com.collintfr.reorgz.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.app
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.data.Store
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** [told] is the version that the user got a notification about, so that each one tells them once. */
@Serializable
data class UpdateData(val found: SavedUpdate? = null, val told: String = "")

enum class UpdateStep { IDLE, CHECKING, CURRENT, DOWNLOADING, INSTALLING, NO_ANSWER, BAD_FILE, NOT_INSTALLED }

/** Finds new versions of the app on GitHub, and installs one when the user asks. */
class Updater(private val http: OkHttpClient, private val data: Store<UpdateData>, private val file: File, val current: String, private val address: String = LATEST) {
    val step = MutableStateFlow(UpdateStep.IDLE)
    /** From 0 to 1. */
    val progress = MutableStateFlow(0f)
    val state = data.flow

    /** The new version, if there is one. The app may already have it, because the user can install it another way. */
    fun newer(data: UpdateData = this.data.value): Update? = data.found?.takeIf { isNewer(it.version, current) }

    suspend fun check(): Unit = withContext(Dispatchers.IO) {
        if (step.value in BUSY) return@withContext
        step.value = UpdateStep.CHECKING
        step.value = try {
            http.newCall(Request.Builder().url(address).header("Accept", "application/vnd.github+json").build()).execute().use { r ->
                // GitHub answers 404 until the first release.
                if (!r.isSuccessful && r.code != 404) throw IOException("GitHub answered ${r.code}")
                val found = if (r.code == 404) null else findUpdate(r.body.string(), current)
                data.update { it.copy(found = found) }
                if (found == null) UpdateStep.CURRENT else UpdateStep.IDLE
            }
        } catch (e: IOException) { Log.w("ReOrgz", "Can't check for updates", e); UpdateStep.NO_ANSWER } catch (e: SerializationException) { Log.w("ReOrgz", "Can't read the release", e); UpdateStep.NO_ANSWER }
    }

    /** Returns a version that the user doesn't know about yet. */
    fun takeNews(): Update? = newer()?.takeIf { it.version != data.value.told }?.also { u -> data.update { it.copy(told = u.version) } }

    /** Downloads the new version and checks that the file is complete. */
    suspend fun download(update: Update): File? = withContext(Dispatchers.IO) {
        progress.value = 0f
        step.value = UpdateStep.DOWNLOADING
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var done = 0L
            http.newCall(Request.Builder().url(update.url).build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
                file.outputStream().use { out ->
                    val input = r.body.byteStream()
                    val part = ByteArray(1 shl 16)
                    while (true) {
                        ensureActive()
                        val n = input.read(part)
                        if (n < 0) break
                        out.write(part, 0, n); hash.update(part, 0, n)
                        done += n
                        progress.value = (done.toFloat() / update.size.coerceAtLeast(1)).coerceAtMost(1f)
                    }
                }
            }
            val sha = hash.digest().joinToString("") { "%02x".format(it) }
            if (done == update.size && (update.sha256.isEmpty() || update.sha256.equals(sha, true))) file
            else { file.delete(); step.value = UpdateStep.BAD_FILE; null }
        } catch (e: IOException) { Log.w("ReOrgz", "Can't download the update", e); file.delete(); step.value = UpdateStep.NO_ANSWER; null }
    }

    /** Hands the app to Android, which asks the user and accepts it only if it has the same signing key. */
    suspend fun install(context: Context, app: File) = withContext(Dispatchers.IO) {
        step.value = UpdateStep.INSTALLING
        try {
            val installer = context.packageManager.packageInstaller
            val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName); setSize(app.length()) })
            installer.openSession(id).use { s ->
                s.openWrite("app", 0, app.length()).use { out -> app.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                // Android adds its answer to this intent, so it must be mutable.
                val answer = PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                s.commit(answer.intentSender)
            }
        } catch (e: IOException) { Log.w("ReOrgz", "Can't install the update", e); step.value = UpdateStep.NOT_INSTALLED }
    }

    companion object {
        const val LATEST = "https://api.github.com/repos/collintfr/ReOrgz/releases/latest"
        val BUSY = setOf(UpdateStep.CHECKING, UpdateStep.DOWNLOADING, UpdateStep.INSTALLING)
    }
}

/** Gets Android's answer about an install. After a good one, Android restarts the app. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val step = context.app.graph.updater.step
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> step.value = UpdateStep.IDLE
            else -> { Log.w("ReOrgz", "Android didn't install the update: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"); step.value = UpdateStep.NOT_INSTALLED }
        }
    }
}

/** Looks for a new version once a day. */
class UpdateWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        applicationContext.app.whenUnlocked { graph ->
            graph.updater.check()
            graph.updater.takeNews()?.let { Notifications.update(applicationContext, it.version) }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, on: Boolean) {
            val work = WorkManager.getInstance(context)
            if (!on) work.cancelUniqueWork("update") else work.enqueueUniquePeriodicWork(
                "update", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS).setInitialDelay(1, TimeUnit.MINUTES)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build(),
            )
        }
    }
}
