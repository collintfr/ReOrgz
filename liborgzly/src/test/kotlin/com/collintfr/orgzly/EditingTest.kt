package com.collintfr.orgzly

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditingTest {
    @Test
    fun `colors stay inside their line`() = forAll(gen { anyText() + orgText() }) { text ->
        Highlighter.spans(text, Keywords()).forEach {
            assertTrue(it.range.first >= 0 && it.range.last < text.length)
            assertTrue('\n' !in text.substring(it.range))
        }
    }

    @Test
    fun `colors mark the parts of an entry`() {
        val text = "* TODO [#A] Pay *now* :x:\nDEADLINE: <2026-01-01 Thu>\n- [ ] [[a][b]]\n#+begin_src\n* no\n"
        fun of(style: Style) = Highlighter.spans(text, Keywords()).filter { it.style == style }.map { text.substring(it.range) }
        assertEquals(listOf("TODO"), of(Style.STATE_OPEN))
        assertEquals(listOf("[#A]"), of(Style.PRIORITY))
        assertEquals(listOf("*now*"), of(Style.BOLD))
        assertEquals(listOf(":x:"), of(Style.TAG))
        assertEquals(listOf("<2026-01-01 Thu>"), of(Style.DATE))
        assertEquals(listOf("[ ]"), of(Style.CHECKBOX))
        assertEquals(listOf("[[a][b]]"), of(Style.LINK))
    }

    @Test
    fun `finds common mistakes and accepts good files`() {
        fun problems(text: String) = Checker.check(text, Keywords()).map { it.line to it.problem }
        assertEquals(listOf(1 to Problem.BAD_DATE), problems("* A\nDEADLINE: <2026-02-30 Mon>\n"))
        assertEquals(listOf(2 to Problem.DATES_NOT_UNDER_HEADING), problems("* A\ntext\nDEADLINE: <2026-02-20 Fri>\n"))
        assertEquals(listOf(2 to Problem.PROPERTIES_NOT_UNDER_HEADING), problems("* A\ntext\n:PROPERTIES:\n:a: b\n:END:\n"))
        assertEquals(listOf(1 to Problem.OPEN_DRAWER), problems("* A\n:LOGBOOK:\n* B\n"))
        assertEquals(listOf(1 to Problem.OPEN_BLOCK), problems("* A\n#+begin_src\nx <2026-99-99>\n"))
        assertEquals(listOf(1 to Problem.LEVEL_SKIPPED), problems("* A\n*** B\n"))
        assertEquals(listOf(1 to Problem.END_WITHOUT_REPEAT), problems("* A\n* B\n:PROPERTIES:\n:REPEAT_UNTIL: [2026-01-01 Thu]\n:END:\n"))
        forAll(gen { Document.parse(orgText()) }) { doc ->
            assertTrue(Checker.check(doc.text, Keywords()).none { it.problem != Problem.LEVEL_SKIPPED })
        }
    }

    @Test
    fun `suggests what fits the cursor`() {
        val words = Vocabulary(tags = listOf("alarm", "work"), headings = listOf("Shopping list"), today = LocalDate.of(2026, 12, 23))
        fun apply(text: String): List<String> = Completer.suggest(text, text.length, words).map { text.replaceRange(it.replace, it.text) }
        assertEquals(listOf("* TODO "), apply("* TO"))
        assertEquals(listOf("* Buy :alarm:"), apply("* Buy :al"))
        assertEquals(listOf("* Buy :alarm:work:"), apply("* Buy :alarm:"))
        assertEquals(listOf("a\nDEADLINE: "), apply("a\nDEA"))
        assertEquals("due <2026-12-24 Thu>", apply("due <tom").single())
        assertEquals(listOf(":ALARM_LEAD: "), apply(":ALARM_L"))
        assertEquals(listOf("see [[*Shopping list]]"), apply("see [[shop"))
        assertEquals(listOf("#+TITLE: "), apply("#+ti"))
        assertTrue(apply("plain text").isEmpty())
    }
}
