package com.collintfr.orgzly

import java.time.LocalDate
import java.time.LocalDateTime

/** ReOrgz's own property names. Emacs keeps them and ignores them. */
object Props {
    const val REPEAT_UNTIL = "REPEAT_UNTIL"
    const val LAST_REPEAT = "LAST_REPEAT"
}

/** The last day a repeating task may land on. Accepts a date with or without brackets. */
val Entry.repeatUntil: LocalDate?
    get() = property(Props.REPEAT_UNTIL)?.let { value ->
        Timestamp.parse(value)?.date ?: runCatching { LocalDate.parse(value.trim().take(10)) }.getOrNull()
    }

fun Entry.withRepeatUntil(date: LocalDate?): Entry =
    withProperty(Props.REPEAT_UNTIL, date?.let { Timestamp(it, active = false).toString() })

/** Every date in the entry that repeats. */
val Entry.repeats: List<Timestamp>
    get() = (listOfNotNull(scheduled, deadline) + events.map { it.from }).filter { (it.repeater?.value ?: 0) > 0 }

data class StateChange(val entry: Entry, val repeated: Boolean)

/**
 * Changes the state of a task. Finishing a repeating task moves its dates and opens it again,
 * unless the next date is past [repeatUntil]. Follows Emacs' org-todo and org-auto-repeat-task.
 */
fun Entry.changeState(state: String?, now: LocalDateTime): StateChange {
    if (state == this.state) return StateChange(this, false)
    val finishing = keywords.isDone(state) && !isDone
    val stamp = Timestamp(now.toLocalDate(), now.toLocalTime().withSecond(0).withNano(0), active = false)
    if (finishing && repeats.isNotEmpty()) {
        val next = shiftRepeats(now)
        val until = repeatUntil
        // Org takes the first task word when a task repeats, unless the entry names another.
        val reopened = property("REPEAT_TO_STATE")?.takeIf { it in keywords.all } ?: keywords.todo.firstOrNull()
        if (until == null || next.repeats.any { it.date <= until }) {
            val from = if (this.state != null) "\"${this.state}\"" else ""
            val log = "- State %-12s from %-12s %s".format(java.util.Locale.ROOT, "\"$state\"", from, stamp)
            return StateChange(
                next.withHeadline(state = if (this.state == null) null else reopened)
                    .withPlan("CLOSED", null)
                    .withProperty(Props.LAST_REPEAT, stamp.toString())
                    .withLog(log),
                repeated = true,
            )
        }
    }
    val moved = withHeadline(state = state)
    return StateChange(
        when {
            finishing -> moved.withPlan("CLOSED", stamp)
            keywords.isDone(state) -> moved
            else -> moved.withPlan("CLOSED", null)
        }, false,
    )
}

/** Moves every repeating date. A scheduled date that doesn't repeat no longer applies, so it goes. */
private fun Entry.shiftRepeats(now: LocalDateTime): Entry {
    fun String.shiftAll(): String = Timestamp.ACTIVE_PATTERN.replace(this) { m ->
        Timestamp.fromMatch(m)?.takeIf { it.repeater != null }?.afterDone(now)?.toString() ?: m.value
    }
    var result = this
    scheduled?.let { result = result.withPlan("SCHEDULED", if (it.repeater == null) null else it.afterDone(now)) }
    deadline?.let { if (it.repeater != null) result = result.withPlan("DEADLINE", it.afterDone(now)) }
    return result.withHeadline(title = title.shiftAll()).withBody(result.body.shiftAll())
}

private val COUNT_COOKIE = Regex("""\[(\d*/\d*|\d*%)]""")
private val CHECKBOX = Regex("""^(\s*(?:[-+*]|\d+[.)])\s+\[)([ xX-])(].*)$""", RegexOption.DOT_MATCHES_ALL)

private fun String.withCount(done: Int, total: Int): String = COUNT_COOKIE.replace(this) { m ->
    if (m.value.endsWith("%]")) "[${if (total == 0) 100 else done * 100 / total}%]" else "[$done/$total]"
}

/** Ticks or clears the checkbox on [line] of the body, and updates the count in the title. */
fun Entry.toggleCheckbox(line: Int): Entry {
    val lines = body.splitLines()
    val match = lines.getOrNull(line)?.let { CHECKBOX.find(it) } ?: return this
    val (before, mark, after) = match.destructured
    val updated = lines.toMutableList().also { it[line] = before + (if (mark == " ") "X" else " ") + after }
    val boxes = updated.mapNotNull { CHECKBOX.find(it) }.filter { it.groupValues[1].takeWhile(Char::isWhitespace).isEmpty() }
        .ifEmpty { updated.mapNotNull { CHECKBOX.find(it) } }
    val done = boxes.count { it.groupValues[2].equals("x", true) }
    return withBody(updated.joinToString("")).withHeadline(title = title.withCount(done, boxes.size))
}

/** Changes a state and updates the "[1/3]" count in the parent's title. */
fun Document.changeState(index: Int, state: String?, now: LocalDateTime): Document {
    val updated = replace(index, entries[index].changeState(state, now).entry)
    val parent = updated.parentOf(index) ?: return updated
    val title = updated.entries[parent].title
    if (!COUNT_COOKIE.containsMatchIn(title)) return updated
    val tasks = updated.childrenOf(parent).map { updated.entries[it] }.filter { it.state != null }
    return updated.replace(parent, updated.entries[parent].withHeadline(title = title.withCount(tasks.count { it.isDone }, tasks.size)))
}

// Archive

