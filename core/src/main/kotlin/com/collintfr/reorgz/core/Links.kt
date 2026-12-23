package com.collintfr.reorgz.core

/** What an org link points to. */
sealed interface LinkTarget {
    data class Web(val address: String) : LinkTarget
    data class Note(val ref: EntryRef) : LinkTarget
    data class Book(val name: String) : LinkTarget
    /** Another file in the notebooks folder, such as a picture. */
    data class File(val name: String) : LinkTarget
}

object Links {
    private val WEB = Regex("^(https?|mailto|tel|geo|sms):.*", RegexOption.IGNORE_CASE)

    /** Finds the target of [link] in the notebook [from]. Returns null if it isn't there. */
    fun resolve(link: String, from: String, notebooks: List<Notebook>): LinkTarget? {
        val text = link.trim()
        if (WEB.matches(text)) return LinkTarget.Web(text)
        if (text.startsWith("id:", true)) {
            val id = text.drop(3).substringBefore("::").trim()
            return notebooks.firstNotNullOfOrNull { n -> n.entry { it.property("ID")?.trim() == id } }
        }
        val isFile = text.startsWith("file:", true) || text.startsWith("./") || text.startsWith("../") || text.startsWith("/") || text.startsWith("~/")
        val here = notebooks.firstOrNull { it.name == from }
        if (!isFile) here?.search(text)?.let { return it }
        val path = text.replaceFirst(Regex("^file:(//)?", RegexOption.IGNORE_CASE), "")
        val name = place(path.substringBefore("::"), from)
        val inside = path.substringAfter("::", "")
        if (name == null || !isFile && '.' !in name) return null
        // An address from another computer has other folders above the notebook, so look at its last part too.
        val book = notebooks.firstOrNull { it.name == name } ?: notebooks.filter { name.endsWith("/" + it.name) }.maxByOrNull { it.name.length }
            ?: notebooks.filter { path.startsWith("/") || path.startsWith("~") }.singleOrNull { it.name.substringAfterLast('/') == name.substringAfterLast('/') }
        return when {
            book != null -> if (inside.isBlank()) LinkTarget.Book(book.name) else book.search(inside) ?: LinkTarget.Book(book.name)
            Notebook.isNotebook(name) -> null
            else -> LinkTarget.File(name)
        }
    }

    /** Joins a relative address with the folder of the notebook. Returns null if it leaves the notebooks folder. */
    private fun place(path: String, from: String): String? {
        if (path.startsWith("/") || path.startsWith("~")) return path.trimStart('~', '/')
        val parts = ArrayDeque(from.split('/').dropLast(1))
        for (p in path.split('/')) when (p) {
            "", "." -> Unit
            ".." -> if (parts.isEmpty()) return null else parts.removeLast()
            else -> parts += p
        }
        return parts.joinToString("/").ifEmpty { null }
    }

    private fun Notebook.search(text: String): LinkTarget? = when {
        text.startsWith("#") -> entry { it.property("CUSTOM_ID")?.trim() == text.drop(1).trim() }
        else -> text.removePrefix("*").trim().let { t -> entry { it.title.trim() == t } ?: entry { it.title.trim().equals(t, true) } }
    }

    private fun Notebook.entry(matches: (com.collintfr.orgzly.Entry) -> Boolean): LinkTarget? =
        doc.entries.indexOfFirst(matches).takeIf { it >= 0 }?.let { LinkTarget.Note(ref(it)) }
}
