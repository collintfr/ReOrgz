package com.collintfr.reorgz.data

import java.util.logging.Level
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

/** The entries of this notebook come from a calendar link, so an edit would not last. */
class LockedNotebook(name: String) : IOException("$name comes from a calendar")

/**
 * The notebooks folder. The org files are the real data, and this class keeps a parsed copy in
 * memory. Every write first checks the disk, so changes from other apps are never lost.
 */
class Notes(private val folder: () -> Folder?) {
    private data class Known(val modified: Long, val length: Long, val charset: Charset, val notebook: Notebook)

    private val lock = Mutex()
    private val known = HashMap<String, Known>()
    private val state = MutableStateFlow<List<Notebook>>(emptyList())
    private val edited = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    /** What one step changed in a notebook. The encoding brings back every byte of an old file. */
    internal data class Edit(val before: String?, val after: String?, val charset: Charset?)

    private val undoSteps = ArrayDeque<Map<String, Edit>>()
    private val canUndoState = MutableStateFlow(0)

    val notebooks: StateFlow<List<Notebook>> get() = state
    fun notebook(name: String?): Notebook? = state.value.named(name)
    fun find(ref: EntryRef): Found? = findEntry(state.value, ref)
    val loaded = MutableStateFlow(false)
    /** True if the folder can't be opened. The app then keeps showing the last notes it read. */
    val missing = MutableStateFlow(false)
    /** Fires after the user or Thoughty changes a note, but not after a sync. */
    val edits: SharedFlow<Unit> get() = edited
    private val marked = MutableStateFlow(emptySet<EntryRef>())
    /** Notes that Thoughty, sync or another app added or changed, until the user opens them. */
    val fresh: StateFlow<Set<EntryRef>> get() = marked
    /** Goes up with each change that you can undo. 0 means there is nothing to undo. */
    val undoCount: StateFlow<Int> get() = canUndoState

    /** Reads and writes files while no other part of the app can. */
    inner class Access(val folder: Folder) {
        /** True if the user makes this change, so it needs no mark. */
        internal var isOwn = false
        internal val changes = LinkedHashMap<String, Edit>()
        val notebooks: List<Notebook> get() = known.values.map { it.notebook }.sortedBy { it.name.lowercase() }

        fun text(name: String): String? = known[name]?.notebook?.doc?.text()

        fun write(name: String, text: String) {
            require(safe(name)) { "Bad notebook name" }
            val before = text(name)
            if (before == text) return
            val old = charset(name)
            save(name, text, old?.takeIf { it.newEncoder().canEncode(text) } ?: Charsets.UTF_8)
            changed(name, before, text, old)
        }

        /** Saves a file from another place, byte for byte. */
        fun writeBytes(name: String, bytes: ByteArray) {
            val item = folder.write(name, bytes)
            if (isOurs(name)) decode(bytes).let { (text, charset) -> keep(item, text, charset) }
        }

        fun charset(name: String): Charset? = known[name]?.charset

        /** Reads the file with another encoding and saves it as UTF-8. */
        fun convert(name: String, from: Charset) {
            val text = String(folder.read(name), from)
            val before = text(name)
            val old = charset(name)
            save(name, text, Charsets.UTF_8)
            changed(name, before, text, old)
        }

        private fun changed(name: String, before: String?, after: String?, charset: Charset?) {
            val first = changes[name]
            changes[name] = if (first == null) Edit(before, after, charset) else first.copy(after = after)
        }

        internal fun save(name: String, text: String, charset: Charset) {
            keep(folder.write(name, text.toByteArray(charset)), text, charset)
        }

        private fun keep(item: Folder.Item, text: String, charset: Charset) {
            known[item.name] = Known(item.modified, item.length, charset, Notebook(item.name, Document.parse(text)))
        }

        fun delete(name: String) {
            val before = text(name) ?: return
            val old = charset(name)
            folder.delete(name)
            known.remove(name)
            changed(name, before, null, old)
        }
    }

    /** Runs [block] on fresh files. Returns null if there is no folder yet. */
    suspend fun <T> access(block: suspend Access.() -> T): T? = withContext(Dispatchers.IO) {
        lock.withLock {
            val root = folder()
            val files = root?.list()
            // If one file can't be read, stop. A missing notebook would look deleted to sync.
            val isOpen = files != null && try { refresh(root, files); true } catch (e: IOException) { LOG.log(Level.WARNING, "Can't read a notebook", e); false }
            missing.value = !isOpen
            if (!isOpen) return@withLock null
            val access = Access(root)
            mark(state.value, access.notebooks)
            val before = access.notebooks
            try { access.block() } finally { if (!access.isOwn) mark(before, access.notebooks); publish(access) }
        }
    }