/** Where archived entries go: a file name, and a heading inside it if the setting names one. */
data class ArchiveTarget(val fileName: String, val heading: String?)

fun Document.archiveTarget(index: Int, fileName: String): ArchiveTarget {
    val setting = inheritedProperty(index, "ARCHIVE") ?: setting("ARCHIVE") ?: "%s_archive::"
    val file = setting.substringBefore("::").replace("%s", fileName.substringAfterLast('/')).trim()
    val heading = setting.substringAfter("::", "").replace("%s", fileName).trim().trimStart('*').trim().ifEmpty { null }
    // A target without a folder sits beside the notebook.
    val folder = fileName.substringBeforeLast('/', "")
    return ArchiveTarget(if (file.isEmpty()) fileName else if (folder.isEmpty()) file else "$folder/$file", heading)
}

/** Finds the heading for archived notes. In "* DONE tasks", the first word reads as a state and not as part of the title. */
private fun Document.archiveHeading(heading: String): (Entry) -> Boolean {
    val made = append(null, listOf(Entry.create(1, heading))).entries.last()
    return { it.state == made.state && it.title == made.title }
}

private val ARCHIVE_PROPS =
    listOf("ARCHIVE_TIME", "ARCHIVE_FILE", "ARCHIVE_OLPATH", "ARCHIVE_CATEGORY", "ARCHIVE_TODO", "ARCHIVE_ITAGS")

/** [at] is the new place of the entry, in the file that it moved to. */
data class Archived(val source: Document, val archive: Document, val at: Int)

/** Moves an entry and its children into the archive, and records where they came from. */
fun Document.archive(index: Int, fileName: String, archive: Document?, now: LocalDateTime): Archived {
    val target = archiveTarget(index, fileName)
    val root = entries[index]
    val path = path(index).dropLast(1)
    val inherited = inheritedTags(index).filterNot { it in root.tags }
    val marked = root
        .withProperty("ARCHIVE_TIME", Timestamp(now.toLocalDate(), now.toLocalTime().withSecond(0).withNano(0), active = false).toString().trim('[', ']'))
        .withProperty("ARCHIVE_FILE", fileName)
        .withProperty("ARCHIVE_OLPATH", path.joinToString("/") { it.replace("/", "\\/") }.ifEmpty { null })
        .withProperty("ARCHIVE_CATEGORY", inheritedProperty(index, "CATEGORY") ?: setting("CATEGORY") ?: fileName.substringAfterLast('/').removeSuffix(".org"))
        .withProperty("ARCHIVE_TODO", root.state)
        .withProperty("ARCHIVE_ITAGS", inherited.joinToString(" ").ifEmpty { null })
    val moved = listOf(marked) + subtreeEntries(index).drop(1)
    val sameFile = target.fileName == fileName
    val source = remove(index)
    val base = if (sameFile) source else archive
        ?: Document.parse("#    -*- mode: org -*-\n\n\nArchived entries from file $fileName\n\n\n", defaults)
    var result = base
    val parent = target.heading?.let { heading ->
        base.archiveHeading(heading).let { same -> base.entries.indexOfFirst { it.title == heading || same(it) } }.takeIf { it >= 0 } ?: run {
            result = result.append(null, listOf(Entry.create(1, heading)))
            result.entries.lastIndex
        }
    }
    val at = result.end(parent)
    result = result.append(parent, moved)
    return Archived(if (sameFile) result else source, result, at)
}

/** [archives] holds each archive file that changed. [stayed] counts finished entries with open tasks inside. */
data class Swept(val source: Document, val archives: Map<String, Document>, val moved: Int, val stayed: Int)

/** Moves every finished entry into its archive. One that still holds an open task stays. */
fun Document.sweep(fileName: String, archives: Map<String, Document>, now: LocalDateTime): Swept {
    var source = this
    val changed = LinkedHashMap<String, Document>()
    var moved = 0
    var stayed = 0
    var i = 0
    while (i < source.entries.size) {
        val run = source.subtree(i)
        // An archive can be a heading in this same file, so leave what is already there.
        if (source.entries[i].property("ARCHIVE_TIME") != null) { i = run.last + 1; continue }
        val done = source.entries[i].isDone
        if (!done || run.any { source.entries[it].isOpen }) { if (done) stayed++; i++; continue }
        val (target, heading) = source.archiveTarget(i, fileName)
        // The heading itself can look finished. Moving it would make a new one each time.
        if (target == fileName && heading != null && source.archiveHeading(heading)(source.entries[i])) { i++; continue }
        val result = source.archive(i, fileName, changed[target] ?: archives[target], now)
        source = result.source
        if (target != fileName) changed[target] = result.archive
        moved++
    }
    return Swept(source, changed, moved, stayed)
}

/** Moves an archived entry back under its old parent, or to the end of the notebook. */
fun Document.restore(index: Int, notebook: Document): Archived {
    val root = entries[index]
    val wanted = root.property("ARCHIVE_OLPATH")?.split(Regex("""(?<!\\)/"""))?.map { it.replace("\\/", "/") }
    val parent = wanted?.let { path -> notebook.entries.indices.firstOrNull { notebook.path(it) == path } }
    val clean = ARCHIVE_PROPS.fold(root) { entry, name -> entry.withProperty(name, null) }
    return Archived(
        source = notebook.append(parent, listOf(clean) + subtreeEntries(index).drop(1)),
        archive = remove(index),
        at = notebook.end(parent),
    )
}

/** The notebook file named in an archived entry. */
val Entry.archivedFrom: String? get() = property("ARCHIVE_FILE")
