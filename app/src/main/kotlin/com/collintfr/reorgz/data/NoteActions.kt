package com.collintfr.reorgz.data

import com.collintfr.reorgz.core.AppTags
import com.collintfr.orgzly.Way
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.archive
import com.collintfr.orgzly.archiveTarget
import com.collintfr.orgzly.archivedFrom
import com.collintfr.orgzly.changeState
import com.collintfr.orgzly.restore
import com.collintfr.orgzly.sweep
import com.collintfr.reorgz.core.DateKind
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Found
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.Recent
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import java.time.LocalDate
import java.time.LocalDateTime

/** What a user can do to notes. Each function makes one change that the user can undo. */
class NoteActions(private val notes: Notes, private val settings: Store<AppSettings>, private val clock: () -> LocalDateTime) {
    private suspend fun at(ref: EntryRef, change: (Found, List<Notebook>) -> Pair<Map<String, Document?>, EntryRef?>): EntryRef? {
        var result: EntryRef? = null
        notes.edit { all ->
            val found = all.find(ref) ?: return@edit emptyMap()
            change(found, all).also { result = it.second }.first
        }
        return result
    }

    private fun Found.with(doc: Document, index: Int = this.index) = mapOf(notebook.name to doc) to Notebook(notebook.name, doc).ref(index)

    /** Changes one entry. Returns its reference, which differs if the title changed. */
    suspend fun change(ref: EntryRef, change: (Entry) -> Entry): EntryRef? = at(ref) { f, _ -> f.with(f.notebook.doc.replace(f.index, change(f.entry))) }

    /** Sets a notebook's color and icon. Null takes one away. */
    suspend fun setLook(name: String, color: String?, icon: String?) = notes.edit(name) { it.doc.withSetting(Notebook.COLOR, color).withSetting(Notebook.ICON, icon) }

    suspend fun setState(ref: EntryRef, state: String?, at: LocalDateTime = clock()): EntryRef? = at(ref) { f, _ -> f.with(f.notebook.doc.changeState(f.index, state, at)) }

    suspend fun finish(ref: EntryRef, at: LocalDateTime = clock()): EntryRef? = at(ref) { f, _ ->
        if (f.entry.isDone) emptyMap<String, Document?>() to ref else f.with(f.notebook.doc.changeState(f.index, f.entry.keywords.done.first(), at))
    }

    /** Goes between open and done. */
    suspend fun toggle(ref: EntryRef): EntryRef? = at(ref) { f, _ ->
        val k = f.entry.keywords
        f.with(f.notebook.doc.changeState(f.index, if (f.entry.isDone) k.todo.first() else k.done.first(), clock()))
    }

    /** Reads a notebook with another encoding and saves it as UTF-8. */
    suspend fun convert(name: String, from: java.nio.charset.Charset) = notes.convert(name, from)

    suspend fun setTags(ref: EntryRef, tags: List<String>): EntryRef? {
        var added = emptyList<String>()
        val result = change(ref) { e -> added = tags - e.tags.toSet(); e.withHeadline(tags = tags) }
        useTags(added)
        return result
    }

    fun useTags(tags: List<String>) { settings.update { s -> s.copy(recentTags = tags.fold(s.recentTags, Recent::use)) } }

    /** Moves a date by the number of days between [from] and [to]. */
    suspend fun reschedule(ref: EntryRef, kind: DateKind, from: LocalDate, to: LocalDate) = change(ref) { e ->
        val days = to.toEpochDay() - from.toEpochDay()
        fun Timestamp.moved() = copy(date = date.plusDays(days))
        when (kind) {
            DateKind.SCHEDULED -> e.scheduled?.let { e.withPlan("SCHEDULED", it.moved()) } ?: e
            DateKind.DEADLINE -> e.deadline?.let { e.withPlan("DEADLINE", it.moved()) } ?: e
            DateKind.EVENT -> {
                val old = e.events.firstOrNull { from in it }
                if (old == null) e else {
                    val texts = listOfNotNull(old.from, old.to).map { it.toString() to it.moved().toString() }
                    fun String.swap() = Regex(texts.joinToString("|") { Regex.escape(it.first) }).replace(this) { m -> texts.first { it.first == m.value }.second }
                    e.withHeadline(title = e.title.swap()).let { it.withBody(it.body.swap()) }
                }
            }
        }
    }

