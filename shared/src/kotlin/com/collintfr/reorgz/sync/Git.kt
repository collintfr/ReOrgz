package com.collintfr.reorgz.sync

import com.collintfr.reorgz.client.FolderFile
import com.collintfr.reorgz.client.GitAccess
import com.collintfr.reorgz.client.GitCopy
import com.collintfr.reorgz.client.SyncFolder
import com.collintfr.reorgz.client.SyncException
import com.collintfr.reorgz.client.Trust
import com.collintfr.reorgz.client.newGitKey
import com.collintfr.reorgz.client.publicGitKey
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.KeyStore
import java.security.GeneralSecurityException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

data class Version(val id: String, val time: Long, val author: String, val message: String)

/** Syncs the notebooks folder with a Git repository. `rust/client` does the work, and asks here for the folder. */
class Git(
    private val settings: () -> GitSettings, private val token: () -> String, private val sshKey: () -> String, place: File,
    private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging, trustHost: (String, String) -> Unit,
) : SyncService {
    override val service = Service.GIT
    override val isOn get() = settings().on
    override val needsNetwork get() = !settings().url.startsWith("/")
    private val copy = GitCopy.at(place.path)
    private val trust = DeviceTrust(trustHost)

    private fun access() = settings().let { GitAccess(it.url, it.branch, it.user, token(), sshKey(), it.authorName, it.authorEmail, it.knownHosts) }

    private suspend fun <T> work(block: () -> T): T = withContext(Dispatchers.IO) { guard(block) }

    private inline fun <T> guard(block: () -> T): T = try { block() } catch (e: SyncException.Failed) { throw SyncFailure(e.kind, e.detail) }

    override suspend fun sync() = withContext(Dispatchers.IO) {
        if (settings().url.isBlank()) throw SyncFailure(Failure.SETUP, "The repository address is missing.")
        repeat(4) {
            guard { copy.fetch(access(), trust) }
            val waiting = notes.access { guard { copy.join(access(), Files(this)) } } ?: throw noFolder()
            if (!waiting || guard { copy.push(access(), trust) }) return@withContext
        }
        throw SyncFailure(Failure.SERVER, "The repository keeps changing. ReOrgz tries again later.")
    }

    /** The notebooks folder, as Rust sees it. */
    private inner class Files(private val access: Notes.Access) : SyncFolder {
        private fun <T> tell(block: () -> T): T = try { block() } catch (e: Exception) {
            throw Syncer.explain(e).let { SyncException.Failed(it.kind, it.detail) }
        }

        override fun list() = tell { access.folder.list()?.map { FolderFile(it.name, it.modified, it.length) } }
        override fun read(name: String) = tell { access.folder.read(name) }
        override fun put(name: String, bytes: ByteArray?) = tell {
            if (bytes != null) access.writeBytes(name, bytes) else if (Notes.isOurs(name)) access.delete(name) else access.folder.delete(name)
        }
        override fun isNotebook(name: String) = Notes.isOurs(name)
        override fun merge(name: String, base: ByteArray?, ours: ByteArray, theirs: ByteArray) = tell {
            merging.merge(service, "git/$name", name, base?.let { Notes.decode(it).first }, Notes.decode(ours).first, Notes.decode(theirs).first)?.toByteArray()
        }
        override fun checkDeletes(count: UInt, isOdd: Boolean) = tell { data.checkDeletes(service, count.toInt(), "files", isOdd) }
    }

    /** The saved versions of a notebook, newest first. */
    suspend fun history(name: String, limit: Int = 100): List<Version> = work { copy.history(access(), name, limit.toUInt()).map { Version(it.id, it.time, it.author, it.message) } }

    suspend fun textAt(name: String, version: String): String? = work { copy.bytesAt(access(), name, version)?.let { Notes.decode(it).first } }

    suspend fun branches(): List<String> = work { copy.branches(access(), trust) }

    /** Starts over with a new address. Notebooks stay as they are. */
    fun forget() = copy.forget()

    companion object {
        /** Makes a key pair as text: the private part, a space, and the public part. */
        fun newKey(): String = newGitKey()

        /** The line that the user adds to the Git server. */
        fun publicLine(text: String): String? = publicGitKey(text)
    }
}

/** What this device trusts. So a certificate that the user added to Android or to Java counts too. */
private class DeviceTrust(private val trustHost: (String, String) -> Unit) : Trust {
    private val manager by lazy {
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    override fun host(address: String, key: String) = trustHost(address, key)

    override fun certificate(chain: List<ByteArray>): Boolean = try {
        val factory = CertificateFactory.getInstance("X.509")
        manager.checkServerTrusted(chain.map { factory.generateCertificate(it.inputStream()) as X509Certificate }.toTypedArray(), "UNKNOWN")
        true
    } catch (_: GeneralSecurityException) { false }
}
