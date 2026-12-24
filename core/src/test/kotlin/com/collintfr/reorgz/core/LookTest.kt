package com.collintfr.reorgz.core

import com.collintfr.orgzly.Document
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LookTest {
    @Test
    fun `every color is easy to read on dark, black and light screens`() {
        val dark = listOf(0x000000, 0x0D120E, 0x212521, 0x141218, 0x2B2930)
        val light = listOf(0xFFFFFF, 0xF8FBF6, 0xEBF1E9, 0xFEF7FF, 0xF3EDF7)
        val late = listOf(Palette.lateBack, Palette.lateRow)
        val all = Palette.notebooks.values + listOf(Palette.todo, Palette.otherState, Palette.done, Palette.thoughty, Palette.thoughtySpare, Palette.fresh)
        for (s in all) {
            for (back in dark) assertTrue(Palette.contrast(s.dark, back) >= 4.5, "%06x on %06x".format(s.dark, back))
            for (back in light) assertTrue(Palette.contrast(s.light, back) >= 4.5, "%06x on %06x".format(s.light, back))
        }
        for (s in listOf(Palette.todo, Palette.otherState, Palette.fresh)) for (b in late) assertTrue(Palette.contrast(s.dark, b.dark) >= 4.5 && Palette.contrast(s.light, b.light) >= 4.5)
        for (s in listOf(Palette.todo, Palette.otherState, Palette.done, Palette.fresh)) assertTrue(Palette.contrast(s.dark, Palette.selected.dark) >= 4.5 && Palette.contrast(s.light, Palette.selected.light) >= 4.5, "$s")
        assertTrue(Palette.contrast(Palette.delete, Palette.onDelete) >= 4.5 && Palette.contrast(Palette.archive, Palette.onArchive) >= 4.5)
        // A violet phone gets a Thoughty that still stands out.
        assertEquals(listOf(Palette.thoughtySpare, Palette.thoughtySpare, Palette.thoughty, Palette.thoughty), listOf(0xD0BCFF, 0x6750A4, 0x4ADE80, 0x808080).map(Palette::thoughtyBeside))
    }

    @Test
    fun `only new and changed notes get a mark`() {
        val old = book("* A\n* B\ntext\n* Same\n* Same")
        val new = book("* Same\n* B\nother\n* A\n* Same\n* New\n* Same")
        assertEquals(listOf("B", "New", "Same"), Fresh.between(old, new).map { it.title }.sorted())
        assertTrue(Fresh.between(old, old).isEmpty())
    }

    @Test
    fun `a notebook keeps its color and icon in the file`() = forAll(make = { notebook() to of("", "#+TITLE: Home\n", "Hello\n", "#+TITLE: Home\n\nHello") }) { (n, head) ->
        val doc = Document.parse(head + (if (head.endsWith("Hello")) "\n" else "") + n.doc.text)
        val look = Notebook("a.org", doc.withSetting(Notebook.COLOR, "blue").withSetting(Notebook.ICON, "home"))
        assertEquals("blue" to "home", look.color to look.icon)
        assertEquals(doc.entries.map { it.raw }, look.doc.entries.map { it.raw })
        assertEquals(doc.title, look.doc.title)
        assertEquals("red", Notebook("a.org", look.doc.withSetting(Notebook.COLOR, "red")).color)
        assertEquals(doc.text, look.doc.withSetting(Notebook.COLOR, null).withSetting(Notebook.ICON, null).text)
        assertEquals(null, Notebook("a.org", doc.withSetting(Notebook.COLOR, "plaid")).color)
    }
}
