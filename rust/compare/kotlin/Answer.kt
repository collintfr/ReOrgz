import com.collintfr.orgzly.*
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime

// Answers each case with the Kotlin library. compare/src/answer.rs does the same with the Rust one,
// so keep the two files in step. Rules.kt does this for :core. A line that starts with "!" means that Kotlin threw an error.

private const val ITEM = '\u0001'
private const val PART = '\u0002'

fun String?.show() = if (this == null) "~" else "=$this"
fun String.read(): String? = if (this == "~") null else drop(1)
fun List<String>.show() = joinToString("$PART")
fun String.list(): List<String> = if (isEmpty()) emptyList() else split(PART)
fun String.keywords() = split(ITEM).let { Keywords(it[0].list(), it[1].list()) }
fun String.moment(): LocalDateTime = split(' ').let { LocalDate.ofEpochDay(it[0].toLong()).atStartOfDay().plusSeconds(it[1].toLong()) }
fun IntRange.show() = "$first..${last + 1}"

class Answer {
    val lines = mutableListOf<String>()
    fun add(name: String, value: () -> Any?) {
        lines += try { "$name: ${value()}" } catch (e: Throwable) { "!${e.javaClass.simpleName} $name" }
    }
}

fun parts(d: Document) = d.preamble + ITEM + d.entries.joinToString("$ITEM") { listOf(it.headline, it.planning, it.drawer, it.body).show() }

fun Answer.document(d: Document) {
    add("parts") { parts(d) }
    add("text") { d.text }
    add("words") { d.keywords.todo.show() + ITEM + d.keywords.done.show() }
    add("title") { d.title.show() }
    add("file tags") { d.fileTags.show() }
    d.entries.forEachIndexed { i, e ->
        add("heading $i") { listOf("${e.level}", e.state.show(), e.priority?.toString().show(), e.title, e.tags.show()).joinToString("$ITEM") }
        add("flags $i") { listOf(e.isDone, e.isOpen, e.isArchived) }
        add("dates $i") { listOf(e.scheduled, e.deadline, e.closed).map { it?.toString().show() } }
        add("properties $i") { e.properties.joinToString("$ITEM") { "${it.name}$PART${it.value}" } }
        add("events $i") { e.events.map { "${it.from}--${it.to}" } }
        add("text $i") { e.text }
        add("until $i") { e.repeatUntil?.toString().show() }
        add("repeats $i") { e.repeats }
        add("place $i") { "${d.parentOf(i)} ${d.ancestorsOf(i)} ${d.subtree(i).show()} ${d.childrenOf(i)}" }
        add("all tags $i") { d.allTags(i).show() + ITEM + d.inheritedTags(i).show() }
        add("path $i") { d.path(i).show() }
        add("inherited $i") { d.inheritedProperty(i, "Effort").show() }
    }
}

fun Answer.edit(a: List<String>) {
    val now = a[2].moment()
    var doc = Document.parse(a[1], a[0].keywords())
    var other = Document.parse("", a[0].keywords())
    for (step in a.drop(3)) {
        val c = step.split(ITEM)
        val size = doc.entries.size
        val i = if (size == 0) 0 else c[1].toInt() % size
        fun entry(change: (Entry) -> Entry) { doc = doc.replace(i, change(doc.entries[i])) }
        fun created() = Entry.create(c[2].toInt(), c[3], c[4].read(), c[5].read()?.single(), c[6].list(), c[7])
        try {
            when (c[0]) {
                "setting" -> doc = doc.withSetting(c[2], c[3].read())
                "preamble" -> doc = doc.withPreamble(c[2])
                "append" -> doc = doc.append(if (size == 0 || c[1].toInt() % 3 == 0) null else i, listOf(created()))
                else -> if (size > 0) when (c[0]) {
                    "heading" -> entry { it.withHeadline(c[2].toInt(), c[4].read(), c[5].read()?.single(), c[3], c[6].list()) }
                    "plan" -> entry { it.withPlan(c[2], c[3].read()?.let(Timestamp::parse)) }
                    "property" -> entry { it.withProperty(c[2], c[3].read()) }
                    "text" -> entry { it.withText(c[2]) }
                    "body" -> entry { it.withBody(c[2]) }
                    "log" -> entry { it.withLog(c[2]) }
                    "level" -> entry { it.withLevel(c[2].toInt()) }
                    "until" -> entry { it.withRepeatUntil(c[2].read()?.let { d -> LocalDate.ofEpochDay(d.toLong()) }) }
                    "toggle" -> entry { it.toggleCheckbox(c[2].toInt()) }
                    "change" -> entry { it.changeState(c[2].read(), now).also { r -> lines += "repeated: ${r.repeated}" }.entry }
                    "state" -> doc = doc.changeState(i, c[2].read(), now)
                    "insert" -> doc = doc.insert(i, listOf(created()))
                    "remove" -> doc = doc.remove(i)
                    "arrange" -> doc = doc.arrange(c[3].list().map { it.toInt() % size }, Way.entries[c[2].toInt()]).also { lines += "order: ${it.order}" }.doc
                    "archive" -> {
                        val t = doc.archiveTarget(i, c[2])
                        lines += "target: ${t.fileName}$ITEM${t.heading.show()}"
                        doc.archive(i, c[2], if (c[3] == "new") null else other, now).let { lines += "at: ${it.at}"; doc = it.source; other = it.archive }
                    }
                    "sweep" -> doc.sweep(c[2], mapOf(c[3] to other), now).let {
                        lines += "swept: ${it.moved} ${it.stayed}"
                        it.archives.toSortedMap().forEach { (k, v) -> lines += "file: $k$ITEM${parts(v)}" }
                        doc = it.source
                    }
                    "restore" -> if (other.entries.isNotEmpty()) other.restore(c[1].toInt() % other.entries.size, doc).let { lines += "at: ${it.at}"; doc = it.source; other = it.archive }
                    else -> error("Unknown step ${c[0]}")
                }
            }
        } catch (e: Throwable) {
            lines += "!!${e.javaClass.simpleName} ${c[0]}"
            return
        }
        lines += "${c[0]}: ${parts(doc)}"
        lines += "other: ${parts(other)}"
    }
    document(doc)
}

