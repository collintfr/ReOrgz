package com.collintfr.reorgz.sync

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.data.GitSettings
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.writeSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.sshd.common.config.keys.PublicKeyEntry
import org.apache.sshd.common.util.OsUtils
import org.eclipse.jgit.api.Git as JGit
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.TransportCommand
import org.eclipse.jgit.api.errors.TransportException
import org.eclipse.jgit.errors.UnsupportedCredentialItem
import org.eclipse.jgit.lib.Config
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.revwalk.filter.RevFilter
import org.eclipse.jgit.storage.file.FileBasedConfig
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.SshTransport
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.eclipse.jgit.transport.sshd.SshdSessionFactory
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.TreeWalk
import org.eclipse.jgit.util.FS
import org.eclipse.jgit.util.SystemReader
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

data class Version(val id: String, val time: Long, val author: String, val message: String)

/**
 * Syncs the notebooks folder with a Git repository. Git can't use a picked folder directly, so it
 * works on a copy in the app's own storage. Each change goes to the notebooks folder first. If the
 * app stops halfway, the next sync finds the same change on both sides.
 */
class Git(
    private val settings: () -> GitSettings, private val token: () -> String, private val sshKey: () -> String,
    private val gitDir: File, private val home: File,
    private val notes: Notes, private val data: Store<SyncData>, private val merging: Merging, private val trustHost: (String, String) -> Unit,
) : SyncService {
    override val service = Service.GIT
    override val isOn get() = settings().on
    override val needsNetwork get() = !settings().url.startsWith("/")

    /** Git's own copy of the notebooks folder. */
    private val tree = File(gitDir.parentFile, gitDir.name + "-files")

    init { prepare(home) }

    override suspend fun sync() = withContext(Dispatchers.IO) {
        val s = settings()
        if (s.url.isBlank()) throw SyncFailure(Failure.SETUP, "The repository address is missing.")
        open().use { repo ->
            val git = JGit(repo)
            repeat(4) {
                fetch(git, s)
                val waiting = notes.access { copyIn(); commitAll(git, s); join(git, s) } ?: throw SyncFailure(Failure.SETUP, "ReOrgz can't open your notebooks folder.")
                if (!waiting) return@withContext
                if (push(git, s)) return@withContext
            }
            throw SyncFailure(Failure.SERVER, "The repository keeps changing. ReOrgz tries again later.")
        }
    }

    private fun open(): Repository {
        val s = settings()
        // JGit adds a .git file to the copy unless the new repository is bare.
        if (!File(gitDir, "HEAD").exists()) FileRepositoryBuilder().setGitDir(gitDir).setBare().setFS(FS.DETECTED).build().use { it.create(true) }
        val repo = FileRepositoryBuilder().setGitDir(gitDir).setWorkTree(tree).setFS(FS.DETECTED).build()
        repo.config.apply {
            setBoolean("core", null, "bare", false)
            setString("core", null, "worktree", tree.path)
            setBoolean("core", null, "filemode", false)
            setBoolean("core", null, "symlinks", false)
            setBoolean("core", null, "autocrlf", false)
            setBoolean("commit", null, "gpgsign", false)
            setString("remote", "origin", "url", s.url)
            setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
            save()
        }
        File(gitDir, "info").mkdirs()
        File(gitDir, "info/exclude").writeText(".stfolder*\n.stversions\n.stignore\n.syncthing.*\n~syncthing~*\n*.sync-conflict-*\n.git\n")
        // Point HEAD at the chosen branch before the first commit.
        if (repo.resolve(Constants.HEAD) == null) repo.updateRef(Constants.HEAD).link("refs/heads/${s.branch}")
        else if (repo.branch != s.branch) {
            val start = repo.resolve("refs/remotes/origin/${s.branch}") ?: repo.resolve(Constants.HEAD)
            if (repo.exactRef("refs/heads/${s.branch}") == null) repo.updateRef("refs/heads/${s.branch}").apply { setNewObjectId(start) }.update()
            repo.updateRef(Constants.HEAD).link("refs/heads/${s.branch}")
        }
        // Fill a new copy from the last commit, so that hidden files don't look deleted.
        if (!tree.exists()) {
            tree.mkdirs()
            if (repo.resolve(Constants.HEAD) != null) JGit(repo).reset().setMode(ResetCommand.ResetType.HARD).call()
        }
        return repo
    }

    /** Brings changes from the notebooks folder into Git's copy. Hidden files exist only in the copy. */
    private fun Notes.Access.copyIn() {
        val there = folder.list()?.filter { isShared(it.name) } ?: throw SyncFailure(Failure.SETUP, "ReOrgz can't open your notebooks folder.")
        val here = tree.walkTopDown().filter { it.isFile }.map { it.relativeTo(tree).invariantSeparatorsPath }.filter(::isShared).toList()
        val gone = here - there.map { it.name }.toSet()
        if (gone.size >= 3 && gone.size * 2 >= here.size && !data.value.deletesAllowed) {
            data.update { it.copy(deletesWaiting = gone.size, deletesFrom = service) }
            throw SyncFailure(Failure.SETUP, "Sync would delete ${gone.size} files. Open Sync to check this.")
        }
        data.update { it.deletesDone(service) }
        gone.forEach { File(tree, it).delete() }
        for (item in there) {
            val copy = File(tree, item.name)
            if (copy.lastModified() == item.modified && copy.length() == item.length) continue
            val bytes = folder.read(item.name)
            if (!copy.isFile || !copy.readBytes().contentEquals(bytes)) copy.writeSafely(bytes)
            copy.setLastModified(item.modified)
        }
    }

    private fun fetch(git: JGit, s: GitSettings) = guard { git.fetch().setRemote("origin").setRemoveDeletedRefs(true).signIn(s).call() }

    private fun commitAll(git: JGit, s: GitSettings) {
        git.add().addFilepattern(".").call()
        git.add().addFilepattern(".").setUpdate(true).call()
        val status = git.status().call()
        val changed = (status.added + status.changed + status.removed).sorted()
        if (changed.isEmpty()) return
        val names = changed.take(3).joinToString(", ") + if (changed.size > 3) " and ${changed.size - 3} more" else ""
        git.commit().author(s).setMessage("Update $names").call()
    }

    private fun org.eclipse.jgit.api.CommitCommand.author(s: GitSettings) = apply {
        val person = PersonIdent(s.authorName.ifBlank { "ReOrgz" }, s.authorEmail.ifBlank { "reorgz@localhost" })
        setAuthor(person); setCommitter(person); setSign(false)
    }

    /** Brings in the server's commits. Returns true if there is something to push. */
    private fun Notes.Access.join(git: JGit, s: GitSettings): Boolean {
        val repo = git.repository
        val theirs = repo.resolve("refs/remotes/origin/${s.branch}")
        val ours = repo.resolve(Constants.HEAD)
        if (theirs == null) return ours != null
        if (ours == null) {
            copyOut(repo, null, theirs)
            repo.updateRef("refs/heads/${s.branch}").apply { setNewObjectId(theirs) }.update()
            git.reset().setMode(ResetCommand.ResetType.HARD).call()
            return false
        }
        if (ours == theirs) return false
        RevWalk(repo).use { walk ->
            val a = walk.parseCommit(ours)
            val b = walk.parseCommit(theirs)
            if (walk.isMergedInto(b, a)) return true
            if (walk.isMergedInto(a, b)) {
                copyOut(repo, a, b)
                git.reset().setMode(ResetCommand.ResetType.HARD).setRef(theirs.name).call()
                return false
            }
            walk.reset()
            walk.revFilter = RevFilter.MERGE_BASE
            walk.markStart(a); walk.markStart(b)
            val base = walk.next()
            return merge(git, s, base, a, b)
        }
    }

    /** Saves the server's files in the notebooks folder. */
    private fun Notes.Access.copyOut(repo: Repository, from: RevCommit?, to: ObjectId) = RevWalk(repo).use { walk ->
        val commit = walk.parseCommit(to)
        changedPaths(repo, from, commit).filter(::isShared).forEach { name ->
            put(name, TreeWalk.forPath(repo, name, commit.tree)?.use { repo.open(it.getObjectId(0)).bytes })
        }
    }

    private fun Notes.Access.put(name: String, bytes: ByteArray?) = when {
        bytes != null -> writeBytes(name, bytes)
        Notes.isOurs(name) -> delete(name)
        else -> folder.delete(name)
    }

    private fun changedPaths(repo: Repository, from: RevCommit?, to: RevCommit): List<String> = TreeWalk(repo).use { walk ->
        walk.isRecursive = true
        if (from == null) walk.addTree(EmptyTreeIterator()) else walk.addTree(from.tree)
        walk.addTree(to.tree)
        buildList { while (walk.next()) if (walk.getObjectId(0) != walk.getObjectId(1)) add(walk.pathString) }
    }

    private fun Notes.Access.merge(git: JGit, s: GitSettings, base: RevCommit?, ours: RevCommit, theirs: RevCommit): Boolean {
        val repo = git.repository
        fun read(id: ObjectId) = repo.open(id).bytes
        val writes = LinkedHashMap<String, ByteArray?>()
        var waiting = false
        TreeWalk(repo).use { walk ->
            walk.isRecursive = true
            if (base == null) walk.addTree(EmptyTreeIterator()) else walk.addTree(base.tree)
            walk.addTree(ours.tree); walk.addTree(theirs.tree)
            while (walk.next()) {
                val name = walk.pathString
                val (o, a, b) = (0..2).map { walk.getObjectId(it) }
                val none = ObjectId.zeroId()
                when {
                    a == b || b == o -> Unit
                    a == o -> writes[name] = if (b == none) null else read(b)
                    // One side deleted a file that the other side changed: keep the changed file.
                    b == none -> Unit
                    a == none -> writes[name] = read(b)
                    Notes.isOurs(name) -> {
                        val merged = merging.merge(service, "git/$name", name, if (o == none) null else Notes.decode(read(o)).first, Notes.decode(read(a)).first, Notes.decode(read(b)).first)
                        if (merged == null) waiting = true else writes[name] = merged.toByteArray()
                    }
                    // Other files can't merge, so keep both.
                    else -> writes[name.substringBeforeLast('.', name) + " (from server)" + name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }] = read(b)
                }
            }
        }
        if (waiting) return false
        writes.forEach { (name, bytes) ->
            if (isShared(name)) put(name, bytes)
            else if (name.split('/').none { it == ".." || it == ".git" }) { if (bytes == null) File(tree, name).delete() else File(tree, name).writeSafely(bytes) }
        }
        copyIn()
        git.add().addFilepattern(".").call()
        git.add().addFilepattern(".").setUpdate(true).call()
        repo.writeMergeHeads(listOf(theirs))
        git.commit().author(s).setMessage("Merge changes from the server").call()
        return true
    }

    /** Returns false if someone else pushed first. */
    private fun push(git: JGit, s: GitSettings): Boolean {
        val spec = RefSpec("refs/heads/${s.branch}:refs/heads/${s.branch}")
        val results = guard { git.push().setRemote("origin").setRefSpecs(spec).signIn(s).call() }
        for (update in results.flatMap { it.remoteUpdates }) when (update.status) {
            RemoteRefUpdate.Status.OK, RemoteRefUpdate.Status.UP_TO_DATE -> Unit
            RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD, RemoteRefUpdate.Status.REJECTED_REMOTE_CHANGED -> return false
            else -> throw SyncFailure(Failure.SETUP, "The server refused the push: ${update.message ?: update.status}")
        }
        return true
    }

    private fun <T> guard(block: () -> T): T = try { block() } catch (e: TransportException) {
        val chain = generateSequence<Throwable>(e) { it.cause }.toList()
        val text = chain.mapNotNull { it.message }.joinToString(" ")
        throw when {
            chain.any { it is SyncFailure } -> chain.first { it is SyncFailure }
            listOf("not authorized", "auth", "Permission denied", "no CredentialsProvider", "403").any { text.contains(it, true) } || e.cause is UnsupportedCredentialItem ->
                SyncFailure(Failure.SIGN_IN, "The Git server refused your token or key.")
            listOf("not found", "no such", "does not appear to be a git").any { text.contains(it, true) } -> SyncFailure(Failure.SETUP, "The Git server has no repository at this address.")
            else -> SyncFailure(Failure.UNREACHABLE, reason(chain))
        }
    }

    /** The first cause says the most. The name of an unexpected error tells more than its message. */
    private fun reason(chain: List<Throwable>): String {
        val first = chain.lastOrNull { !it.message.isNullOrBlank() || it is Error || it is RuntimeException } ?: chain.first()
        return if (first is Error || first is RuntimeException) "${first.javaClass.simpleName}: ${first.message.orEmpty()}" else first.message.orEmpty()
    }

    private fun <C : TransportCommand<C, *>> C.signIn(s: GitSettings): C = apply {
        setTimeout(45)
        if (s.usesSsh) setTransportConfigCallback { t -> (t as? SshTransport)?.sshSessionFactory = sshFactory(s) }
        else if (token().isNotEmpty()) setCredentialsProvider(UsernamePasswordCredentialsProvider(s.user.ifBlank { "git" }, token()))
    }

    private fun sshFactory(s: GitSettings): SshdSessionFactory {
        val pair = readKey(sshKey()) ?: throw SyncFailure(Failure.SETUP, "Create an SSH key first.")
        return SshdSessionFactoryBuilder().setHomeDirectory(home).setSshDirectory(File(home, ".ssh").apply { mkdirs() })
            .setPreferredAuthentications("publickey").setDefaultKeysProvider { listOf(pair) }
            .setConfigStoreFactory { _, _, _ -> null }
            .setServerKeyDatabase { _, _ -> HostKeys(s.knownHosts, trustHost) }.build(null)
    }

    /** Trusts a server the first time, and refuses it if its key changes later. */
    private class HostKeys(private val known: Map<String, String>, private val trust: (String, String) -> Unit) : ServerKeyDatabase {
        /** A server can have several keys. The library asks for the kind of key that this returns. */
        override fun lookup(address: String, remote: InetSocketAddress, config: ServerKeyDatabase.Configuration): List<PublicKey> = listOfNotNull(known[address]?.let(::hostKey))

        override fun accept(address: String, remote: InetSocketAddress, key: PublicKey, config: ServerKeyDatabase.Configuration, provider: CredentialsProvider?): Boolean {
            val line = PublicKeyEntry.toString(key)
            val old = known[address]
            // Older versions kept only a hash.
            val isKnown = old == line || old == Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(key.encoded))
            if (old == null || isKnown && old != line) trust(address, line)
            if (old != null && !isKnown) throw SyncFailure(Failure.SETUP, "The server's identity changed. If you expected this, forget the server in Git settings.")
            return true
        }
    }

    /** The saved versions of a notebook, newest first. */
    suspend fun history(name: String, limit: Int = 100): List<Version> = withContext(Dispatchers.IO) {
        open().use { repo ->
            if (repo.resolve(Constants.HEAD) == null) return@use emptyList()
            JGit(repo).log().addPath(name).setMaxCount(limit).call().map { Version(it.name, it.commitTime * 1000L, it.authorIdent.name, it.shortMessage) }
        }
    }

    suspend fun textAt(name: String, version: String): String? = withContext(Dispatchers.IO) {
        open().use { repo ->
            RevWalk(repo).use { walk ->
                val commit = walk.parseCommit(repo.resolve(version))
                TreeWalk.forPath(repo, name, commit.tree)?.use { Notes.decode(repo.open(it.getObjectId(0)).bytes).first }
            }
        }
    }

    suspend fun branches(): List<String> = withContext(Dispatchers.IO) {
        val s = settings()
        guard { JGit.lsRemoteRepository().setRemote(s.url).setHeads(true).signIn(s).call() }.map { it.name.removePrefix("refs/heads/") }.sorted()
    }

    /** Starts over with a new address. Notebooks stay as they are. */
    fun forget() { gitDir.deleteRecursively(); tree.deleteRecursively() }

    companion object {
        /** Files that belong in the notebooks folder. */
        private fun isShared(name: String) = name.split('/').none { it.startsWith(".") || it.startsWith("~syncthing~") } && conflictOf(name) == null

        private var ready = false

        /** JGit and its SSH library expect a desktop computer, so tell them where they are. */
        @Synchronized
        private fun prepare(home: File) {
            if (ready) return
            ready = true
            home.mkdirs()
            OsUtils.setCurrentUser("reorgz")
            if (System.getProperty("java.vendor").orEmpty().contains("Android")) System.setProperty("user.home", home.path)
            val real = SystemReader.getInstance()
            SystemReader.setInstance(object : SystemReader() {
                override fun getHostname() = "phone"
                override fun getenv(variable: String): String? = if (variable == "HOME" || variable == "XDG_CONFIG_HOME") home.path else real.getenv(variable)
                override fun getProperty(key: String): String? = if (key == "user.home") home.path else real.getProperty(key)
                override fun openUserConfig(parent: Config?, fs: FS) = empty(parent, fs, "user")
                override fun openSystemConfig(parent: Config?, fs: FS) = empty(parent, fs, "system")
                override fun openJGitConfig(parent: Config?, fs: FS) = empty(parent, fs, "jgit")
                private fun empty(parent: Config?, fs: FS, name: String) = object : FileBasedConfig(parent, File(home, ".$name-config"), fs) {
                    override fun load() = Unit
                    override fun isOutdated() = false
                }
                override fun getCurrentTime() = real.currentTime
                override fun getTimezone(time: Long) = real.getTimezone(time)
            })
            FS.DETECTED.setUserHome(home)
        }

        /** Reads a server's key, or returns null for the hash that older versions kept. */
        fun hostKey(line: String): PublicKey? = runCatching { PublicKeyEntry.parsePublicKeyEntry(line).resolvePublicKey(null, emptyMap(), null) }.getOrNull()

        /** Makes a key pair as text: the private part, a space, and the public part. */
        fun newKey(): String {
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            return Base64.getEncoder().let { it.encodeToString(pair.private.encoded) + " " + it.encodeToString(pair.public.encoded) }
        }

        fun readKey(text: String): KeyPair? = runCatching {
            val (secret, open) = text.split(' ').map { Base64.getDecoder().decode(it) }
            val factory = KeyFactory.getInstance("EC")
            KeyPair(factory.generatePublic(X509EncodedKeySpec(open)), factory.generatePrivate(PKCS8EncodedKeySpec(secret)))
        }.getOrNull()

        /** The line that the user adds to the Git server. */
        fun publicLine(text: String): String? {
            val point = (readKey(text)?.public as? ECPublicKey)?.w ?: return null
            fun fixed(n: java.math.BigInteger) = n.toByteArray().let { b -> if (b.size >= 32) b.copyOfRange(b.size - 32, b.size) else ByteArray(32 - b.size) + b }
            fun part(b: ByteArray) = java.nio.ByteBuffer.allocate(4 + b.size).putInt(b.size).put(b).array()
            val blob = part("ecdsa-sha2-nistp256".toByteArray()) + part("nistp256".toByteArray()) + part(byteArrayOf(4) + fixed(point.affineX) + fixed(point.affineY))
            return "ecdsa-sha2-nistp256 ${Base64.getEncoder().encodeToString(blob)} reorgz"
        }
    }
}
