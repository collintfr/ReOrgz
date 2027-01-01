package com.collintfr.reorgz.data

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import java.nio.charset.Charset
import java.time.LocalDate
import java.time.LocalDateTime

/** What a user can do to notes. Each function makes one change that the user can undo. */
class NoteActions(private val notes: Notes, private val settings: Store<AppSettings>, private val clock: () -> LocalDateTime) {
    private suspend fun at(ref: EntryRef, change: (Found, List<Notebook>) -> Pair<Map<String, Document?>, EntryRef?>): EntryRef? {
        var result: EntryRef? = null
        notes.edit { all ->
            val found = findEntry(all, ref) ?: return@edit emptyMap()
            change(found, all).also { result = it.second }.first
        }
        return result
    }

    private fun Found.with(doc: Document, index: Int = this.index) = mapOf(notebook.name to doc) to Notebook(notebook.name, doc).entryRef(index)

    private fun same(ref: EntryRef) = emptyMap<String, Document?>() to ref

    /** Changes one entry. Returns its reference, which differs if the title changed. */
    suspend fun change(ref: EntryRef, change: (Entry) -> Entry): EntryRef? = at(ref) { f, _ -> f.with(f.notebook.doc.replace(f.index, change(f.entry))) }

    /**
     * Saves the title and text that the user typed. They started from [was]. If another device changed the text since
     * then, the note gets both changes, and both texts if they don't fit together. [onBoth] hears about that.
     */
    suspend fun rewrite(ref: EntryRef, was: Pair<String, String>, title: String, text: String, onBoth: () -> Unit): EntryRef? = change(ref) { now ->
        val joined = merge(was.second, text, now.text)
        val both = joined.conflicts.isNotEmpty()
        if (both) onBoth()
        (if (title == was.first) now else now.withTitle(title)).withText(if (both) text.trimEnd() + "\n\n" + now.text else joined.text)
    }

    /** Sets a notebook's color and icon. Null takes one away. */
    suspend fun setLook(name: String, color: String?, icon: String?) = notes.edit(name) { it.doc.withSetting(ORG.color, color).withSetting(ORG.icon, icon) }

    suspend fun setState(ref: EntryRef, state: String?, at: LocalDateTime = clock()): EntryRef? = at(ref) { f, _ -> f.with(f.notebook.doc.changeState(f.index, state, at)) }

    suspend fun finish(ref: EntryRef, at: LocalDateTime = clock()): EntryRef? = at(ref) { f, _ ->
        if (f.entry.isDone) same(ref) else f.with(f.notebook.doc.changeState(f.index, f.entry.keywords.done.first(), at))
    }

    /** Goes between open and done. */
    suspend fun toggle(ref: EntryRef): EntryRef? = at(ref) { f, _ ->
        val k = f.entry.keywords
        f.with(f.notebook.doc.changeState(f.index, if (f.entry.isDone) k.todo.first() else k.done.first(), clock()))
    }

    /** Reads a notebook with another encoding and saves it as UTF-8. */
    suspend fun convert(name: String, from: Charset) = notes.convert(name, from)

    suspend fun setTags(ref: EntryRef, tags: List<String>): EntryRef? {
        var added = emptyList<String>()
        val result = change(ref) { e -> added = tags - e.tags.toSet(); e.withTags(tags) }
        useTags(added)
        return result
    }

    fun useTags(tags: List<String>) { settings.update { s -> s.copy(recentTags = tags.fold(s.recentTags, ::useTag)) } }

    /** Moves a date by the number of days between [from] and [to]. */
    suspend fun reschedule(ref: EntryRef, kind: DateKind, from: LocalDate, to: LocalDate) = change(ref) { e ->
        val days = to.toEpochDay() - from.toEpochDay()
        fun Timestamp.moved() = copy(date = date.plusDays(days))
        when (kind) {
            DateKind.SCHEDULED -> e.scheduled?.let { e.withPlan(Plan.SCHEDULED, it.moved()) } ?: e
            DateKind.DEADLINE -> e.deadline?.let { e.withPlan(Plan.DEADLINE, it.moved()) } ?: e
            DateKind.EVENT -> {
                val old = e.events.firstOrNull { from >= it.from.date && from <= (it.to ?: it.from).date }
                if (old == null) e else {
                    val texts = listOfNotNull(old.from, old.to).map { it.toString() to it.moved().toString() }
                    fun String.swap() = Regex(texts.joinToString("|") { Regex.escape(it.first) }).replace(this) { m -> texts.first { it.first == m.value }.second }
                    e.withTitle(e.title.swap()).let { it.withBody(it.body.swap()) }
                }
            }
        }
    }