    suspend fun moveToTomorrow(ref: EntryRef) = change(ref) { e ->
        val tomorrow = clock().toLocalDate().plusDays(1)
        var next = e
        e.scheduled?.takeIf { it.date < tomorrow }?.let { next = next.withPlan("SCHEDULED", it.copy(date = tomorrow)) }
        e.deadline?.takeIf { it.date < tomorrow }?.let { next = next.withPlan("DEADLINE", it.copy(date = tomorrow)) }
        next
    }

    suspend fun archive(ref: EntryRef) { at(ref) { f, all ->
        val target = f.notebook.doc.archiveTarget(f.index, f.notebook.name).fileName
        val done = f.notebook.doc.archive(f.index, f.notebook.name, all.firstOrNull { it.name == target }?.doc, clock())
        mapOf(target to done.archive, f.notebook.name to done.source) to null
    } }

    /** Archives every finished task in a notebook, except those that hold open tasks. Returns how many moved and how many stayed. */
    suspend fun sweep(name: String): Pair<Int, Int> {
        var result = 0 to 0
        notes.edit { all ->
            val home = all.firstOrNull { it.name == name } ?: return@edit emptyMap()
            val done = home.doc.sweep(name, all.associate { it.name to it.doc }, clock())
            result = done.moved to done.stayed
            if (done.moved == 0) emptyMap() else done.archives + (name to done.source)
        }
        return result
    }

    /** Moves an entry back to the notebook it came from. */
    suspend fun restore(ref: EntryRef) { at(ref) { f, all ->
        val from = f.entry.archivedFrom?.replace('\\', '/')
        val home = all.firstOrNull { it.name == from } ?: all.firstOrNull { it.name.substringAfterLast('/') == from?.substringAfterLast('/') }
            ?: all.firstOrNull { it.name == f.notebook.name.removeSuffix(Notebook.ARCHIVE_ENDING) }
        val name = home?.name ?: f.notebook.name.removeSuffix(Notebook.ARCHIVE_ENDING)
        val done = f.notebook.doc.restore(f.index, home?.doc ?: Document.parse(""))
        mapOf(name to done.source, f.notebook.name to done.archive) to null
    } }

    suspend fun move(ref: EntryRef, to: String, parent: EntryRef?): EntryRef? = at(ref) { f, all ->
        val moved = f.notebook.doc.subtreeEntries(f.index)
        val left = Notebook(f.notebook.name, f.notebook.doc.remove(f.index))
        if (parent != null && all.find(parent)?.let { it.notebook.name == f.notebook.name && it.index in f.notebook.doc.subtree(f.index) } != false) return@at emptyMap<String, Document?>() to ref
        val target = if (to == left.name) left else all.first { it.name == to }
        val under = parent?.let { target.find(it) ?: return@at emptyMap<String, Document?>() to ref }
        val doc = target.doc.append(under, moved)
        val index = if (under == null) doc.entries.size - moved.size else target.doc.subtree(under).last + 1
        mapOf(left.name to left.doc, target.name to doc) to Notebook(target.name, doc).ref(index)
    }

    suspend fun delete(ref: EntryRef) { at(ref) { f, _ -> mapOf(f.notebook.name to f.notebook.doc.remove(f.index)) to null } }

    /** Moves several notes together. Returns the new reference of every note in the notebook, or null if nothing moved. */
    suspend fun arrange(name: String, refs: Collection<EntryRef>, way: Way): Map<EntryRef, EntryRef>? {
        var result: Map<EntryRef, EntryRef>? = null
        notes.edit(name) { n ->
            val done = n.doc.arrange(refs.mapNotNull { n.find(it) }, way)
            if (done.doc == n.doc) null else done.doc.also { doc ->
                val next = Notebook(name, doc)
                result = done.order.indices.associate { n.ref(done.order[it]) to next.ref(it) }
            }
        }
        return result
    }

