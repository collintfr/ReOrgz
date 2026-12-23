package com.collintfr.reorgz.sync

import com.burgstaller.okhttp.AuthenticationCacheInterceptor
import com.burgstaller.okhttp.CachingAuthenticatorDecorator
import com.burgstaller.okhttp.DispatchingAuthenticator
import com.burgstaller.okhttp.basic.BasicAuthenticator
import com.burgstaller.okhttp.digest.CachingAuthenticator
import com.burgstaller.okhttp.digest.Credentials
import com.burgstaller.okhttp.digest.DigestAuthenticator
import com.collintfr.reorgz.core.Failure
import com.collintfr.reorgz.core.FileAction
import com.collintfr.reorgz.core.Shared
import com.collintfr.reorgz.core.SyncPlan
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.WebDavSettings
import com.collintfr.reorgz.data.hash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory

/** Syncs each notebook with a WebDAV folder, and never writes over a version it hasn't seen. */
class WebDav(
    private val http: OkHttpClient, private val settings: () -> WebDavSettings, private val password: () -> String,
    private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging,
) : SyncService {
    override val service = Service.WEBDAV
    override val isOn get() = settings().on
    override val needsNetwork = true

    private data class Remote(val revision: String, val etag: String?)

    override suspend fun sync() = withContext(Dispatchers.IO) {
        val server = Server(settings(), password())
        // A second pass picks up files that changed on the server during the first one.
        if (pass(server)) pass(server)
        Unit
    }

    /** Returns true if something changed during the pass, so it needs another one. */
    private suspend fun pass(server: Server): Boolean {
        val there = server.list()
        val here = notes.access { notebooks.associate { it.name to it.doc.text } }
            ?: throw SyncFailure(Failure.SETUP, "ReOrgz can't open your notebooks folder.")
        val plan = (here.keys + there.keys + data.value.shared.keys).sorted().associateWith { name ->
            SyncPlan.decide(data.value.shared[name], here[name]?.let(::hash), there[name]?.revision)
        }
        val deletes = plan.values.count { it == FileAction.DELETE_HERE || it == FileAction.DELETE_THERE }
        if (SyncPlan.looksLikeMistake(plan.values) && !data.value.deletesAllowed) {
            data.update { it.copy(deletesWaiting = deletes, deletesFrom = service) }
            throw SyncFailure(Failure.SETUP, "Sync would delete $deletes notebooks. Open Sync to check this.")
        }
        data.update { it.deletesDone(service) }
        var again = false
        for ((name, action) in plan) {
            val mine = here[name]
            val remote = there[name]
            fun share(text: String, revision: String) {
                merging.saveBase(name, text)
                data.update { it.copy(shared = it.shared + (name to Shared(hash(text), revision)), settled = it.settled - name) }
            }
            when (action) {
                FileAction.NOTHING -> Unit
                FileAction.FORGET -> forget(name)
                FileAction.CREATE, FileAction.UPLOAD ->
                    server.put(name, mine!!, remote?.etag)?.let { share(mine, it) } ?: run { again = true }
                FileAction.DOWNLOAD -> {
                    val (text, revision) = server.get(name) ?: run { again = true; continue }
                    // Skip the file if the user changed it during the download.
                    if (writeIfSame(name, mine, text)) share(text, revision) else again = true
                }
                FileAction.MERGE -> {
                    val (text, revision) = server.get(name) ?: run { again = true; continue }
                    val base = if (data.value.shared[name] == null) null else merging.base(name)
                    val merged = merging.merge(service, name, name, base, mine!!, text) ?: continue
                    if (!writeIfSame(name, mine, merged)) { again = true; continue }
                    if (merged == text) share(text, revision)
                    else server.put(name, merged, revision.takeIf { it.startsWith("\"") })?.let { share(merged, it) } ?: run { again = true }
                }
                FileAction.DELETE_THERE -> { server.delete(name, remote?.etag); forget(name) }
                FileAction.DELETE_HERE -> {
                    val same = notes.access { (text(name) == mine).also { if (it) delete(name) } } == true
                    if (same) forget(name) else again = true
                }
            }
        }
        return again
    }

    private suspend fun writeIfSame(name: String, expected: String?, text: String): Boolean =
        notes.access { (text(name) == expected).also { if (it) write(name, text) } } == true

    private fun forget(name: String) {
        merging.saveBase(name, null)
        data.update { it.copy(shared = it.shared - name) }
    }

    /** Checks the address and password without changing anything. */
    suspend fun test(candidate: WebDavSettings, secret: String) = withContext(Dispatchers.IO) { Server(candidate, secret).list(); Unit }

    private inner class Server(s: WebDavSettings, password: String) {
        private val root: HttpUrl = (s.url.trim().trimEnd('/') + "/").toHttpUrlOrNull()
            ?: throw SyncFailure(Failure.SETUP, "The WebDAV address isn't valid.")
        private val client = http.newBuilder().apply {
            if (s.user.isNotEmpty()) {
                val credentials = Credentials(s.user, password)
                val cache = ConcurrentHashMap<String, CachingAuthenticator>()
                val pick = DispatchingAuthenticator.Builder()
                    .with("digest", DigestAuthenticator(credentials)).with("basic", BasicAuthenticator(credentials)).build()
                authenticator(CachingAuthenticatorDecorator(pick, cache))
                addInterceptor(AuthenticationCacheInterceptor(cache))
            }
            if (s.certificate.isNotBlank()) trust(s.certificate)
        }.build()

        private fun url(name: String) = root.newBuilder().apply { name.trimEnd('/').split('/').forEach { addPathSegment(it) }; if (name.endsWith("/")) addPathSegment("") }.build()

        private fun <T> call(request: Request.Builder, use: (Response) -> T): T = client.newCall(request.build()).execute().use(use)

        private fun Response.check(allow: Set<Int> = emptySet()): Response {
            if (isSuccessful || code in allow) return this
            val wait = header("Retry-After")?.toLongOrNull()
            throw when (code) {
                401, 403 -> SyncFailure(Failure.SIGN_IN, "The server refused your name or password ($code).")
                404 -> SyncFailure(Failure.SETUP, "The server has no folder at this address (404).")
                in 400..422 -> SyncFailure(Failure.SETUP, "The server refused the request ($code).")
                else -> SyncFailure(Failure.SERVER, "The server has a problem ($code).", wait)
            }
        }

        fun list(): Map<String, Remote> {
            val found = LinkedHashMap<String, Remote>()
            val queue = ArrayDeque(listOf(""))
            while (queue.isNotEmpty()) {
                val folder = queue.removeFirst()
                val address = if (folder.isEmpty()) root else url(folder)
                val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"""
                val xml = call(Request.Builder().url(address).header("Depth", "1").method("PROPFIND", body.toRequestBody())) { it.check().body.bytes() }
                for ((path, isFolder, remote) in parse(xml, address)) {
                    val name = path.removePrefix(root.encodedPath).let { p -> p.split('/').joinToString("/") { decode(it) } }
                    if (path == address.encodedPath || !path.startsWith(root.encodedPath) || name.isBlank()) continue
                    if (isFolder) { if (name.split('/').none { it.startsWith(".") }) queue += name.trimEnd('/') + "/" }
                    else if (Notes.isOurs(name) && Notes.safe(name)) found[name] = remote
                }
            }
            return found
        }

        private fun decode(segment: String) = root.newBuilder().encodedPath("/$segment").build().pathSegments.last()

        private fun parse(xml: ByteArray, address: HttpUrl): List<Triple<String, Boolean, Remote>> {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val responses = factory.newDocumentBuilder().parse(xml.inputStream()).getElementsByTagNameNS("DAV:", "response")
            return (0 until responses.length).mapNotNull { i ->
                val item = responses.item(i) as Element
                fun value(tag: String) = item.getElementsByTagNameNS("DAV:", tag).item(0)?.textContent?.trim()?.ifEmpty { null }
                val path = value("href")?.let { address.resolve(it) }?.encodedPath ?: return@mapNotNull null
                val etag = value("getetag")?.takeIf { it.startsWith("\"") }
                Triple(path, item.getElementsByTagNameNS("DAV:", "collection").length > 0, Remote(etag ?: "${value("getetag")} ${value("getlastmodified")} ${value("getcontentlength")}", etag))
            }
        }

        private fun revision(name: String): Remote? =
            call(Request.Builder().url(url(name)).header("Depth", "0").method("PROPFIND", null)) { r ->
                if (r.code == 404) null else parse(r.check().body.bytes(), url(name)).firstOrNull()?.third
            }

        /** Returns the text and its revision, or null if the file changed or went away meanwhile. */
        fun get(name: String): Pair<String, String>? {
            val before = revision(name) ?: return null
            val text = call(Request.Builder().url(url(name))) { r -> if (r.code == 404) null else Notes.decode(r.check().body.bytes()).first } ?: return null
            return if (revision(name) == before) text to before.revision else null
        }

        /** Saves the file and returns its new revision. Returns null if someone else changed it first. */
        fun put(name: String, text: String, expected: String?): String? {
            if (expected != null && revision(name)?.etag != expected) return null
            name.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.forEach { folder ->
                call(Request.Builder().url(url("$folder/")).method("MKCOL", null)) { it.check(setOf(405)) }
            }
            val body: RequestBody = text.toByteArray().toRequestBody()
            val request = Request.Builder().url(url(name)).put(body)
            if (expected != null) request.header("If-Match", expected) else request.header("If-None-Match", "*")
            val saved = call(request) { r -> r.check(setOf(412)).code != 412 }
            if (!saved) return null
            return revision(name)?.revision
        }

        fun delete(name: String, expected: String?) {
            if (expected != null && revision(name)?.etag != expected) return
            call(Request.Builder().url(url(name)).delete()) { it.check(setOf(404)) }
        }
    }

    private fun OkHttpClient.Builder.trust(pem: String) {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null) }
        val certificates = runCatching { CertificateFactory.getInstance("X.509").generateCertificates(pem.byteInputStream()) }.getOrNull().orEmpty()
        if (certificates.isEmpty()) throw SyncFailure(Failure.SETUP, "The certificate isn't valid.")
        certificates.forEachIndexed { i, c -> store.setCertificateEntry("c$i", c) }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers.filterIsInstance<X509TrustManager>().first()
        sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }.socketFactory, manager)
    }
}
