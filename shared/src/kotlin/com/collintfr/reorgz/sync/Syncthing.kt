package com.collintfr.reorgz.sync

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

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
        val names = notes.access { folder.list() }?.map { it.name }?.filter { n -> conflictOf(n)?.let(Notes::isOurs) == true }?.sorted()
            ?: throw noFolder()
        for (name in names) notes.access {
            val notebook = conflictOf(name)!!
            val theirs = Notes.decode(folder.read(name)).first
            val mine = text(notebook)
            // With no shared older version, a merge adds what is missing and asks about the rest.
            val merged = if (mine == null) theirs else merging.merge(service, name, notebook, null, mine, theirs)
            if (merged != null) {
                write(notebook, merged)
                folder.delete(name)
                data.update { it.copy(settled = it.settled - name) }
            }
        }
        // Forget conflicts whose file is gone, because another device dealt with them.
        data.update { d -> d.copy(conflicts = d.conflicts.filter { it.service != service || it.key in names }) }
    }

    fun status(rescan: Boolean): SyncthingStatus {
        val folders = get("rest/config/folders") as? JsonArray ?: throw SyncFailure(Failure.SERVER, "Syncthing sent an unexpected answer.")
        val path = folder()?.canonicalFile ?: throw SyncFailure(Failure.SETUP, "Syncthing can't use this notebooks folder. Choose one in your phone's storage.")
        val match = folders.firstOrNull { f ->
            val shared = f.at("path").words?.let { File(it.replaceFirst(Regex("^~"), System.getProperty("user.home").orEmpty())).canonicalFile }
            shared != null && (path == shared || path.startsWith(shared))
        }
        val connections = (get("rest/system/connections").at("connections") as? JsonObject).orEmpty()
        val devices = connections.values.count { it.at("connected").words == "true" }
        val id = match.at("id").words ?: return SyncthingStatus("", 0, devices, folderFound = false)
        if (rescan) request("rest/db/scan", id, post = true)
        val s = get("rest/db/status", id) as JsonObject
        val (all, need) = listOf("globalBytes", "needBytes").map { s.at(it).words?.toDoubleOrNull() ?: 0.0 }
        return SyncthingStatus(s.at("state").words.orEmpty(), if (all <= 0) 100 else ((all - need) * 100 / all).toInt(), devices, folderFound = true)
    }

    private fun get(path: String, folderId: String? = null): JsonElement = Store.json.parseToJsonElement(request(path, folderId, post = false))

    private fun request(path: String, folderId: String?, post: Boolean): String {
        val (client, root) = way()
        val url = root.newBuilder().addPathSegments(path).apply { folderId?.let { addQueryParameter("folder", it) } }.build()
        val request = Request.Builder().url(url).header("X-API-Key", key())
            // Syncthing answers only if the request names this device in the usual way.
            .apply { if (root.host != webAddress(settings().url, "/")?.host) header("Host", "localhost") }
            .apply { if (post) post(ByteArray(0).toRequestBody()) }.build()
        return asked { client.ask(request) { r ->
            when {
                r.isSuccessful -> r.body.string()
                r.code == 401 || r.code == 403 -> throw SyncFailure(Failure.SIGN_IN, "Syncthing refused the API key.")
                else -> throw SyncFailure(Failure.SERVER, "Syncthing has a problem (${r.code}).")
            }
        } }
    }

    private fun <T> asked(ask: () -> T): T = try {
        ask()
    } catch (e: SSLException) {
        val isAboutCertificate = e is SSLPeerUnverifiedException || generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }
        if (!isAboutCertificate) throw e
        throw SyncFailure(Failure.SETUP, "ReOrgz doesn't trust Syncthing's certificate. Open the Syncthing settings in ReOrgz and paste the text in https-cert.pem.")
    }

    /**
     * Syncthing makes its own certificate, and the user pastes it once. It holds the name of the device and no number, so
     * this connects to that name, which leads to this device. OkHttp checks the name and the certificate.
     */
    private fun way(): Pair<OkHttpClient, HttpUrl> {
        val s = settings()
        val address = webAddress(s.url, "/") ?: throw SyncFailure(Failure.SETUP, "The Syncthing address isn't valid.")
        if (!address.isHttps || s.certificate.isBlank()) return http to address
        val certificates = certificates(s.certificate)
        val client = http.newBuilder().apply { trust(certificates) }
        if (address.host !in HERE) return client.build() to address
        // Each name in a certificate comes with its kind, and 2 means a name on the network.
        val name = certificates.first().subjectAlternativeNames.orEmpty().firstOrNull { it[0] == 2 }?.get(1) as? String
        val named = name?.let { runCatching { address.newBuilder().host(it).build() }.getOrNull() }
            ?: throw SyncFailure(Failure.SETUP, "This isn't Syncthing's certificate. Paste the text in https-cert.pem.")
        // The name means this device only here, so a web proxy must not get the request.
        return client.proxy(Proxy.NO_PROXY).dns { listOf(InetAddress.getByName(address.host)) }.build() to named
    }

    private companion object {
        val HERE = setOf("localhost", "127.0.0.1", "::1")
    }
}