    /** Archives or deletes several notes in one step. Returns how many. */
    suspend fun clear(name: String, refs: Collection<EntryRef>, deletes: Boolean): Int {
        var count = 0
        notes.edit { all ->
            val home = all.firstOrNull { it.name == name } ?: return@edit emptyMap()
            val changed = LinkedHashMap<String, Document?>()
            var doc = home.doc
            var gone = 0
            for (i in home.doc.tops(refs.mapNotNull { home.find(it) })) {
                val at = i - gone
                gone += doc.subtree(at).count()
                count++
                if (deletes) doc = doc.remove(at) else {
                    val target = doc.archiveTarget(at, name).fileName
                    val done = doc.archive(at, name, changed[target] ?: all.firstOrNull { it.name == target }?.doc, clock())
                    changed[target] = done.archive
                    doc = done.source
                }
            }
            if (count == 0) emptyMap() else changed + (name to doc)
        }
        return count
    }

    /** Turns an alarm on or off, and keeps its settings. */
    suspend fun turnAlarm(ref: EntryRef, on: Boolean) = change(ref) { it.withProperty(AppTags.ALARM_OFF, if (on) null else "t") }

    /** Adds an entry and returns its reference. Creates the notebook if it doesn't exist. */
    suspend fun add(notebook: String, parent: EntryRef?, make: (com.collintfr.orgzly.Keywords) -> Entry): EntryRef? {
        var result: EntryRef? = null
        notes.edit { all ->
            val home = all.firstOrNull { it.name == notebook } ?: Notebook(notebook, Document.parse(""))
            val under = parent?.let { home.find(it) }
            val doc = home.doc.append(under, listOf(make(home.doc.keywords)))
            result = Notebook(notebook, doc).ref(if (under == null) doc.entries.size - 1 else home.doc.subtree(under).last + 1)
            mapOf(notebook to doc)
        }
        return result
    }

    /** Replaces an entry and everything under it with [text]. Returns false if the text has no heading or the entry is gone. */
    suspend fun replaceText(ref: EntryRef, before: String, text: String): Boolean = notes.edit { all ->
        val f = all.find(ref) ?: return@edit emptyMap()
        val doc = f.notebook.doc
        val added = Document.parse(text, doc.keywords)
        val current = doc.subtreeEntries(f.index).joinToString("") { it.raw }
        if (added.entries.isEmpty() || added.preamble.isNotBlank() || current != before) emptyMap()
        else mapOf(f.notebook.name to doc.splice(doc.subtree(f.index), added.entries.map { it.terminated() }))
    }

    suspend fun createNotebook(title: String): String? {
        val name = fileName(title) ?: return null
        val made = notes.edit { all -> if (all.any { it.name.equals(name, true) }) emptyMap() else mapOf(name to Document.parse("#+TITLE: ${title.trim()}\n\n")) }
        return name.takeIf { made }
    }

    suspend fun deleteNotebook(name: String) { notes.edit { mapOf(name to null) } }

    suspend fun renameNotebook(name: String, title: String): String? {
        val next = fileName(title)?.let { if ('/' in name) name.substringBeforeLast('/') + "/" + it else it } ?: return null
        val ok = notes.edit { all ->
            val old = all.firstOrNull { it.name == name }
            if (old == null || all.any { it.name.equals(next, true) }) return@edit emptyMap()
            val archive = all.firstOrNull { it.name == name + Notebook.ARCHIVE_ENDING }
            buildMap {
                put(next, old.doc); put(name, null)
                if (archive != null) { put(next + Notebook.ARCHIVE_ENDING, archive.doc); put(archive.name, null) }
            }
        }
        return next.takeIf { ok }
    }

    companion object {
        fun fileName(title: String): String? = title.trim().removeSuffix(".org").replace(Regex("""[/\\:*?"<>|\u0000-\u001f]+"""), "-").trim('.', ' ', '-')
            .takeIf { it.isNotEmpty() }?.let { "$it.org" }?.takeIf { Notes.safe(it) }
    }
}
