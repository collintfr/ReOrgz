package com.collintfr.reorgz.core.thoughty

import com.collintfr.orgzly.Entry
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Found
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import kotlinx.serialization.Serializable

/**
 * An id that Thoughty knows, and the note it stands for. [head] and [rest] are short prints of the
 * note's heading and of everything under it. They find the note again after it moves.
 */
@Serializable
data class KnownId(val id: String, val ref: EntryRef, val head: Int = 0, val rest: Int = 0)

/** Says where entries went after a change: the run [from] left its notebook and now starts at [at] in [to]. */
data class Shift(val source: String, val from: IntRange, val to: String?, val at: Int = 0) {
    private val size: Int get() = if (from.isEmpty()) 0 else from.last - from.first + 1

    /** The new place of an entry, or null if it is gone. [added] entries came in from outside. */
    fun place(notebook: String, index: Int, added: Int = 0): Pair<String, Int>? {
        if (notebook == source && index in from) return to?.let { it to at + (index - from.first) }
        val left = if (notebook == source && size > 0 && index > from.last) index - size else index
        return notebook to if (notebook == to && left >= at) left + size + added else left
    }
}

object Ids {
    // The stars and spaces before tags change when a note moves, so leave them out.
    private fun head(e: Entry) = listOf(e.state, e.priority, e.title, e.tags).hashCode()
    private fun rest(e: Entry) = (e.planning + e.drawer + e.text).hashCode()
    private fun Entry.hasText() = (planning + drawer + text).isNotBlank()

    fun known(id: String, found: Found) = KnownId(id, found.notebook.ref(found.index), head(found.entry), rest(found.entry))

    /** Points each id at its note again, after any app changed the notes. */
    fun refresh(ids: List<KnownId>, notebooks: List<Notebook>): List<KnownId> {
        if (ids.isEmpty()) return ids
        val places = notebooks.flatMap { n -> n.doc.entries.indices.map { i -> n.ref(i) to Found(n, i) } }
        val byRef = places.toMap()
        val result = HashMap<String, KnownId>()
        val taken = HashSet<EntryRef>()
        fun use(k: KnownId, ref: EntryRef, f: Found) { taken += ref; result[k.id] = KnownId(k.id, ref, head(f.entry), rest(f.entry)) }
        fun left() = ids.filter { it.id !in result }

        for (k in ids) byRef[k.ref]?.let { f -> if (head(f.entry) == k.head && rest(f.entry) == k.rest) use(k, k.ref, f) }
        if (left().isEmpty()) return ids
        // Only one note has this path, so it is the same note with a change inside it. If its text
        // belongs to another id, then that note took this place.
        for (k in left()) byRef[k.ref]?.let { f ->
            val other = left().any { it.id != k.id && head(f.entry) == it.head && rest(f.entry) == it.rest }
            if (k.ref !in taken && !other && k.ref.copy == 0 && k.ref.copy(copy = 1) !in byRef) use(k, k.ref, f)
        }

        fun search(test: (KnownId, EntryRef, Entry) -> Boolean, onlyOne: Boolean) {
            for (k in left()) {
                val hits = places.filter { (ref, f) -> ref !in taken && test(k, ref, f.entry) }
                val best = hits.firstOrNull { it.first.notebook == k.ref.notebook } ?: hits.firstOrNull() ?: continue
                if (!onlyOne || hits.size == 1) use(k, best.first, best.second)
            }
        }
        search({ k, _, e -> head(e) == k.head && rest(e) == k.rest }, onlyOne = false)
        search({ k, ref, _ -> ref == k.ref }, onlyOne = false)
        // The same text under another title is a renamed note.
        search({ k, _, e -> e.hasText() && rest(e) == k.rest }, onlyOne = true)
        return ids.map { result[it.id] ?: it }
    }

    /** Follows notes through a change that Thoughty made, where the new place of each note is certain. */
    fun follow(ref: EntryRef, before: List<Notebook>, after: List<Notebook>, shift: Shift, added: Int): EntryRef? {
        val old = before.find(ref) ?: return null
        val (name, index) = shift.place(ref.notebook, old.index, added) ?: return null
        val n = after.firstOrNull { it.name == name } ?: return null
        return if (index in n.doc.entries.indices) n.ref(index) else null
    }
}

/** Gives out ids for one tool call and looks them up. [known] holds the old ids and the new ones. */
class IdBook(ids: List<KnownId>, private val notebooks: List<Notebook>) {
    private val all = LinkedHashMap<String, KnownId>().apply { ids.forEach { put(it.id, it) } }
    private val byRef = HashMap<EntryRef, String>().apply { ids.forEach { put(it.ref, it.id) } }
    val known: List<KnownId> get() = all.values.toList()

    fun of(n: Notebook, index: Int): String {
        val ref = n.ref(index)
        byRef[ref]?.let { return it }
        // A note that moved here can already use this id, so try the next one.
        val id = generateSequence(0) { it + 1 }.map { i -> if (i == 0) ref.handle else ref.copy(copy = ref.copy + 1000 * i).handle }.first { it !in all }
        all[id] = Ids.known(id, Found(n, index))
        byRef[ref] = id
        return id
    }

    fun of(ref: EntryRef): String = notebooks.find(ref)?.let { of(it.notebook, it.index) } ?: ref.handle

    fun find(id: String): Found? = all[id]?.let { return notebooks.find(it.ref) } ?: notebooks.find(id)
}
