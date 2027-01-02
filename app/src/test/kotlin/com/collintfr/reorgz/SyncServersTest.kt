package com.collintfr.reorgz

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.data.GitSettings
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.PlainFolder
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.SyncthingSettings
import com.collintfr.reorgz.data.WebDavSettings
import com.collintfr.reorgz.sync.Git
import com.collintfr.reorgz.sync.Merging
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.sync.SyncData
import com.collintfr.reorgz.sync.SyncService
import com.collintfr.reorgz.sync.Syncer
import com.collintfr.reorgz.sync.Syncthing
import com.collintfr.reorgz.sync.WebDav
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Syncs with real WebDAV, Git, SSH and Syncthing servers that run on this computer. */
class SyncServersTest {
    @get:Rule val temp = TemporaryFolder()
    private val programs = mutableListOf<Process>()

    @After fun stop() = programs.forEach { it.destroyForcibly(); it.waitFor() }

    private fun freePort() = ServerSocket(0).use { it.localPort }

    private fun start(vararg command: String, port: Int): Process {
        val log = temp.newFile()
        val p = ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(log).start().also { programs += it }
        repeat(200) {
            if (runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return p
            check(p.isAlive) { log.readText() }
            Thread.sleep(50)
        }
        error("${command[0]} didn't start: ${log.readText()}")
    }

    private fun run(dir: File, vararg command: String): String {
        val p = ProcessBuilder(*command).directory(dir).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { "${command.toList()}: $out" }
        return out.trim()
    }

    /** One phone with its own folder. */
    private inner class Phone(name: String, make: Phone.() -> SyncService) {
        val app: File = temp.newFolder("$name-app")
        val folder: File = temp.newFolder("$name-notes")
        val notes = Notes { PlainFolder(folder) }
        val data = Store(File(app, "sync.json"), SyncData.serializer(), SyncData())
        val merging = Merging(data, File(app, "bases"))
        var time = 0L
        val notices = mutableListOf<Notice>()
        val service = make()
        val syncer = Syncer(data, listOf(service), { true }, { time }, { 0.5 }, { _, n, _ -> notices += n }, {})
        fun put(text: String, name: String = "home.org") = runBlocking { notes.access { write(name, text) } }
        fun text(name: String = "home.org") = File(folder, name).takeIf { it.exists() }?.readText()
        fun sync(trigger: Trigger = Trigger.YOU) = runBlocking { syncer.run(trigger); notes.reload() }
        val health get() = data.value.health[service.service]
        fun ok() { sync(); assertNull(health?.lastFailure, health?.detail) }
    }

    private fun webDav(name: String, url: String, password: String = "secret", certificate: String = "") = Phone(name) {
        WebDav({ WebDavSettings(true, url, "me", certificate) }, { password }, notes, data, merging)
    }

    private var known = emptyMap<String, String>()

    private fun git(name: String, url: String, key: String = "") = Phone(name) {
        Git({ GitSettings(true, url, knownHosts = known) }, { "" }, { key }, File(app, "git"), notes, data, merging) { host, id -> known += host to id }
    }

    /** The same story for every service: edits on two phones meet, merge, conflict and settle. */
    private fun twoPhones(a: Phone, b: Phone, key: String) {
        a.put("* One\ntext\n* Two\n"); a.put("#+TITLE: Ünï\n", "sub folder/b ä.org")
        a.ok(); b.ok()
        assertEquals("* One\ntext\n* Two\n", b.text())
        assertEquals("#+TITLE: Ünï\n", b.text("sub folder/b ä.org"))

        // Different entries merge without a question.
        a.put("* One\nfrom a\n* Two\n"); b.put("* One\ntext\n* Two\nfrom b\n* Three\n")
        a.ok(); b.ok(); a.ok()
        assertEquals("* One\nfrom a\n* Two\nfrom b\n* Three\n", a.text())
        assertEquals(a.text(), b.text())

        // The same line on both phones needs the user. Nothing changes until then.
        a.put("* One\nA wins\n* Two\nfrom b\n* Three\n"); b.put("* One\nB wins\n* Two\nfrom b\n* Three\nmore\n")
        a.ok(); b.ok()
        assertTrue("B wins" in b.text()!! && "A wins" !in b.text()!!)
        val conflict = b.data.value.conflicts.single()
        assertEquals("home.org", conflict.notebook)
        val id = com.collintfr.orgzly.merge(conflict.base, b.text()!!, conflict.theirs).conflicts.single().id
        assertTrue(runBlocking { b.merging.settle(b.notes, conflict, mapOf(id to Keep.BOTH)) })
        b.ok(); a.ok()
        assertEquals(a.text(), b.text())
        assertTrue(listOf("A wins", "B wins", "more").all { it in a.text()!! })
        assertTrue(b.data.value.conflicts.isEmpty())

        // A deleted notebook goes away on the other phone too.
        runBlocking { a.notes.access { delete("sub folder/b ä.org") } }
        a.ok(); b.ok()
        assertNull(b.text("sub folder/b ä.org"))
        assertNotNull(key)
    }

    @Test
    fun `webdav - two phones, then an outage, then a wrong password`() {
        val port = freePort()
        val files = temp.newFolder("server")
        val command = arrayOf("rclone", "serve", "webdav", files.path, "--addr", "127.0.0.1:$port", "--user", "me", "--pass", "secret", "--etag-hash", "MD5", "--dir-cache-time", "0", "--config", "/dev/null")
        val server = start(*command, port = port)
        val a = webDav("a", "http://127.0.0.1:$port/")
        val b = webDav("b", "http://127.0.0.1:$port/")
        twoPhones(a, b, "")

        server.destroyForcibly(); server.waitFor()
        repeat(50) { a.sync(Trigger.TIMER) }
        assertEquals(1, a.health!!.failures)
        assertEquals(Failure.UNREACHABLE, a.health!!.lastFailure)
        assertTrue(a.notices.all { it == Notice.NONE })
        a.put("* While offline\n", "new.org")
        start(*command, port = port)
        a.time = a.health!!.nextTry
        a.sync(Trigger.TIMER)
        assertEquals(0, a.health!!.failures)
        assertEquals("* While offline\n", File(files, "new.org").readText())

        val wrong = webDav("c", "http://127.0.0.1:$port/", "nope")
        wrong.sync()
        assertEquals(Failure.SIGN_IN, wrong.health!!.lastFailure)
        assertEquals(Notice.SIGN_IN, wrong.notices.last())

        // A home server with its own certificate works once you paste it. Another one with the same name doesn't help.
        val (own, other) = List(2) { HeldCertificate.Builder().commonName("home").addSubjectAlternativeName("127.0.0.1").build() }
        val (cert, key) = listOf(own.certificatePem(), own.privateKeyPkcs8Pem()).map { text -> temp.newFile().apply { writeText(text) }.path }
        val safe = freePort()
        start(*command.map { if (it == "127.0.0.1:$port") "127.0.0.1:$safe" else it }.toTypedArray(), "--cert", cert, "--key", key, port = safe)
        for (refused in listOf("", other.certificatePem(), "not a certificate")) {
            val d = webDav("d${refused.length}", "https://127.0.0.1:$safe/", certificate = refused)
            d.sync()
            assertEquals(Failure.SETUP, d.health!!.lastFailure, d.health!!.detail)
            assertTrue("certificate" in d.health!!.detail!!)
        }
        val d = webDav("d", "https://127.0.0.1:$safe/", certificate = own.certificatePem())
        d.ok()
        assertEquals("* While offline\n", d.text("new.org"))
    }

    @Test
    fun `webdav - an emptied server folder doesn't delete your notebooks`() {
        val port = freePort()
        val files = temp.newFolder("server")
        start("rclone", "serve", "webdav", files.path, "--addr", "127.0.0.1:$port", "--dir-cache-time", "0", "--config", "/dev/null", port = port)
        val a = webDav("a", "http://127.0.0.1:$port/")
        repeat(4) { a.put("* N$it\n", "n$it.org") }
        a.ok()
        files.listFiles()!!.forEach { it.delete() }
        a.sync()
        assertEquals(4, a.folder.listFiles()!!.size)
        assertEquals(4, a.data.value.deletesWaiting)
        a.data.update { it.copy(deletesAllowed = true) }
        a.ok()
        assertEquals(0, a.folder.listFiles()!!.size)
    }

    @Test
    fun `git - two phones, history and other files`() {
        val repo = temp.newFolder("repo.git")
        run(repo, "git", "init", "-q", "--bare", "-b", "main")
        val a = git("a", repo.path)
        val b = git("b", repo.path)
        twoPhones(a, b, "git/")
        File(a.folder, "photo.jpg").writeBytes(byteArrayOf(1, 2)); a.ok(); b.ok()
        assertTrue(File(b.folder, "photo.jpg").exists())
        val service = a.service as Git
        val versions = runBlocking { service.history("home.org") }
        assertTrue(versions.size >= 4)
        assertEquals("* One\ntext\n* Two\n", runBlocking { service.textAt("home.org", versions.last().id) })
        assertEquals(listOf("main"), runBlocking { service.branches() })
        run(repo, "git", "fsck", "--strict")
        assertEquals("", File(a.folder, ".git").takeIf { it.exists() }?.path.orEmpty())
    }

    @Test
    fun `git - joins a folder with a repository that already has notes`() {
        val repo = temp.newFolder("repo.git")
        run(repo, "git", "init", "-q", "--bare", "-b", "main")
        val a = git("a", repo.path)
        a.put("* Server\n", "server.org"); a.put("* Same\n* Extra\n"); a.ok()
        val b = git("b", repo.path)
        b.put("* Same\n* Phone\n")
        b.ok(); a.ok()
        assertEquals("* Server\n", b.text("server.org"))
        assertTrue("Extra" in a.text()!! && "Phone" in a.text()!!)
    }

    @Test
    fun `git - an emptied folder or repository waits before it deletes notes`() {
        val repo = temp.newFolder("repo.git")
        run(repo, "git", "init", "-q", "--bare", "-b", "main")
        val a = git("a", repo.path)
        repeat(4) { a.put("* N$it\n", "n$it.org") }
        File(a.folder, ".gitignore").writeText("*.tmp\n")
        a.ok()
        fun there() = run(repo, "git", "ls-tree", "-r", "--name-only", "main").lines().filter { it.endsWith(".org") }
        a.folder.listFiles()!!.filter { it.name.endsWith(".org") }.forEach { it.delete() }
        a.sync()
        assertEquals(4, there().size)
        assertEquals(4, a.data.value.deletesWaiting)
        a.data.update { it.copy(deletesAllowed = true) }
        a.ok()
        assertEquals(emptyList(), there())
        assertEquals(false, a.data.value.deletesAllowed)
        assertEquals("*.tmp\n", File(a.folder, ".gitignore").readText())
    }

    @Test
    fun `git over https trusts a certificate that you added`() {
        val made = HeldCertificate.Builder().addSubjectAlternativeName("127.0.0.1").build()
        val store = temp.root.resolve("added")
        KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("mine", made.certificate) }.let { s -> store.outputStream().use { s.store(it, "secret".toCharArray()) } }
        val server = MockWebServer().apply {
            useHttps(HandshakeCertificates.Builder().heldCertificate(made).build().sslSocketFactory())
            dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = MockResponse(code = 401) }
            start(InetAddress.getByName("127.0.0.1"), 0)
        }
        fun failure(name: String) = git(name, "https://127.0.0.1:${server.port}/notes.git", "").let { it.sync(); it.health!! }
        assertEquals(Failure.SETUP, failure("a").lastFailure)
        val names = listOf("", "Type", "Password").map { "javax.net.ssl.trustStore$it" }
        val old = names.map { System.getProperty(it) }
        try {
            names.zip(listOf(store.path, "PKCS12", "secret")) { name, value -> System.setProperty(name, value) }
            // The app gets through to the server, and the server wants a token.
            failure("b").let { assertEquals(Failure.SIGN_IN, it.lastFailure, it.detail) }
        } finally {
            names.zip(old) { name, value -> if (value == null) System.clearProperty(name) else System.setProperty(name, value) }
            server.close()
        }
    }

    @Test
    fun `git over ssh with the app's own key`() {
        val port = freePort()
        val dir = temp.newFolder("ssh")
        val key = Git.newKey()
        run(dir, "ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", "${dir.path}/host")
        File(dir, "keys").writeText(Git.publicLine(key) + "\n")
        File(dir, "config").writeText(
            "Port $port\nListenAddress 127.0.0.1\nHostKey ${dir.path}/host\nAuthorizedKeysFile ${dir.path}/keys\nStrictModes no\nPasswordAuthentication no\nPidFile none\nSetEnv PATH=${System.getenv("PATH")}\n",
        )
        val sshd = run(dir, "which", "sshd")
        val repo = temp.newFolder("repo.git")
        run(repo, "git", "init", "-q", "--bare", "-b", "main")
        start(sshd, "-D", "-e", "-f", "${dir.path}/config", port = port)
        val url = "ssh://${System.getProperty("user.name")}@127.0.0.1:$port${repo.path}"
        val a = git("a", url, key)
        a.put("* Over SSH\n"); a.ok()
        assertTrue("home.org" in run(repo, "git", "ls-tree", "--name-only", "main"))
        val wrong = git("b", url, Git.newKey())
        wrong.sync()
        assertEquals(Failure.SIGN_IN, wrong.health!!.lastFailure, wrong.health!!.detail)

        // An update of the server can add more kinds of keys. The app asks for the kind that it knows.
        fun restart(vararg kinds: String) {
            programs.last().destroyForcibly().waitFor()
            kinds.forEach { if (!File(dir, it).exists()) run(dir, "ssh-keygen", "-q", "-t", it, "-N", "", "-f", "${dir.path}/$it") }
            val rest = File(dir, "config").readLines().filter { !it.startsWith("HostKey ") }
            File(dir, "config").writeText((rest + kinds.map { "HostKey ${dir.path}/$it" }).joinToString("\n", postfix = "\n"))
            start(sshd, "-D", "-e", "-f", "${dir.path}/config", port = port)
        }
        File(dir, "host").copyTo(File(dir, "ed25519")).setReadable(false, false)
        File(dir, "ed25519").setReadable(true, true)
        restart("ecdsa", "ed25519"); a.ok()
        // Very old versions kept only a hash, which the library can't check. So it refuses until you forget the server.
        val right = known
        known = known.mapValues { "c29tZSBoYXNo" }; a.sync()
        assertEquals(Failure.SETUP, a.health!!.lastFailure, a.health!!.detail)
        known = right; a.ok()
        // Another key instead of the known one is a changed identity.
        restart("ecdsa"); a.sync()
        assertEquals(Failure.SETUP, a.health!!.lastFailure, a.health!!.detail)
        assertTrue("identity changed" in a.health!!.detail, a.health!!.detail)
    }

    @Test
    fun `syncthing - status, rescan and conflict files`() {
        val port = freePort()
        val home = temp.newFolder("syncthing")
        run(home, "syncthing", "generate", "--home=${home.path}")
        var certificate = ""
        val phone = Phone("a") { Syncthing({ SyncthingSettings(true, "https://127.0.0.1:$port", certificate) }, { "test-key" }, { folder }, notes, data, merging) }
        val config = File(home, "config.xml")
        config.writeText(
            config.readText().replace(Regex("<apikey>.*?</apikey>"), "<apikey>test-key</apikey>")
                .replace(Regex("""<gui enabled="true" tls="false""""), """<gui enabled="true" tls="true"""")
                .replace(Regex("<globalAnnounceEnabled>true"), "<globalAnnounceEnabled>false").replace("<localAnnounceEnabled>true", "<localAnnounceEnabled>false")
                .replace("<relaysEnabled>true", "<relaysEnabled>false").replace("<natEnabled>true", "<natEnabled>false").replace("<crashReportingEnabled>true", "<crashReportingEnabled>false")
                .replace("</configuration>", """<folder id="notes" label="notes" path="${phone.folder.path}" type="sendreceive"></folder></configuration>"""),
        )
        start("syncthing", "serve", "--home=${home.path}", "--no-browser", "--no-upgrade", "--no-restart", "--gui-address=https://127.0.0.1:$port", port = port)
        val own = File(home, "https-cert.pem").readText()
        val name = (CertificateFactory.getInstance("X.509").generateCertificate(own.byteInputStream()) as X509Certificate).subjectAlternativeNames.single()[1] as String
        // Nothing vouches for the first one, and the second one only has the right name.
        for (wrong in listOf("", HeldCertificate.Builder().commonName(name).addSubjectAlternativeName(name).build().certificatePem())) {
            certificate = wrong
            phone.sync()
            assertEquals(Failure.SETUP, phone.health!!.lastFailure, phone.health!!.detail)
            assertTrue("https-cert.pem" in phone.health!!.detail!!)
        }
        certificate = own
        phone.put("* One\nmine\n* Two\n")
        File(phone.folder, "home.sync-conflict-20261223-100000-ABCDEFG.org").writeText("* One\nmine\n* Two\n* Three\n")
        phone.ok()
        assertEquals("* One\nmine\n* Two\n* Three\n", phone.text())
        assertEquals(listOf("home.org"), phone.folder.list()!!.filter { it.endsWith(".org") })
        assertTrue(phone.data.value.syncthing!!.folderFound)

        val conflictFile = File(phone.folder, "home.sync-conflict-20261223-110000-ABCDEFG.org").apply { writeText("* One\ntheirs\n* Two\n") }
        phone.ok()
        assertTrue(conflictFile.exists())
        val c = phone.data.value.conflicts.single()
        val ids = com.collintfr.orgzly.merge(null, phone.text()!!, c.theirs).conflicts.map { it.id }
        assertTrue(runBlocking { phone.merging.settle(phone.notes, c, ids.associateWith { Keep.THEIRS }) })
        phone.ok()
        assertEquals(false, conflictFile.exists())
        assertTrue("theirs" in phone.text()!!)
    }

    companion object {
        /** The tests with Android have their own copy of the SSH key code, and leave it behind for the whole process. Its keys don't fit ours. */
        @org.junit.BeforeClass @JvmStatic fun useOurOwnKeys() = java.security.Security.removeProvider("EdDSA")
    }
}