fun Answer.time(a: List<String>) {
    val now = a[1].moment()
    val t = Timestamp.parse(a[0])
    lines += "parsed: $t"
    add("ranges") { TimeRange.findActive(a[0]).map { "${it.from}--${it.to} ${now.toLocalDate() in it}" } }
    t ?: return
    add("start") { "${t.start.toLocalDate().toEpochDay()} ${t.start.toLocalTime().toNanoOfDay()}" }
    for (n in listOf(0L, 1L, 2L, 7L, 100L)) add("shift $n") { t.shift(n) }
    add("done") { t.afterDone(now) }
    add("done twice") { t.afterDone(now).afterDone(now) }
    add("next") { t.nextAfter(now) }
    for (n in listOf(0L, 14L, 400L)) add("warning $n") { t.warningDate(n) }
}

fun show(c: Query.Condition?): String = when (c) {
    null -> "all"
    is Query.And -> "and(${c.parts.joinToString("$ITEM", transform = ::show)})"
    is Query.Or -> "or(${c.parts.joinToString("$ITEM", transform = ::show)})"
    is Query.Not -> "not(${show(c.part)})"
    is Query.Text -> "text(${c.text})"
    is Query.Notebook -> "notebook(${c.name})"
    is Query.State -> "state(${c.state})"
    is Query.StateType -> "type(${c.type})"
    is Query.Priority -> "priority(${c.priority})"
    is Query.Tag -> "tag(${c.tag} ${c.own})"
    is Query.Date -> "date(${c.field.name.lowercase()} ${c.relation.word} ${c.days} ${c.unit.letter})"
}

fun Answer.query(a: List<String>) {
    val q = Query.parse(a[0])
    val today = LocalDate.ofEpochDay(a[1].toLong())
    lines += "query: ${show(q.condition)} ${q.order.map { "${it.by.name.lowercase()} ${it.descending}" }} ${q.agendaDays}"
    val targets = a.drop(2).chunked(2).flatMap { (name, text) ->
        val doc = Document.parse(text)
        doc.entries.indices.map { Query.Target(doc, it, name, today) }
    }
    add("found") { targets.filter { q.matches(it.doc, it.index, it.notebook, today) }.map { "${it.notebook} ${it.index}" } }
    add("sorted") { targets.sortedWith(q.comparator()).map { "${it.notebook} ${it.index}" } }
}

fun Answer.merge(a: List<String>) {
    val choices = LinkedHashMap<String, Keep>()
    repeat(3) { round ->
        val r = try {
            Merger.merge(a[1].read(), a[2], a[3], choices, a[0].keywords())
        } catch (e: Throwable) {
            lines += "!!${e.javaClass.simpleName} merge"
            return
        }
        lines += "merged: ${r.text}"
        r.conflicts.forEachIndexed { i, c ->
            lines += "conflict: " + listOf(c.id, c.path.show(), c.part.name, c.mine, c.theirs).joinToString("$ITEM")
            Keep.entries.getOrNull(a[4][(i + round) % a[4].length] - '0')?.let { choices[c.id] = it }
        }
    }
}

