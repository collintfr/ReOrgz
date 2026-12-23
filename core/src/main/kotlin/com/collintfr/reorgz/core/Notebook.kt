package com.collintfr.reorgz.core

import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import kotlinx.serialization.Serializable

/** An org file. [name] is its path inside the notebooks folder, such as "home/bills.org". */
data class Notebook(val name: String, val doc: Document) {
    val isArchive: Boolean get() = name.endsWith(ARCHIVE_ENDING)
    /** The color and the icon that the user picked, or null. */
    val color: String? get() = doc.setting(COLOR)?.lowercase()?.takeIf { it in Palette.notebooks }
    val icon: String? get() = doc.setting(ICON)?.lowercase()?.takeIf { it in NotebookIcons.all }
    val label: String get() = doc.title ?: name.removeSuffix(".org")

    companion object {
        const val ARCHIVE_ENDING = "_archive"
        const val COLOR = "REORGZ_COLOR"
        const val ICON = "REORGZ_ICON"
        fun isNotebook(name: String): Boolean = name.endsWith(".org") || name.endsWith(".org$ARCHIVE_ENDING")
    }
}

/**
 * Points to an entry even after other entries move. [copy] tells apart entries that have the
 * same titles above them.
 */
@Serializable
data class EntryRef(val notebook: String, val path: List<String>, val copy: Int = 0) {
    /** A short name for the agent and for Android, which need plain text. */
    val handle: String
        get() {
            var hash = 1125899906842597L
            for (c in notebook + "\u0000" + path.joinToString("\u0001") + "\u0000" + copy) hash = 31 * hash + c.code
            return (hash and Long.MAX_VALUE).toString(36).takeLast(7).padStart(7, '0')
        }
    val title: String get() = path.last()
}

fun Notebook.ref(index: Int): EntryRef {
    val path = doc.path(index)
    return EntryRef(name, path, (0 until index).count { doc.entries[it].title == path.last() && doc.path(it) == path })
}

fun Notebook.find(ref: EntryRef): Int? {
    if (ref.notebook != name) return null
    var copy = 0
    return doc.entries.indices.firstOrNull { doc.entries[it].title == ref.title && doc.path(it) == ref.path && copy++ == ref.copy }
}

data class Found(val notebook: Notebook, val index: Int) {
    val entry: Entry get() = notebook.doc.entries[index]
}

fun List<Notebook>.find(ref: EntryRef): Found? =
    firstOrNull { it.name == ref.notebook }?.let { n -> n.find(ref)?.let { Found(n, it) } }

fun List<Notebook>.find(handle: String): Found? {
    for (n in this) for (i in n.doc.entries.indices) if (n.ref(i).handle == handle) return Found(n, i)
    return null
}
