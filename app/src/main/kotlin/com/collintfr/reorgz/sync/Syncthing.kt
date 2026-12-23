package com.collintfr.reorgz.sync

import android.annotation.SuppressLint
import com.collintfr.reorgz.core.Failure
import com.collintfr.reorgz.core.SyncPlan
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.SyncthingSettings
import com.collintfr.reorgz.data.hash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.InetAddress
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Works next to the Syncthing app, which moves the files. This class asks it to scan the folder,
 * shows its status, and merges the conflict files that it leaves.
 */
class Syncthing(
    private val http: OkHttpClient, private val settings: () -> SyncthingSettings, private val key: () -> String,
    private val folder: () -> File?, private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging,
) : SyncService {
    override val service = Service.SYNCTHING
    override val isOn get() = settings().on
    override val needsNetwork = false

    override suspend fun sync() = withContext(Dispatchers.IO) {
        mergeConflictFiles()
        if (key().isNotEmpty()) data.update { it.copy(syncthing = status(rescan = true)) }
    }

    suspend fun mergeConflictFiles() {
        val root = folder()?.takeIf { it.isDirectory } ?: throw SyncFailure(Failure.SETUP, "The notebooks folder is missing.")
        val names = root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.filter { n -> SyncPlan.conflictOf(n)?.let(Notes::isOurs) == true }.sorted().toList()
        for (name in names) notes.access {
            val notebook = SyncPlan.conflictOf(name)!!
            val theirs = Notes.decode(file(name).readBytes()).first
            val mine = text(notebook)
            // With no shared older version, a merge adds what is missing and asks about the rest.
            val merged = if (mine == null) theirs else merging.merge(service, name, notebook, null, mine, theirs)
            if (merged != null) {
                write(notebook, merged)
                file(name).delete()
                data.update { it.copy(settled = it.settled - name) }
            }
        }
        // Forget conflicts whose file is gone, because another device dealt with them.
        data.update { d -> d.copy(conflicts = d.conflicts.filter { it.service != service || it.key in names }) }
    }

    fun status(rescan: Boolean): SyncthingStatus {
        val folders = get("rest/config/folders") as? JsonArray ?: throw SyncFailure(Failure.SERVER, "Syncthing sent an unexpected answer.")
        val path = folder()?.canonicalFile ?: throw SyncFailure(Failure.SETUP, "The notebooks folder is missing.")
        val match = folders.map { it.jsonObject }.firstOrNull { f ->
            val shared = f["path"].string()?.let { File(it.replaceFirst(Regex("^~"), System.getProperty("user.home").orEmpty())).canonicalFile }
            shared != null && (path == shared || path.startsWith(shared))
        }
        val connections = ((get("rest/system/connections") as? JsonObject)?.get("connections") as? JsonObject).orEmpty()
        val devices = connections.values.count { ((it as? JsonObject)?.get("connected") as? JsonPrimitive)?.booleanOrNull == true }
        val id = match?.get("id").string() ?: return SyncthingStatus("", 0, devices, folderFound = false)
        if (rescan) request("rest/db/scan", id, post = true)
        val s = get("rest/db/status", id) as JsonObject
        val all = (s["globalBytes"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        val need = (s["needBytes"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
        return SyncthingStatus(s["state"].string().orEmpty(), if (all <= 0) 100 else ((all - need) * 100 / all).toInt(), devices, folderFound = true)
    }

    private fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull
    private fun get(path: String, folderId: String? = null): JsonElement = Store.json.parseToJsonElement(request(path, folderId, post = false))

    private fun request(path: String, folderId: String?, post: Boolean): String {
        val root = (settings().url.trim().trimEnd('/') + "/").toHttpUrlOrNull() ?: throw SyncFailure(Failure.SETUP, "The Syncthing address isn't valid.")
        val url = root.newBuilder().addPathSegments(path).apply { folderId?.let { addQueryParameter("folder", it) } }.build()
        val request = Request.Builder().url(url).header("X-API-Key", key()).apply { if (post) post(ByteArray(0).toRequestBody()) }.build()
        return client(root).newCall(request).execute().use { r ->
            when {
                r.isSuccessful -> r.body.string()
                r.code == 401 || r.code == 403 -> throw SyncFailure(Failure.SIGN_IN, "Syncthing refused the API key.")
                else -> throw SyncFailure(Failure.SERVER, "Syncthing has a problem (${r.code}).")
            }
        }
    }

    /** Syncthing makes its own certificate. On this phone nobody else can answer, so any certificate is fine. */
    private fun client(url: HttpUrl): OkHttpClient {
        val isThisPhone = url.host == "localhost" || url.host == "127.0.0.1" || url.host == "::1"
        if (!url.isHttps || !isThisPhone) return http
        check(InetAddress.getByName(url.host).isLoopbackAddress)
        @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
        val anyone = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(anyone), null) }
        return http.newBuilder().sslSocketFactory(context.socketFactory, anyone).hostnameVerifier { host, _ -> host == url.host }.build()
    }
}
