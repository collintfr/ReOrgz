package com.collintfr.reorgz.data

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
import android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID
import android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED
import android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE
import android.provider.DocumentsContract.Document.COLUMN_SIZE
import android.provider.DocumentsContract.Document.MIME_TYPE_DIR
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/** The notebooks folder. Names use "/" between folders. Hidden files and folders don't show. */
interface Folder {
    data class Item(val name: String, val modified: Long, val length: Long)

    /** Lists every file, or returns null if the folder can't be opened. It never gives half a list. */
    fun list(): List<Item>?
    fun read(name: String): ByteArray
    /** Saves a file. If this fails, the old file comes back. */
    fun write(name: String, bytes: ByteArray): Item
    fun delete(name: String)
    /** Where the folder is on the phone, if that is known. Other apps can use this address. */
    val path: File?
    /** An address that another app can open. */
    fun share(name: String): Uri?
    /** Calls [changed] after another app changes a file. */
    fun watch(changed: () -> Unit): AutoCloseable
}

/** Every folder around a file, from the outside in: "a" and "a/b" for "a/b/c.org". */
fun foldersOf(name: String): List<String> = name.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }

/** A folder that the app can use directly. The app uses it only in tests. */
class PlainFolder(private val root: File) : Folder {
    override val path: File get() = root

    override fun list(): List<Folder.Item>? = if (!root.isDirectory) null else
        root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.map(::item).toList()

    private fun item(f: File) = Folder.Item(f.relativeTo(root).invariantSeparatorsPath, f.lastModified(), f.length())
    override fun read(name: String): ByteArray = File(root, name).readBytes()
    override fun write(name: String, bytes: ByteArray): Folder.Item = File(root, name).let { it.writeSafely(bytes); item(it) }
    override fun delete(name: String) { File(root, name).delete() }
    override fun share(name: String): Uri? = null
    override fun watch(changed: () -> Unit) = AutoCloseable { }
}

/**
 * The folder that the user picked in Android's folder picker. ReOrgz can't see anything else.
 *
 * Android can't replace a picked file in one step. So [saving] keeps a copy of both versions
 * until a save is complete, and [list] repairs a save that didn't finish.
 */
class PickedFolder(private val context: Context, private val tree: Uri, private val saving: File) : Folder {
    private val resolver get() = context.contentResolver
    private val top = DocumentsContract.getTreeDocumentId(tree)
    /** The id of each file and folder in the last list. The top folder has an empty name. */
    private val ids = HashMap<String, String>()

