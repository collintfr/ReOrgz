package com.collintfr.reorgz

import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.PlainFolder
import com.collintfr.reorgz.data.Store
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.serializer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NotesTest {
    @get:Rule val temp = TemporaryFolder()
    private val notes by lazy { Notes { PlainFolder(temp.root) } }
    private fun file(name: String) = File(temp.root, name)

    @Test
    fun `an edit keeps a change that another app just made`() = runBlocking {
        file("a.org").writeText("* One\n")
        notes.reload()
        file("a.org").writeText("* One\n* From Emacs\n")
        notes.edit("a.org") { n -> n.doc.replace(0, n.doc.entries[0].withHeadline(state = "TODO")) }
        assertEquals("* TODO One\n* From Emacs\n", file("a.org").readText())
    }

    @Test
    fun `undo takes back your change and keeps newer ones`() = runBlocking {
        file("a.org").writeText("* One\ntext\n* Two\n")
        notes.edit("a.org") { it.doc.replace(0, it.doc.entries[0].withText("changed")) }
        file("a.org").writeText("* One\nchanged\n* Two\nnew\n")
        notes.undo()
        assertEquals("* One\ntext\n* Two\nnew\n", file("a.org").readText())
        assertEquals(0, notes.undoCount.value)
    }

    @Test
    fun `skips hidden and conflict files, and keeps old encodings`() = runBlocking {
        val latin = "* Caf\u00e9\r\n".toByteArray(Charsets.ISO_8859_1)
        file("sub").mkdir(); file(".hidden").mkdir()
        file("sub/a.org").writeBytes(latin)
        listOf(".hidden/b.org", "c.txt", "d.sync-conflict-20261223-100000-ABCDEFG.org", ".e.org").forEach { file(it).writeText("* X\n") }
        notes.edit("sub/a.org") { it.doc.append(null, com.collintfr.orgzly.Document.parse("* New\r\n").entries) }
        assertEquals(listOf("sub/a.org"), notes.notebooks.value.map { it.name })
        assertContentEquals(latin + "* New\r\n".toByteArray(), file("sub/a.org").readBytes())
        listOf("../a.org", "/a.org", "a//b.org", ".a.org", "a.txt").forEach { assertTrue(!Notes.safe(it), it) }
    }

    @Test
    fun `converts an old notebook to UTF-8, and undo brings back every byte`() = runBlocking {
        val old = "* \u041f\u043b\u0430\u043d\r\n".toByteArray(charset("windows-1251"))
        file("a.org").writeBytes(old)
        notes.reload()
        assertTrue(notes.charset("a.org") != Charsets.UTF_8)
        assertEquals("* \u041f\u043b\u0430\u043d\r\n", notes.preview("a.org", charset("windows-1251")))
        assertTrue(notes.convert("a.org", charset("windows-1251")))
        assertEquals("* \u041f\u043b\u0430\u043d\r\n", file("a.org").readText())
        assertEquals(Charsets.UTF_8, notes.charset("a.org"))
        notes.undo()
        assertContentEquals(old, file("a.org").readBytes())
    }

    @Test
    fun `losing file access doesn't look like deleted notebooks`() = runBlocking {
        var root: PlainFolder? = PlainFolder(temp.root)
        val books = Notes { root }
        file("a.org").writeText("* One\n")
        books.reload()
        root = null
        assertEquals(null, books.access { notebooks })
        assertEquals(1, books.notebooks.value.size)
    }

    @Test
    fun `a broken settings file doesn't stop the app`() {
        file("s.json").writeText("{oops")
        val store = Store(file("s.json"), Int.serializer(), 7)
        assertEquals(7, store.value)
        assertTrue(file("s.json.bad").exists())
        store.update { it + 1 }
        assertEquals(8, Store(file("s.json"), Int.serializer(), 7).value)
    }
}
