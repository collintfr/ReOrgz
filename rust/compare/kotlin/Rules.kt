import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.core.recognition.ObjectCategories
import java.time.DayOfWeek
import java.time.LocalDate

// Answers the cases about :core. compare/src/rules.rs does the same with the Rust copy.

private const val ITEM = '\u0001'

fun List<String>.notebooks() = chunked(2).map { (name, text) -> Notebook(name, Document.parse(text)) }
fun EntryRef.show() = "$notebook$ITEM${path.show()}$ITEM$copy"

fun Answer.notebooks(a: List<String>) {
    val all = a.drop(3).notebooks()
    for (n in all) {
        add("notebook") { listOf(n.label, n.color.show(), n.icon.show(), "${n.isArchive}", "${Notebook.isNotebook(n.name)}").joinToString("$ITEM") }
        val refs = n.doc.entries.indices.map { n.ref(it) }
        add("refs") { refs.map { "${it.show()} ${it.handle}" } }
        add("found") { refs.map { r -> "${all.find(r)?.index} ${all.find(r.handle)?.let { it.notebook.name + it.index }}" } }
        add("fresh") { Fresh.between(all[0], n).map { it.show() } }
    }
    val counts = Recent.countTags(all)
    add("counts") { counts.entries.map { "${it.key} ${it.value}" } }
    add("rank") { Recent.rank(a[0].list(), counts, a[1]).show() }
    add("rank all") { Recent.rank(a[0].list(), emptyMap(), a[1]).show() }
    add("recent") { Recent.use(a[0].list(), a[1]).show() }
    for (link in a[2].list()) add("link") {
        when (val t = Links.resolve(link, a[3], all)) {
            null -> "none"
            is LinkTarget.Web -> "web ${t.address}"
            is LinkTarget.Note -> "note ${t.ref.show()}"
            is LinkTarget.Book -> "book ${t.name}"
            is LinkTarget.File -> "file ${t.name}"
        }
    }
}

private fun AgendaItem.show() = listOf(
    ref.show(), kind.name.lowercase(), "$day", "$due", time?.let(Timestamp::clock).show(), endTime?.let(Timestamp::clock).show(), "$repeats $isFuture $daysLate $daysLeft", tags.show(),
).joinToString("$ITEM")

fun Answer.agenda(a: List<String>) {
    val from = LocalDate.ofEpochDay(a[0].toLong())
    val today = LocalDate.ofEpochDay(a[1].toLong())
    val days = a[2].toInt()
    val query = a[3].read()?.let(Query::parse)
    val (everyDate, showDone) = a[4].split(' ').map { it == "true" }
    val coming = a[5].toInt()
    val all = a.drop(6).notebooks()
    add("agenda") {
        Agenda.build(all, from, days, today, query, everyDate, showDone, coming.toLong()).entries.joinToString("\n") { (day, items) -> "$day: ${items.map { it.show() }}" }
    }
    val page = try { Agenda.page(all, days, today, coming, query, showDone) } catch (e: Exception) {
        lines += "!!${e.javaClass.simpleName} page"
        return
    }
    lines += "coming: ${page.coming.map { it.show() }}"
    lines += "late: ${page.late.map { it.show() }}"
    for ((day, parts) in page.days) lines += "$day: " + parts.map { (part, items) -> "${part.name.lowercase()} ${items.map { it.show() }}" }
    for (n in all) for (e in n.doc.entries) for (s in listOfNotNull(e.scheduled, e.deadline)) {
        add("preview") { Schedule.preview(s, e.repeatUntil, 5) }
        add("occurrences") { Agenda.occurrences(s, from, from.plusDays(days.toLong()), e.repeatUntil) }
    }
}

private fun Ring.show() = listOf(
    ref.show(), kind.name.lowercase(), "$at", "$due", "$allDay", style.name.lowercase(), stop.text, sound, "$snoozeMinutes $hasTask $key",
).joinToString("$ITEM")

private fun String.leads() = list().map { it.toInt() }

fun Answer.alarms(a: List<String>) {
    val after = a[0].moment()
    val ahead = a[1].toInt()
    val rules = a[2].split(ITEM).filter { it.isNotEmpty() }.map { r ->
        r.split('\u0003').let { NotifyRule(it[0], it[1], NotifyStyle.entries[it[2].toInt()], it[3].leads()) }
    }
    val s = a[3].split(ITEM).let {
        ReminderSettings(
            it[0].toInt(), it[1].toInt(), it[2] == "true", it[3] == "true", it[4] == "true", NotifyStyle.entries[it[5].toInt()], it[6].leads(), rules,
            snoozeMinutes = it[7].toInt(), sound = "bell",
        )
    }
    val all = a.drop(4).notebooks()
    add("rings") { AlarmPlan.build(all, after, s, ahead).map { it.show() } }
    add("alarms") { AlarmPlan.list(all, after, s).map { "${it.ref.show()} ${it.next?.show()} ${it.isOff} ${AlarmPlan.isPlain(it.entry)}" } }
}

fun Answer.names(text: String) {
    add("stop") { StopMethod.parse(text)?.text.show() }
    add("things") { ObjectCategories.search(text).show() }
    add("thing") { ObjectCategories.find(text).show() }
    add("leads") { AlarmPlan.parseLead(text).let { "$it ${AlarmPlan.formatLead(it)}" } }
    add("days") { AlarmPlan.parseDays(text).let { days -> "${days.sorted().map(DayOfWeek::ordinal)} ${AlarmPlan.formatDays(days).show()}" } }
}
