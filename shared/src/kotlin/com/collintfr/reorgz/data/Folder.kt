package com.collintfr.reorgz.data

import java.io.File
import java.nio.file.ClosedWatchServiceException
import java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import java.nio.file.StandardWatchEventKinds.ENTRY_DELETE
import java.nio.file.StandardWatchEventKinds.ENTRY_MODIFY
import java.nio.file.StandardWatchEventKinds.OVERFLOW
import java.nio.file.WatchKey
import kotlin.concurrent.thread

/** The notebooks folder. Names use "/" between folders. Hidden files and folders don't show. */
interface Folder {
    data class Item(val name: String, val modified: Long, val length: Long)

    /** Lists every file, or returns null if the folder can't be opened. It never gives half a list. */
    fun list(): List<Item>?
    fun read(name: String): ByteArray
    /** Saves a file. If this fails, the old file comes back. */
    fun write(name: String, bytes: ByteArray): Item
    fun delete(name: String)
    /** Where the folder is on the device, if that is known. Other apps can use this address. */
    val path: File?
    /** An address that another app can open. */
    fun share(name: String): String?
    /** Calls [changed] after another app changes a file. */
    fun watch(changed: () -> Unit): AutoCloseable
}

/** Every folder around a file, from the outside in: "a" and "a/b" for "a/b/c.org". */
fun foldersOf(name: String): List<String> = name.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }

/** A folder that the app can use directly, as on a computer. */
class PlainFolder(private val root: File) : Folder {
    override val path: File get() = root

    /** The folder and every folder in it that isn't hidden. A link that leads back to one of them counts once. */
    private fun folders(): List<File> {
        val seen = HashSet<String>()
        return root.walkTopDown().onEnter { (it == root || !it.name.startsWith(".")) && seen.add(it.canonicalPath) }.filter { it.isDirectory }.toList()
    }

    override fun list(): List<Folder.Item>? {
        if (!root.isDirectory) return null
        return folders().flatMap { f -> (f.listFiles() ?: return null).filter { it.isFile && !it.name.startsWith(".") } }.map(::item)
    }

    private fun item(f: File) = Folder.Item(f.relativeTo(root).invariantSeparatorsPath, f.lastModified(), f.length())
    override fun read(name: String): ByteArray = File(root, name).readBytes()
    override fun write(name: String, bytes: ByteArray): Folder.Item = File(root, name).let { it.writeSafely(bytes); item(it) }
    override fun delete(name: String) { File(root, name).delete() }
    override fun share(name: String): String? = File(root, name).takeIf { it.isFile }?.path

    override fun watch(changed: () -> Unit): AutoCloseable {
        if (!root.isDirectory) return AutoCloseable { }
        val service = root.toPath().fileSystem.newWatchService()
        val watched = HashMap<WatchKey, String>()
        fun follow() = folders().filter { it.path !in watched.values }.forEach { f ->
            runCatching { watched[f.toPath().register(service, ENTRY_CREATE, ENTRY_MODIFY, ENTRY_DELETE)] = f.path }
        }
        follow()
        thread(isDaemon = true, name = "notes") {
            try {
                while (true) {
                    val key = service.take()
                    // The app's own temporary files and other hidden ones don't matter.
                    val matters = key.pollEvents().any { it.kind() == OVERFLOW || !it.context().toString().startsWith(".") }
                    if (!key.reset()) watched.remove(key)
                    if (matters) { follow(); changed() }
                }
            } catch (_: ClosedWatchServiceException) { }
        }
        return service
    }
}
