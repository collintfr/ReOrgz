package com.collintfr.reorgz.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinksTest {
    private val home = book("""
        * Bills
        ** Pay rent
        :PROPERTIES:
        :ID: abc-1
        :CUSTOM_ID: rent
        :END:
    """)
    private val books = listOf(home, book("* Plan", "work/plan.org"), book("* Bills", "work/home.org"))

    @Test
    fun `links open the note, notebook or file that they name`() {
        fun go(link: String, from: String = "home.org") = Links.resolve(link, from, books)
        val rent = LinkTarget.Note(home.ref(1))
        listOf("id:abc-1", "#rent", "*Pay rent", "pay rent", "file:home.org::*Pay rent", "file:./home.org::#rent").forEach { assertEquals(rent, go(it), it) }
        assertEquals(rent, go("../home.org::#rent", "work/plan.org"))
        assertEquals(LinkTarget.Note(books[1].ref(0)), go("*Plan", "work/plan.org"))
        listOf("file:work/plan.org", "work/plan.org", "file:~/org/work/plan.org", "file:///storage/emulated/0/org/work/plan.org").forEach { assertEquals(LinkTarget.Book("work/plan.org"), go(it), it) }
        assertEquals(LinkTarget.Book("work/home.org"), go("file:home.org", "work/plan.org"))
        assertEquals(LinkTarget.File("work/photo.jpg"), go("file:photo.jpg", "work/plan.org"))
        assertEquals(LinkTarget.Web("https://a.example/x.org"), go("https://a.example/x.org"))
        listOf("id:nope", "*Nothing", "file:gone.org", "file:../../secret.txt", "nothing here").forEach { assertNull(go(it), it) }
    }
}