fun Answer.editor(a: List<String>) {
    val words = a[1].keywords()
    add("spans") { Highlighter.spans(a[0], words).map { "${it.range.show()} ${it.style.name.lowercase()}" } }
    add("problems") { Checker.check(a[0], words).map { "${it.line} ${it.problem.name.lowercase()}" } }
    val known = Vocabulary(words, a[2].list(), a[3].list(), a[4].list(), LocalDate.ofEpochDay(a[5].toLong()))
    for (cursor in a.drop(6)) add("suggest $cursor") {
        Completer.suggest(a[0], cursor.toInt(), known).joinToString("$ITEM") { listOf(it.label, it.text, it.replace.show()).show() }
    }
}

fun pair(a: String, b: String) =
    listOf(a.equals(b, true), a.startsWith(b, true), a.contains(b, true), a.compareTo(b).compareTo(0), a.isBlank(), a.trim().show(), a.trimEnd().show())

/** Rust knows newer letters than Java, and new capitals for old letters. */
fun String.isKnown() = codePoints().allMatch { Character.isDefined(it) }

/** Checks each character after [from]. [near] holds what Rust turns it into. A letter that Java doesn't know gives an empty line. */
fun Answer.letters(from: Int, near: List<String>) = near.forEachIndexed { i, other ->
    val c = String(Character.toChars(from + i))
    lines += if (other.isEmpty() || !c.isKnown() || !other.isKnown()) "" else {
        val capital = if (c.length == 1) "${c[0].uppercaseChar()} ${c[0].isUpperCase()}" else ""
        val forms = listOf(c.lowercase(), c.uppercase(), c.uppercase().lowercase(), c.lowercase().uppercase())
        "${from + i} ${c.toIntOrNull()} ${pair(c, "")} ${Entry.cleanTag(c + "x")} $capital ${forms.map { pair(c, it) }}"
    }
}

fun answer(case: List<String>): List<String> {
    if (case[0] != "letters" && !case.all { it.isKnown() }) return listOf("")
    val a = case.drop(1)
    val answer = Answer()
    // The rest of a case depends on the step that failed, so "!!" ends it.
    try { answer.all(case[0], a) } catch (e: DateTimeException) { answer.lines += "!!DateTimeException ${case[0]}" }
    return answer.lines
}

private fun Answer.all(kind: String, a: List<String>) {
    when (kind) {
        "document" -> document(Document.parse(a[1], a[0].keywords()))
        "edit" -> edit(a)
        "time" -> time(a)
        "query" -> query(a)
        "merge" -> merge(a)
        "editor" -> editor(a)
        "diff" -> Diff.lines(a[0], a[1]).forEach { lines += "${it.side.name.lowercase()}: ${it.text}" }
        "words" -> {
            add("tag") { Entry.cleanTag(a[0]).show() }
            add("protect") { Entry.protect(a[0]) }
            add("lines") { a[0].splitLines().show() }
        }
        "notebooks" -> notebooks(a)
        "agenda" -> agenda(a)
        "alarms" -> alarms(a)
        "names" -> names(a[0])
        "colors" -> colors(a[0].toInt(), a[1].toInt())
        "sync" -> sync(a)
        "update" -> update(a[0], a[1])
        "ringing" -> ringing(a)
        "label" -> label(a)
        "confirm" -> confirm(a)
        "reason" -> reason(a[0], a[1] == "true", a[2].toInt())
        "prose" -> prose(a[0])
        "when" -> whenever(a[0], a[1].moment())
        "wire" -> wire(a)
        "chat" -> chat(a)
        "pair" -> add("pair") { pair(a[0], a[1]) }
        "letters" -> letters(a[0].toInt(), a.drop(1))
        else -> error("Unknown case $kind")
    }
}

fun main() {
    val input = DataInputStream(BufferedInputStream(System.`in`, 1 shl 16))
    val output = DataOutputStream(BufferedOutputStream(System.out, 1 shl 16))
    while (true) {
        val count = try { input.readInt() } catch (e: java.io.EOFException) { return }
        val case = List(count) { String(input.readNBytes(input.readInt()), Charsets.UTF_8) }
        val lines = answer(case)
        output.writeInt(lines.size)
        for (line in lines) {
            val bytes = line.toByteArray(Charsets.UTF_8)
            output.writeInt(bytes.size)
            output.write(bytes)
        }
        output.flush()
    }
}
