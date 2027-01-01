package com.collintfr.reorgz.data

import java.io.File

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

    override fun list(): List<Folder.Item>? = if (!root.isDirectory) null else
        root.walkTopDown().onEnter { it == root || !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.map(::item).toList()

    private fun item(f: File) = Folder.Item(f.relativeTo(root).invariantSeparatorsPath, f.lastModified(), f.length())
    override fun read(name: String): ByteArray = File(root, name).readBytes()
    override fun write(name: String, bytes: ByteArray): Folder.Item = File(root, name).let { it.writeSafely(bytes); item(it) }
    override fun delete(name: String) { File(root, name).delete() }
    override fun share(name: String): String? = File(root, name).takeIf { it.isFile }?.path
    override fun watch(changed: () -> Unit) = AutoCloseable { }
}