    /** Gives a note this day: in place of the date that it has, or as the day when it starts. */
    suspend fun planFor(ref: EntryRef, day: LocalDate) = change(ref) { e ->
        val (plan, old) = e.scheduled?.let { Plan.SCHEDULED to it } ?: e.deadline?.let { Plan.DEADLINE to it } ?: (Plan.SCHEDULED to null)
        e.withPlan(plan, old?.copy(date = day) ?: Timestamp(day, null, null, true, null, null))
    }

    suspend fun moveToTomorrow(ref: EntryRef) = change(ref) { e ->
        val tomorrow = clock().toLocalDate().plusDays(1)
        var next = e
        e.scheduled?.takeIf { it.date < tomorrow }?.let { next = next.withPlan(Plan.SCHEDULED, it.copy(date = tomorrow)) }
        e.deadline?.takeIf { it.date < tomorrow }?.let { next = next.withPlan(Plan.DEADLINE, it.copy(date = tomorrow)) }
        next
    }

    suspend fun archive(ref: EntryRef) { at(ref) { f, all ->
        val target = f.notebook.doc.archiveFile(f.index, f.notebook.name)
        val done = f.notebook.doc.archive(f.index, f.notebook.name, all.named(target)?.doc, clock())
        mapOf(target to done.archive, f.notebook.name to done.source) to null
    } }

    /** Archives every finished task in a notebook, except those that hold open tasks. Returns how many moved and how many stayed. */
    suspend fun sweep(name: String): Pair<Int, Int> {
        var result = 0 to 0
        notes.edit { all ->
            val home = all.named(name) ?: return@edit emptyMap()
            val done = home.doc.sweep(name, all.associate { it.name to it.doc }, clock())
            result = done.moved to done.stayed
            if (done.moved == 0) emptyMap() else done.archives + (name to done.source)
        }
        return result
    }

    /** Moves an entry back to the notebook it came from. */
    suspend fun restore(ref: EntryRef) { at(ref) { f, all ->
        val from = f.entry.archivedFrom?.replace('\\', '/')
        val usual = f.notebook.name.removeSuffix(ORG.archiveEnding)
        val home = all.named(from) ?: all.firstOrNull { it.name.substringAfterLast('/') == from?.substringAfterLast('/') } ?: all.named(usual)
        val name = home?.name ?: usual
        val done = f.notebook.doc.restore(f.index, home?.doc ?: Document.parse(""))
        mapOf(name to done.source, f.notebook.name to done.archive) to null
    } }

    suspend fun move(ref: EntryRef, to: String, parent: EntryRef?): EntryRef? = at(ref) { f, all ->
        val left = Notebook(f.notebook.name, f.notebook.doc.remove(f.index))
        if (parent != null && findEntry(all, parent)?.let { it.notebook.name == f.notebook.name && it.index in f.index until f.notebook.doc.endOf(f.index) } != false) return@at same(ref)
        val target = if (to == left.name) left else all.first { it.name == to }
        val under = parent?.let { target.find(it) ?: return@at same(ref) }
        val doc = target.doc.appendFrom(under, f.notebook.doc, f.index)
        val index = under?.let { target.doc.endOf(it) } ?: target.doc.size()
        mapOf(left.name to left.doc, target.name to doc) to Notebook(target.name, doc).entryRef(index)
    }

    suspend fun delete(ref: EntryRef) { at(ref) { f, _ -> mapOf(f.notebook.name to f.notebook.doc.remove(f.index)) to null } }

