package com.collintfr.orgzly

/**
 * An org file. The entries are in file order, and each one keeps its exact source text, so
 * [text] returns the original bytes when nothing has changed.
 */
class Document private constructor(val preamble: String, val entries: List<Entry>, val defaults: Keywords) {
    val text: String by lazy { preamble + entries.joinToString("") { it.raw } }
    val keywords: Keywords by lazy { Keywords.fromPreamble(preamble, defaults) }

    /** The value of a "#+NAME:" line. */
    fun setting(name: String): String? = preamble.lineSequence()
        .firstOrNull { it.trimStart().startsWith("#+$name:", true) }?.substringAfter(':')?.trim()

    /** Sets a "#+NAME:" line, or removes it if [value] is null. The rest of the file stays the same. */
    fun withSetting(name: String, value: String?): Document {
        val lines = preamble.splitLines()
        val at = lines.indexOfFirst { it.trimStart().startsWith("#+$name:", true) }
        val newline = if (text.contains("\r\n")) "\r\n" else "\n"
        val line = "#+$name: $value$newline"
        val last = lines.indexOfLast { it.trimStart().startsWith("#+") }
        return when {
            at >= 0 -> withPreamble((lines.take(at) + listOfNotNull(line.takeIf { value != null }) + lines.drop(at + 1)).joinToString(""))
            value == null -> this
            else -> withPreamble(lines.take(last + 1).joinToString("") { if (it.endsWith("\n")) it else it + newline } + line + lines.drop(last + 1).joinToString(""))
        }
    }

    val title: String? get() = setting("TITLE")?.ifEmpty { null }
    val fileTags: List<String> by lazy { setting("FILETAGS")?.split(':', ' ')?.filter { it.isNotBlank() } ?: emptyList() }

    private val parents: IntArray by lazy {
        val stack = ArrayDeque<Int>()
        IntArray(entries.size) { i ->
            while (stack.isNotEmpty() && entries[stack.last()].level >= entries[i].level) stack.removeLast()
            val parent = stack.lastOrNull() ?: -1
            stack.addLast(i)
            parent
        }
    }

    fun parentOf(index: Int): Int? = parents[index].takeIf { it >= 0 }

    /** Parents from the top level down, without the entry itself. */
    fun ancestorsOf(index: Int): List<Int> = generateSequence(parentOf(index)) { parentOf(it) }.toList().reversed()

    /** The entry and everything under it. */
    fun subtree(index: Int): IntRange {
        var end = index
        while (end + 1 < entries.size && entries[end + 1].level > entries[index].level) end++
        return index..end
    }

    fun childrenOf(index: Int): List<Int> = subtree(index).drop(1).filter { parents[it] == index }

    fun inheritedTags(index: Int): List<String> =
        (fileTags + ancestorsOf(index).flatMap { entries[it].tags }).distinct()

    fun allTags(index: Int): List<String> = (inheritedTags(index) + entries[index].tags).distinct()

    fun inheritedProperty(index: Int, name: String): String? =
        entries[index].property(name) ?: ancestorsOf(index).reversed().firstNotNullOfOrNull { entries[it].property(name) }

    /** Titles from the top level down to this entry. */
    fun path(index: Int): List<String> = (ancestorsOf(index) + index).map { entries[it].title }

    fun replace(index: Int, entry: Entry): Document =
        if (entry.raw == entries[index].raw) this
        else rebuild(entries.toMutableList().also { it[index] = entry })

    /** Replaces a run of entries. The result always keeps one heading per line. */
    fun splice(range: IntRange, replacement: List<Entry>): Document =
        rebuild(entries.take(range.first) + replacement + entries.drop(range.last + 1))

    fun withPreamble(value: String): Document {
        val fixed = if (value.isEmpty() || value.endsWith("\n") || entries.isEmpty()) value else value + "\n"
        return parse(fixed + entries.joinToString("") { it.raw }, defaults)
    }

    private fun rebuild(list: List<Entry>): Document {
        val head = if (list.isNotEmpty() && preamble.isNotEmpty() && !preamble.endsWith("\n")) preamble + "\n" else preamble
        val words = Keywords.fromPreamble(head, defaults)
        return Document(head, list.mapIndexed { i, e ->
            (if (i < list.lastIndex) e.terminated() else e).withKeywords(words)
        }, defaults)
    }

    // Structure edits

    /** Adds [added] as the last children of [parent], or at the end of the file if it is null. */
    fun append(parent: Int?, added: List<Entry>): Document {
        if (added.isEmpty()) return this
        val level = if (parent == null) 1 else entries[parent].level + 1
        val at = if (parent == null) entries.size else subtree(parent).last + 1
        return insert(at, added.relevel(level))
    }

    fun insert(at: Int, added: List<Entry>): Document = splice(at until at, added.map { it.terminated() })

    fun remove(index: Int): Document = splice(subtree(index), emptyList())

    fun subtreeEntries(index: Int): List<Entry> = entries.slice(subtree(index))

    /** Moves an entry past its previous or next sibling. */
    fun move(index: Int, down: Boolean): Document {
        val mine = subtree(index)
        val siblings = siblingsOf(index)
        val position = siblings.indexOf(index)
        val other = siblings.getOrNull(if (down) position + 1 else position - 1) ?: return this
        val theirs = subtree(other)
        val (first, second) = if (down) mine to theirs else theirs to mine
        return splice(first.first..second.last, entries.slice(second) + entries.slice(first))
    }

    /** Moves an entry and its children one level in or out. */
    fun changeLevel(index: Int, by: Int): Document {
        val level = entries[index].level + by
        if (level < 1) return this
        val range = subtree(index)
        return splice(range, entries.slice(range).relevel(level))
    }

    private fun siblingsOf(index: Int): List<Int> =
        entries.indices.filter { parents[it] == parents[index] && entries[it].level == entries[index].level }

    override fun equals(other: Any?): Boolean = other is Document && text == other.text
    override fun hashCode(): Int = text.hashCode()

    companion object {
        fun parse(text: String, defaults: Keywords = Keywords()): Document {
            val lines = text.splitLines()
            val starts = lines.indices.filter { Entry.isHeadline(lines[it]) }
            val preamble = lines.take(starts.firstOrNull() ?: lines.size).joinToString("")
            val words = Keywords.fromPreamble(preamble, defaults)
            val entries = starts.mapIndexed { i, start ->
                Entry.parse(lines.subList(start, starts.getOrElse(i + 1) { lines.size }).joinToString(""), words)
            }
            return Document(preamble, entries, defaults)
        }
    }
}

/** Shifts a subtree so that its first entry has [level]. */
fun List<Entry>.relevel(level: Int): List<Entry> {
    val shift = level - (firstOrNull()?.level ?: return this)
    return if (shift == 0) this else map { it.withLevel(it.level + shift) }
}

/** Changes only the stars and keeps the rest of the line. */
fun Entry.withLevel(level: Int): Entry =
    Entry.parse("*".repeat(level.coerceAtLeast(1)) + raw.drop(this.level), keywords)
