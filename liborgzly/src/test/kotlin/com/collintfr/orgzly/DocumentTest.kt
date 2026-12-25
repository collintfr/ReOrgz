package com.collintfr.orgzly

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentTest {
    private class Edit(val doc: Document, val i: Int, val edited: Entry, val title: String, val tags: List<String>, val stamp: Timestamp?, val text: String)

    private val now = LocalDateTime.of(2026, 12, 23, 10, 0)

    @Test
    fun `saving an unchanged file gives the same text`() = forAll(gen { if (chance(50)) anyText() else orgText() }, 2000) {
        val doc = Document.parse(it)
        assertEquals(it, doc.text)
        assertEquals(it, doc.preamble + doc.entries.joinToString("") { e -> e.headline + e.planning + e.drawer + e.body })
    }

    @Test
    fun `an edit changes only its own entry and reads back as written`() = forAll(gen {
        val doc = Document.parse(orgText())
        val i = nextInt(doc.entries.size)
        val e = doc.entries[i]
        val title = "New ${words()}"
        val tags = List(nextInt(3)) { tag() }.distinct()
        val stamp = if (chance(70)) stamp() else null
        val text = if (chance(80)) words() + "\n* not a heading\n" + words() else ""
        val edited = e.withHeadline(state = of(null, "TODO", "DONE"), priority = of(null, 'A'), title = title, tags = tags)
            .withPlan("SCHEDULED", stamp).withProperty("Kind", "a b").withText(text)
        Edit(doc, i, edited, title, tags, stamp, text)
    }) { c ->
        val (doc, i, edited) = Triple(c.doc, c.i, c.edited)
        val after = Document.parse(doc.replace(i, edited).text)
        assertEquals(doc.entries.size, after.entries.size)
        after.entries.forEachIndexed { j, e -> if (j != i) assertEquals(doc.entries[j].terminated().raw, e.terminated().raw) }
        val back = after.entries[i]
        assertEquals(c.title, back.title)
        assertEquals(c.tags, back.tags)
        assertEquals(c.stamp, back.scheduled)
        assertEquals(doc.entries[i].deadline, back.deadline)
        assertEquals("a b", back.property("Kind"))
        assertEquals(doc.entries[i].property("Effort"), back.property("Effort"))
        assertEquals(Entry.protect(c.text), back.text)
    }

    @Test
    fun `removing what you added gives the old entry back`() = forAll(gen { entryText(1) }) {
        val e = Entry.parse(it)
        assertEquals(it, e.withProperty("X", "1").withProperty("X", null).raw)
        if (e.deadline == null && !e.planning.startsWith(" ")) {
            assertEquals(it, e.withPlan("DEADLINE", Timestamp(LocalDate.of(2026, 1, 1))).withPlan("DEADLINE", null).raw)
        }
    }

    @Test
    fun `moving entries keeps every one, their order and what is under them`() = forAll(gen { Triple(Document.parse(orgText()), List(nextInt(1, 5)) { nextInt(100) }, of(*Way.entries.toTypedArray())) }) { (doc, some, way) ->
        val chosen = some.map { it % doc.entries.size }.toSet()
        val (after, order) = doc.arrange(chosen, way)
        assertEquals(doc.entries.indices.toList(), order.sorted())
        order.forEachIndexed { i, old -> assertEquals(doc.entries[old].terminated().raw.trimStart('*'), after.entries[i].terminated().raw.trimStart('*')) }
        for (old in doc.tops(chosen)) assertEquals(doc.subtree(old).toList(), after.subtree(order.indexOf(old)).map { order[it] })
        // Chosen entries with the same parent stay in order, and so do all the others.
        val inside = doc.tops(chosen).flatMap { doc.subtree(it) }.toSet()
        doc.tops(chosen).groupBy { doc.parentOf(it) }.values.forEach { group -> assertEquals(group, order.filter { it in group }) }
        assertEquals(doc.entries.indices - inside, order.filter { it !in inside })
        // Nothing else changes its level or its parent.
        if (way == Way.UP || way == Way.DOWN) assertEquals(doc.entries.indices.map { doc.parentOf(it) }, doc.entries.indices.map { old -> after.parentOf(order.indexOf(old))?.let { order[it] } })
        else for (old in doc.entries.indices - inside) assertEquals(doc.parentOf(old), after.parentOf(order.indexOf(old))?.let { order[it] })
    }

    @Test
    fun `the arrows move chosen entries together`() {
        fun move(way: Way, vararg chosen: Int, text: String = "* A\n** B\n** C\n* D\n* E\n") = Document.parse(text).arrange(chosen.toList(), way).doc.text.replace("\n", " ").trim()
        assertEquals("* A ** C ** B * D * E", move(Way.UP, 2))
        assertEquals("* D * E * A ** B ** C", move(Way.UP, 3, 4))
        assertEquals("* D * A ** B ** C * E", move(Way.DOWN, 0, 1))
        assertEquals("* A ** B ** C * D * E", move(Way.DOWN, 3, 4))
        assertEquals("* A ** C * B * D * E", move(Way.OUT, 1))
        assertEquals("* A * B * C * D * E", move(Way.OUT, 1, 2))
        assertEquals("* A ** B ** C ** D ** E", move(Way.IN, 3, 4))
        assertEquals("* A ** B ** C * D * E", move(Way.IN, 0, 1))
    }

    @Test
    fun `archive then restore puts an entry back under its parent`() = forAll(gen { Document.parse(orgText()) to nextInt(100) }) { (doc, n) ->
        val i = n % doc.entries.size
        val done = doc.archive(i, "home.org", null, now)
        assertEquals(doc.entries.size, done.source.entries.size + done.archive.entries.size)
        val root = done.archive.entries[done.at]
        assertEquals(1, root.level)
        assertEquals("home.org", root.archivedFrom)
        assertEquals("2026-12-23 Wed 10:00", root.property("ARCHIVE_TIME"))
        val back = done.archive.restore(0, done.source)
        assertTrue(back.archive.entries.isEmpty())
        fun all(d: Document) = d.entries.indices.map { d.path(it) to d.entries[it].terminated().raw }.sortedBy { it.toString() }
        // Two parents with the same path are the same place.
        if (doc.entries.indices.map { doc.path(it) }.toSet().size == doc.entries.size) assertEquals(all(doc), all(back.source))
    }

    @Test
    fun `an archive heading can start with a finished word`() {
        val doc = Document.parse("#+ARCHIVE: ::* DONE tasks\n* DONE Pay\n* DONE Call\n* Garden\n")
        val swept = doc.sweep("home.org", emptyMap(), now)
        assertEquals(2, swept.moved)
        assertEquals(listOf("Garden", "tasks", "Pay", "Call"), swept.source.entries.map { it.title })
    }

    @Test
    fun `a sweep moves finished entries, and keeps those with open tasks inside`() = forAll(gen { Document.parse(of("", "#+ARCHIVE: ::* Old\n") + orgText()) }) { doc ->
        val swept = doc.sweep("home.org", emptyMap(), now)
        val after = listOf(swept.source) + swept.archives.values
        fun titles(d: Document) = d.entries.map { it.title }
        // Nothing gets lost, open tasks stay, and a second sweep has nothing to do.
        assertEquals(titles(doc).sorted(), (after.flatMap(::titles) - if (doc.preamble.isEmpty() || swept.moved == 0) emptySet() else setOf("Old")).sorted())
        assertEquals(doc.entries.filter { it.isOpen }.map { it.title }, swept.source.entries.filter { it.isOpen }.map { it.title })
        assertTrue(swept.archives.values.all { d -> d.entries.none { it.isOpen } })
        assertEquals(0 to swept.stayed, swept.source.sweep("home.org", swept.archives, now).let { it.moved to it.stayed })
        val left = swept.source.entries.indices.filter { i -> swept.source.entries[i].isDone && swept.source.entries[i].property("ARCHIVE_TIME") == null }
        if (doc.preamble.isEmpty()) assertTrue(left.size == swept.stayed && left.all { i -> swept.source.subtree(i).any { swept.source.entries[it].isOpen } })
    }

    @Test
    fun `the ARCHIVE setting chooses the file and heading`() {
        val doc = Document.parse("#+ARCHIVE: old.org::* From %s\n* A\n* B\n:PROPERTIES:\n:ARCHIVE: ::* Old\n:END:\n")
        assertEquals(ArchiveTarget("x/old.org", "From x/home.org"), doc.archiveTarget(0, "x/home.org"))
        val same = doc.archive(1, "home.org", null, now).source
        assertEquals(listOf("A", "Old", "B"), same.entries.map { it.title })
        assertEquals(listOf("Old", "B"), same.path(2))
        assertEquals(ArchiveTarget("x/home.org_archive", null), Document.parse("* A").archiveTarget(0, "x/home.org"))
    }

    @Test
    fun `a file can name its own task words`() {
        val doc = Document.parse("#+TODO: NEXT(n) WAIT(w@/!) | DONE(d) DROPPED\n* WAIT Mail\n* TODO Not a state\n")
        assertEquals("WAIT", doc.entries[0].state)
        assertNull(doc.entries[1].state)
        assertTrue(doc.entries[0].changeState("DROPPED", now).entry.isDone)
    }

    @Test
    fun `counts in titles follow checkboxes and child tasks`() {
        val e = Entry.parse("* Shop [0/2]\n- [ ] milk\n  - [ ] oat\n- [ ] eggs\n").toggleCheckbox(0)
        assertEquals("* Shop [1/2]\n- [X] milk\n  - [ ] oat\n- [ ] eggs\n", e.raw)
        assertEquals("Shop [0/2]", e.toggleCheckbox(0).title)
        val doc = Document.parse("* Move [0%]\n** TODO a\n** TODO b\n** note\n").changeState(1, "DONE", now)
        assertEquals("Move [50%]", doc.entries[0].title)
    }

    @Test
    fun `tags pass down from the file and parents`() {
        val doc = Document.parse("#+FILETAGS: :f:\n* A :a:\n** B :b:\n")
        assertEquals(listOf("f", "a", "b"), doc.allTags(1))
        assertEquals("a_b", Entry.cleanTag(" a b! "))
        assertNull(Entry.cleanTag("--"))
    }
}
