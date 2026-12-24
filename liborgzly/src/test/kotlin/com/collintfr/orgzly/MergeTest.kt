package com.collintfr.orgzly

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MergeTest {
    private fun Random.edit(doc: Document): Document {
        val i = nextInt(doc.entries.size)
        val e = doc.entries[i]
        return when (nextInt(8)) {
            0 -> doc.replace(i, e.withHeadline(state = of(null, "TODO", "DONE")))
            1 -> doc.replace(i, e.withHeadline(title = "Title ${nextInt(1000)}"))
            2 -> doc.replace(i, e.withText("text ${nextInt(1000)}\n${e.text}"))
            3 -> doc.replace(i, e.withPlan(of("SCHEDULED", "DEADLINE"), stamp()))
            4 -> doc.replace(i, e.withProperty("P${nextInt(3)}", "v${nextInt(1000)}"))
            5 -> doc.insert(i, listOf(Entry.create(e.level, "Added ${nextInt(1000)}", text = "new ${nextInt(1000)}")))
            6 -> if (doc.entries.size > doc.subtree(i).count()) doc.remove(i) else doc
            else -> doc.arrange(listOf(i), of(Way.UP, Way.DOWN)).doc
        }
    }

    private class Case(val base: Document, val a: Document, val b: Document)

    private val cases = gen {
        val base = Document.parse(orgText())
        fun edited() = (0..nextInt(3)).fold(base) { d, _ -> edit(d) }
        Case(base, edited(), edited())
    }

    private fun words(text: String) = text.split(Regex("""\s+""")).toSet()

    @Test
    fun `one changed side always wins`() = forAll(cases) {
        assertEquals(MergeResult(it.a.text, emptyList()), Merger.merge(it.base.text, it.a.text, it.base.text))
        assertEquals(MergeResult(it.b.text, emptyList()), Merger.merge(it.base.text, it.base.text, it.b.text))
        assertEquals(it.a.text, Merger.merge(null, it.a.text, it.a.text).text)
    }

    @Test
    fun `both sides see the same conflicts and the same entries`() = forAll(cases, 1500) {
        val ab = Merger.merge(it.base.text, it.a.text, it.b.text)
        val ba = Merger.merge(it.base.text, it.b.text, it.a.text)
        assertEquals(ab.conflicts.size, ba.conflicts.size)
        if (ab.conflicts.isEmpty()) {
            assertEquals(words(ab.text), words(ba.text))
        }
    }

    @Test
    fun `new text is in the result or in a conflict`() = forAll(cases, 1500) {
        val merged = Merger.merge(it.base.text, it.a.text, it.b.text)
        val result = words(merged.text + merged.conflicts.joinToString(" ") { c -> " ${c.mine} ${c.theirs} " })
        // Automatic markers such as finish times may take one side's value.
        val added = (words(it.a.text) + words(it.b.text) - words(it.base.text)).filter { w -> w.any(Char::isLetterOrDigit) }
        val lost = added.filter { w -> w !in result && !merged.text.contains(w) }
        assertTrue(lost.isEmpty(), "Lost $lost\n--base\n${it.base.text}\n--a\n${it.a.text}\n--b\n${it.b.text}\n--merged\n${merged.text}")
    }

    @Test
    fun `without a shared version nothing goes missing`() = forAll(cases) {
        val merged = Merger.merge(null, it.a.text, it.b.text)
        val titles = Document.parse(merged.text).entries.map { e -> e.title }.toSet()
        val conflicts = merged.conflicts.joinToString { c -> c.theirs }
        assertTrue((it.a.entries + it.b.entries).all { e -> e.title in titles || e.title in conflicts })
    }

    @Test
    fun `every conflict takes the side you choose`() {
        val base = "* TODO A\nDEADLINE: <2026-01-01 Thu>\n:PROPERTIES:\n:X: 0\n:END:\none\n* B\nold\n"
        val mine = "* TODO A1\nDEADLINE: <2026-01-02 Fri>\n:PROPERTIES:\n:X: 1\n:END:\nmine\n"
        val theirs = "* TODO A2\nDEADLINE: <2026-01-03 Sat>\n:PROPERTIES:\n:X: 2\n:END:\ntheirs\n* B\nnew\n"
        fun id(t: String) = t.replace(":PROPERTIES:\n", ":PROPERTIES:\n:ID: 7\n")
        val open = Merger.merge(id(base), id(mine), id(theirs))
        assertEquals(listOf(Part.HEADING, Part.DATES, Part.PROPERTIES, Part.TEXT, Part.REMOVED_HERE), open.conflicts.map { it.part })
        assertEquals(id(mine) + "* B\nnew\n", open.text)
        fun with(keep: Keep) = Merger.merge(id(base), id(mine), id(theirs), open.conflicts.associate { it.id to keep })
        assertEquals(MergeResult(id(mine), emptyList()), with(Keep.MINE))
        assertEquals(MergeResult(id(theirs), emptyList()), with(Keep.THEIRS))
        assertTrue("mine\ntheirs\n" in with(Keep.BOTH).text)
    }

    @Test
    fun `edits to different parts of an entry join`() {
        val base = "* TODO A\none\ntwo\nthree\n"
        val merged = Merger.merge(base, "* DONE A\none\ntwo\nthree\n", "* TODO A :x:\nzero\none\ntwo\n")
        assertTrue(merged.conflicts.isEmpty())
        val e = Document.parse(merged.text).entries.single()
        assertEquals("DONE", e.state)
        assertEquals(listOf("x"), e.tags)
        assertEquals("zero\none\ntwo", e.text)
    }

    @Test
    fun `a diff rebuilds both texts`() = forAll(gen { anyText() to anyText() }) { (a, b) ->
        val diff = Diff.lines(a, b)
        fun text(skip: Side) = diff.filter { it.side != skip }.map { it.text }
        assertEquals(a.splitLines().map { it.trimEnd('\n', '\r') }, text(Side.ADDED))
        assertEquals(b.splitLines().map { it.trimEnd('\n', '\r') }, text(Side.REMOVED))
    }
}