    override val path: File? = place(tree)

    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun children(id: String): Cursor =
        resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), COLUMNS, null, null) ?: throw IOException("Can't open the folder")

    @Synchronized
    override fun list(): List<Folder.Item>? = try {
        val found = scan()
        if (repair(found.associateBy { it.name })) scan() else found
    } catch (e: Exception) {
        // The permission is gone, the memory card is out, or the folder was deleted.
        Log.w("ReOrgz", "Can't open the notebooks folder", e)
        null
    }

    private fun scan(): List<Folder.Item> {
        val found = ArrayList<Folder.Item>()
        val next = HashMap<String, String>()
        next[""] = top
        val waiting = ArrayDeque(listOf(""))
        while (waiting.isNotEmpty()) {
            val folder = waiting.removeFirst()
            children(next.getValue(folder)).use { c ->
                while (c.moveToNext()) {
                    val short = c.getString(1) ?: continue
                    if (short.startsWith(".")) continue
                    val name = if (folder.isEmpty()) short else "$folder/$short"
                    next[name] = c.getString(0)
                    if (c.getString(2) == MIME_TYPE_DIR) waiting += name else found += Folder.Item(name, c.getLong(3), c.getLong(4))
                }
                if (c.extras?.getString(DocumentsContract.EXTRA_ERROR) != null) throw IOException("The folder isn't complete")
            }
        }
        ids.clear(); ids.putAll(next)
        return found
    }

    @Synchronized
    override fun read(name: String): ByteArray {
        val id = ids[name] ?: throw FileNotFoundException(name)
        return resolver.openInputStream(uri(id))?.use { it.readBytes() } ?: throw FileNotFoundException(name)
    }

    @Synchronized
    override fun write(name: String, bytes: ByteArray): Folder.Item {
        // Without a list, an old file would look new.
        if (ids.isEmpty() && list() == null) throw IOException("Can't open the folder")
        val old = if (name in ids) read(name) else null
        val copy = File(saving, hash(name))
        Unfinished(name, wanted = bytes, other = old).save(copy)
        try {
            put(name, bytes)
        } catch (e: Exception) {
            // Put the old text back. If that fails too, the next list tries again.
            Unfinished(name, wanted = old, other = bytes).save(copy)
            if (runCatching { if (old == null) delete(name) else put(name, old) }.isSuccess) copy.delete()
            throw e as? IOException ?: IOException("Can't save $name", e)
        }
        copy.delete()
        return item(name)
    }

    private fun item(name: String): Folder.Item =
        resolver.query(uri(ids.getValue(name)), COLUMNS, null, null)?.use { c ->
            if (c.moveToFirst()) Folder.Item(name, c.getLong(3), c.getLong(4)) else null
        } ?: throw FileNotFoundException(name)

    private fun put(name: String, bytes: ByteArray) {
        val id = ids[name] ?: create(name)
        val file = resolver.openFileDescriptor(uri(id), "wt") ?: throw FileNotFoundException(name)
        file.use { f -> FileOutputStream(f.fileDescriptor).use { it.write(bytes); it.flush(); runCatching { f.fileDescriptor.sync() } } }
    }

    private fun create(name: String): String {
        var parent = top
        foldersOf(name).forEach { parent = ids[it] ?: make(it, MIME_TYPE_DIR, parent) }
        return make(name, "application/octet-stream", parent)
    }

    private fun make(name: String, type: String, parent: String): String {
        val short = name.substringAfterLast('/')
        val made = DocumentsContract.createDocument(resolver, uri(parent), type, short) ?: throw IOException("Can't create $name")
        val id = DocumentsContract.getDocumentId(made)
        ids[name] = id
        val real = resolver.query(uri(id), COLUMNS, null, null)?.use { if (it.moveToFirst()) it.getString(1) else null }
        if (real != short) { delete(name); throw IOException("This phone can't save a file with the name $name") }
        return id
    }

    @Synchronized
    override fun delete(name: String) {
        val id = ids[name] ?: return
        try { DocumentsContract.deleteDocument(resolver, uri(id)) } catch (_: FileNotFoundException) { } catch (e: IllegalArgumentException) { throw IOException(e) }
        ids.remove(name)
    }

    /** Finishes saves that a crash or a full disk stopped. Returns true if a file changed. */
    private fun repair(found: Map<String, Folder.Item>): Boolean {
        var changed = false
        for (copy in saving.listFiles().orEmpty()) {
            if (copy.name.endsWith(".tmp")) { copy.delete(); continue }
            val u = Unfinished.load(copy)
            if (u != null && u.applies(if (u.name in found) read(u.name) else null)) {
                if (u.wanted == null) delete(u.name) else put(u.name, u.wanted)
                changed = true
            }
            copy.delete()
        }
        return changed
    }

    @Synchronized
    override fun share(name: String): Uri? = ids[name]?.let(::uri)

    override fun watch(changed: () -> Unit): AutoCloseable {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(selfChange: Boolean) = changed() }
        // Android reports changes in a folder only while a list of it is open.
        val open = synchronized(this) {
            runCatching { scan() }
            ids.filterKeys { n -> n.isEmpty() || ids.keys.any { it.startsWith("$n/") } }.values.take(50)
        }.mapNotNull { id -> runCatching { children(id).also { it.registerContentObserver(observer) } }.getOrNull() }
        return AutoCloseable { open.forEach { it.unregisterContentObserver(observer); it.close() } }
    }

    companion object {
        private val COLUMNS = arrayOf(COLUMN_DOCUMENT_ID, COLUMN_DISPLAY_NAME, COLUMN_MIME_TYPE, COLUMN_LAST_MODIFIED, COLUMN_SIZE)
        private const val PHONE = "com.android.externalstorage.documents"

        /** Keeps the user's permission after the app closes. */
        fun keepAccess(context: Context, tree: Uri) =
            context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        /** The address of a picked folder on the phone or its memory card. */
        fun place(tree: Uri): File? {
            if (tree.authority != PHONE) return null
            val (volume, inside) = DocumentsContract.getTreeDocumentId(tree).split(':', limit = 2).takeIf { it.size == 2 } ?: return null
            return File(if (volume == "primary") Environment.getExternalStorageDirectory() else File("/storage", volume), inside)
        }
    }
}

/** A save that may not be complete. Null means that the file shouldn't be there. */
class Unfinished(val name: String, val wanted: ByteArray?, val other: ByteArray?) {
    /** False if another app has changed the file since, so its text must stay. */
    fun applies(current: ByteArray?): Boolean {
        if (current == null) return wanted != null && other == null
        if (wanted != null && current.contentEquals(wanted)) return false
        return listOfNotNull(wanted, other).any { it.size >= current.size && current.indices.all { i -> it[i] == current[i] } }
    }

    fun save(file: File) {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeUTF(name)
            for (b in listOf(wanted, other)) { out.writeInt(b?.size ?: -1); b?.let(out::write) }
        }
        file.writeSafely(bytes.toByteArray())
    }

    companion object {
        fun load(file: File): Unfinished? = runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                fun part() = input.readInt().let { n -> if (n < 0) null else ByteArray(n).also(input::readFully) }
                Unfinished(input.readUTF(), part(), part())
            }
        }.getOrNull()
    }
}