    /** Moves several notes together. Returns the new reference of every note in the notebook, or null if nothing moved. */
    suspend fun arrange(name: String, refs: Collection<EntryRef>, way: Way): Map<EntryRef, EntryRef>? {
        var result: Map<EntryRef, EntryRef>? = null
        notes.edit(name) { n ->
            val done = n.doc.arrange(refs.mapNotNull { n.find(it) }, way)
            if (done.doc == n.doc) null else done.doc.also { doc ->
                val next = Notebook(name, doc)
                val old = n.refs()
                result = done.order.map(old::get).zip(next.refs()).toMap()
            }
        }
        return result
    }

    /** Archives or deletes several notes in one step. Returns how many. */
    suspend fun clear(name: String, refs: Collection<EntryRef>, deletes: Boolean): Int {
        var count = 0
        notes.edit { all ->
            val home = all.named(name) ?: return@edit emptyMap()
            val changed = LinkedHashMap<String, Document?>()
            var doc = home.doc
            var gone = 0
            for (i in home.doc.tops(refs.mapNotNull { home.find(it) })) {
                val at = i - gone
                gone += doc.endOf(at) - at
                count++
                if (deletes) doc = doc.remove(at) else {
                    val target = doc.archiveFile(at, name)
                    val done = doc.archive(at, name, changed[target] ?: all.named(target)?.doc, clock())
                    changed[target] = done.archive
                    doc = done.source
                }
            }
            if (count == 0) emptyMap() else changed + (name to doc)
        }
        return count
    }

    /** Turns an alarm on or off, and keeps its settings. */
    suspend fun turnAlarm(ref: EntryRef, on: Boolean) = change(ref) { it.withProperty(ORG.alarmOff, if (on) null else "t") }

    suspend fun skipRing(ref: EntryRef, at: LocalDateTime) = change(ref) { skipRing(it, at, clock()) }

    /** Brings back the rings that the user skipped. */
    suspend fun ringAgain(ref: EntryRef) = change(ref) { it.withProperty(ORG.alarmSkip, null) }

    /** Adds an entry and returns its reference. Creates the notebook if it doesn't exist. */
    suspend fun add(notebook: String, parent: EntryRef?, make: (Keywords) -> Entry): EntryRef? {
        var result: EntryRef? = null
        notes.edit { all ->
            val home = all.named(notebook) ?: Notebook(notebook, Document.parse(""))
            val under = parent?.let { home.find(it) }
            val doc = home.doc.append(under, make(home.doc.keywords()))
            result = Notebook(notebook, doc).entryRef(under?.let { home.doc.endOf(it) } ?: home.doc.size())
            mapOf(notebook to doc)
        }
        return result
    }

    /** Replaces an entry and everything under it with [text]. Returns false if the text has no heading or the entry is gone. */
    suspend fun replaceText(ref: EntryRef, before: String, text: String): Boolean = notes.edit { all ->
        val f = findEntry(all, ref) ?: return@edit emptyMap()
        val doc = f.notebook.doc
        val next = if (doc.subtreeText(f.index) == before) doc.replaceSubtree(f.index, text) else null
        if (next == null) emptyMap() else mapOf(f.notebook.name to next)
    }

    suspend fun createNotebook(title: String): String? {
        val name = newFileName(title) ?: return null
        val made = notes.edit { all -> if (all.any { it.name.equals(name, true) }) emptyMap() else mapOf(name to Document.parse("#+TITLE: ${title.trim()}\n\n")) }
        return name.takeIf { made }
    }

    suspend fun deleteNotebook(name: String) { notes.edit { mapOf(name to null) } }

    suspend fun renameNotebook(name: String, title: String): String? {
        val next = newFileName(title)?.let { if ('/' in name) name.substringBeforeLast('/') + "/" + it else it } ?: return null
        val ok = notes.edit { all ->
            val old = all.named(name)
            if (old == null || all.any { it.name.equals(next, true) }) return@edit emptyMap()
            val archive = all.named(name + ORG.archiveEnding)
            buildMap {
                put(next, old.doc); put(name, null)
                if (archive != null) { put(next + ORG.archiveEnding, archive.doc); put(archive.name, null) }
            }
        }
        return next.takeIf { ok }
    }
}
