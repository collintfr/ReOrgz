package com.collintfr.reorgz.data

import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Merger
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.SyncPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/**
 * The notebooks folder. The org files are the real data, and this class keeps a parsed copy in
 * memory. Every write first checks the disk, so changes from other apps are never lost.
 */
class Notes(private val folder: () -> File?) {
    private data class Known(val modified: Long, val length: Long, val charset: Charset, val notebook: Notebook)

    private val lock = Mutex()
    private val known = HashMap<String, Known>()
    private val state = MutableStateFlow<List<Notebook>>(emptyList())
    private val edited = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    private val undoSteps = ArrayDeque<Map<String, Pair<String?, String?>>>()
    private val canUndoState = MutableStateFlow(0)

    val notebooks: StateFlow<List<Notebook>> get() = state
    val loaded = MutableStateFlow(false)
    /** Fires after the user or Thoughty changes a note, but not after a sync. */
    val edits: SharedFlow<Unit> get() = edited
    /** Goes up with each change that you can undo. 0 means there is nothing to undo. */
    val undoCount: StateFlow<Int> get() = canUndoState

    /** Reads and writes files while no other part of the app can. */
    inner class Access(private val root: File) {
        internal val changes = LinkedHashMap<String, Pair<String?, String?>>()
        val notebooks: List<Notebook> get() = known.values.map { it.notebook }.sortedBy { it.name.lowercase() }

        fun text(name: String): String? = known[name]?.notebook?.doc?.text

        fun write(name: String, text: String) {
            require(safe(name)) { "Bad notebook name" }
            val before = text(name)
            if (before == text) return
            val file = File(root, name)
            val charset = known[name]?.charset?.takeIf { it.newEncoder().canEncode(text) } ?: Charsets.UTF_8
            file.writeSafely(text.toByteArray(charset))
            known[name] = Known(file.lastModified(), file.length(), charset, Notebook(name, Document.parse(text)))
            changes[name] = (changes[name]?.first ?: before) to text
        }

        fun delete(name: String) {
            val before = text(name) ?: return
            File(root, name).delete()
            known.remove(name)
            changes[name] = (changes[name]?.first ?: before) to null
        }

        /** Other files in the folder, such as Syncthing's conflict files. */
        fun file(name: String): File = File(root, name)
    }

    /** Runs [block] on fresh files. Returns null if there is no folder yet. */
    suspend fun <T> access(block: suspend Access.() -> T): T? = withContext(Dispatchers.IO) {
        lock.withLock {
            val root = folder()?.takeIf { it.isDirectory } ?: return@withLock null
            refresh(root)
            val access = Access(root)
            try { access.block() } finally { publish(access) }
        }
    }

    private fun publish(access: Access) {
        val now = access.notebooks
        if (state.value.map { it.name } != now.map { it.name } || state.value.zip(now).any { (a, b) -> a !== b }) state.value = now
        loaded.value = true
    }

    /** Makes a change that the user can undo. [change] gives the new document for each notebook. */
    suspend fun edit(change: (List<Notebook>) -> Map<String, Document?>): Boolean = access {
        change(notebooks).forEach { (name, doc) -> if (doc == null) delete(name) else write(name, doc.text) }
        if (changes.isEmpty()) return@access false
        undoSteps.addLast(changes.toMap())
        if (undoSteps.size > 50) undoSteps.removeFirst()
        canUndoState.value++
        true
    }?.also { if (it) edited.emit(Unit) } ?: false

    /** Changes one notebook. */
    suspend fun edit(name: String, change: (Notebook) -> Document?): Boolean = edit { all ->
        val n = all.firstOrNull { it.name == name }
        val doc = n?.let(change)
        if (doc == null) emptyMap() else mapOf(name to doc)
    }

    /** Takes back the last change, and keeps any newer change from another app. */
    suspend fun undo() {
        access {
            val step = undoSteps.removeLastOrNull() ?: return@access
            step.forEach { (name, texts) ->
                val (before, after) = texts
                val current = text(name)
                when {
                    before == null -> if (current == after) delete(name)
                    current == after || current == null || after == null -> write(name, before)
                    else -> Merger.merge(after, before, current).let { if (it.conflicts.isEmpty()) write(name, it.text) }
                }
            }
            if (undoSteps.isEmpty()) canUndoState.value = 0
        }
        edited.emit(Unit)
    }

    suspend fun reload() { access { } }

    private fun refresh(root: File) {
        val seen = HashSet<String>()
        root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile }.forEach { file ->
            val name = file.relativeTo(root).invariantSeparatorsPath
            if (!isOurs(name)) return@forEach
            seen += name
            val old = known[name]
            if (old != null && old.modified == file.lastModified() && old.length == file.length()) return@forEach
            val modified = file.lastModified()
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@forEach
            val (text, charset) = decode(bytes)
            if (old?.notebook?.doc?.text == text) known[name] = old.copy(modified = modified, length = bytes.size.toLong())
            else known[name] = Known(modified, bytes.size.toLong(), charset, Notebook(name, Document.parse(text)))
        }
        known.keys.retainAll(seen)
    }

    companion object {
        fun isOurs(name: String): Boolean = Notebook.isNotebook(name) && !name.substringAfterLast('/').startsWith(".") && SyncPlan.conflictOf(name) == null

        fun safe(name: String): Boolean = Notebook.isNotebook(name) && !name.startsWith("/") &&
            name.split('/').none { it.isBlank() || it.startsWith(".") } && name.none { it == '\u0000' || it == '\\' }

        /** Reads UTF-8. Older files that aren't UTF-8 still keep every byte. */
        fun decode(bytes: ByteArray): Pair<String, Charset> = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() to Charsets.UTF_8
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1) to Charsets.ISO_8859_1
        }
    }
}