    private fun mark(old: List<Notebook>, now: List<Notebook>) {
        if (!loaded.value) return
        val byName = old.associateBy { it.name }
        val new = now.filter { !it.isArchive() }.flatMap { n -> byName[n.name]?.takeIf { it !== n }?.let { freshNotes(it, n) }.orEmpty() }
        if (new.isNotEmpty()) marked.value += new
    }

    /** Takes the mark off one note, or off all of them. */
    fun seen(ref: EntryRef? = null) { marked.value = if (ref == null) emptySet() else marked.value - ref }

    private fun publish(access: Access) {
        val now = access.notebooks
        if (state.value.map { it.name } != now.map { it.name } || state.value.zip(now).any { (a, b) -> a !== b }) state.value = now
        loaded.value = true
    }

    /** Saves a notebook as UTF-8. The user can undo it. */
    suspend fun convert(name: String, from: Charset) = step { convert(name, from) }

    /** The file as it would look with another encoding. */
    suspend fun preview(name: String, from: Charset): String? = access { runCatching { String(folder.read(name), from) }.getOrNull() }
    suspend fun charset(name: String): Charset? = access { charset(name) }

    /** Makes a change that the user can undo. [change] gives the new document for each notebook. */
    suspend fun edit(mark: Boolean = false, change: (List<Notebook>) -> Map<String, Document?>): Boolean = step(mark) {
        val new = change(notebooks)
        notebooks.forEach { old -> if (new[old.name]?.let { isLocked(old, it) } == true) throw LockedNotebook(old.name) }
        new.forEach { (name, doc) -> if (doc == null) delete(name) else write(name, doc.text()) }
    }

    private suspend fun step(mark: Boolean = false, change: Access.() -> Unit): Boolean = access {
        isOwn = !mark
        change()
        if (changes.isEmpty()) return@access false
        remember(changes.toMap())
        true
    }?.also { if (it) edited.emit(Unit) } ?: false

    /** Lets the user undo what [work] brings in from the server, such as a suggestion that they just approved. */
    suspend fun <T> undoable(work: suspend () -> T): T {
        fun texts() = state.value.associate { it.name to it.doc.text() }
        val before = texts()
        val result = work()
        val after = texts()
        val step = (before.keys + after.keys).filter { before[it] != after[it] }.associateWith { Edit(before[it], after[it], known[it]?.charset) }
        if (step.isNotEmpty()) access { remember(step) }
        return result
    }

    private fun remember(step: Map<String, Edit>) {
        undoSteps.addLast(step)
        if (undoSteps.size > 50) undoSteps.removeFirst()
        canUndoState.value++
    }

    /** Changes one notebook. */
    suspend fun edit(name: String, change: (Notebook) -> Document?): Boolean = edit { all ->
        val doc = all.named(name)?.let(change)
        if (doc == null) emptyMap() else mapOf(name to doc)
    }

    /** Takes back the last change, and keeps any newer change from another app. */
    suspend fun undo() {
        access {
            isOwn = true
            val step = undoSteps.removeLastOrNull() ?: return@access
            step.forEach { (name, edit) ->
                val (before, after, charset) = edit
                val current = text(name)
                when {
                    before == null -> if (current == after) delete(name)
                    current == after || current == null || after == null -> save(name, before, charset ?: Charsets.UTF_8)
                    else -> merge(after, before, current).let { if (it.conflicts.isEmpty()) write(name, it.text) }
                }
            }
            if (undoSteps.isEmpty()) canUndoState.value = 0
        }
        edited.emit(Unit)
    }

    suspend fun reload() { access { } }

    private fun refresh(root: Folder, files: List<Folder.Item>) {
        val seen = HashSet<String>()
        for (file in files) {
            if (!isOurs(file.name)) continue
            seen += file.name
            val old = known[file.name]
            if (old != null && old.modified == file.modified && old.length == file.length) continue
            val bytes = root.read(file.name)
            val (text, charset) = decode(bytes)
            known[file.name] = Known(file.modified, bytes.size.toLong(), charset, old?.notebook?.takeIf { it.doc.text() == text } ?: Notebook(file.name, Document.parse(text)))
        }
        known.keys.retainAll(seen)
    }

    companion object {
        fun isOurs(name: String): Boolean = isNotebook(name) && !name.substringAfterLast('/').startsWith(".") && conflictOf(name) == null

        fun safe(name: String): Boolean = isNotebook(name) && !name.startsWith("/") &&
            name.split('/').none { it.isBlank() || it.startsWith(".") } && name.none { it == '\u0000' || it == '\\' }

        /** Reads UTF-8. Older files that aren't UTF-8 still keep every byte. */
        fun decode(bytes: ByteArray): Pair<String, Charset> = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() to Charsets.UTF_8
        } catch (_: CharacterCodingException) {
            String(bytes, Charsets.ISO_8859_1) to Charsets.ISO_8859_1
        }
    }
}
