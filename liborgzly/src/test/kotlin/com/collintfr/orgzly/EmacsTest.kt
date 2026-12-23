package com.collintfr.orgzly

import org.junit.jupiter.api.Assumptions.assumeTrue
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Gives the same files to Emacs and to this library, and compares the results. */
class EmacsTest {
    private val hasEmacs = System.getenv("PATH").split(':').any { java.io.File(it, "emacs").canExecute() }

    private fun emacs(what: String, cases: List<String>): List<String> {
        assumeTrue(hasEmacs, "Emacs is not installed. Run the tests through the Nix flake.")
        val dir = Files.createTempDirectory("emacs").toFile()
        try {
            val script = dir.resolve("compare.el")
            script.writeText(javaClass.getResource("/compare.el")!!.readText())
            cases.forEachIndexed { i, text ->
                dir.resolve("%04d.case".format(i)).writeText("$what\n$text")
            }
            val run = ProcessBuilder("emacs", "--batch", "-Q", "-l", script.path, dir.path)
                .redirectErrorStream(true).also { it.environment()["LANG"] = "C.UTF-8" }.start()
            run.outputStream.close()
            val log = run.inputStream.bufferedReader().readText()
            assertEquals(0, run.waitFor(), log.takeLast(2000))
            return cases.indices.map { dir.resolve("%04d.out".format(it)).readText() }
        } finally {
            dir.deleteRecursively()
        }
    }

    private val random = Random(2026)

    @Test
    fun `reads entries as Emacs does`() {
        val texts = List(150) { random.orgText() }
        val theirs = emacs("parse", texts)
        texts.zip(theirs).forEach { (text, expected) ->
            val mine = Document.parse(text).entries.joinToString("\n") { e ->
                listOf(
                    e.level, e.state ?: "", e.priority ?: "", e.title, if (e.tags.isEmpty()) "" else e.tags.joinToString(":", ":", ":"),
                    e.scheduled ?: "", e.deadline ?: "", e.property("NOTE") ?: "",
                ).joinToString("\t")
            }
            assertEquals(expected, mine, text)
        }
    }

    @Test
    fun `finishes tasks as Emacs does`() {
        // Emacs reads the real clock, so the cases start from the real date.
        val now = LocalDateTime.now()
        fun near(): Timestamp {
            val s = random.stamp(80)
            // The result depends on the minute that Emacs runs, so other tests cover this rule.
            val byMinute = s.repeater?.let { it.kind == RepeatKind.FROM_DONE && it.unit == TimeUnit.HOUR } == true
            return s.copy(
                date = now.toLocalDate().plusDays(random.nextLong(-40, 5)), delay = null,
                time = s.time?.withMinute((now.minute + 30) % 60), repeater = s.repeater.takeIf { !byMinute },
            )
        }
        val cases = List(250) {
            val dates = listOf("DEADLINE: ${near()}", "SCHEDULED: ${near()}").shuffled(random).take(random.nextInt(1, 3))
            "* TODO Item\n${dates.joinToString(" ")}\nSome text <2026-01-31 Sat +1m>\n".let { if (random.chance(50)) it.replace(" <2026-01-31 Sat +1m>", "") else it }
        }
        cases.zip(emacs("done", cases)).forEach { (text, expected) ->
            val mine = Entry.parse(text).changeState("DONE", now).entry
            fun facts(e: Entry) = listOf(
                e.state, e.scheduled, e.deadline, e.events, e.closed?.date, Timestamp.parse(e.property("LAST_REPEAT") ?: "")?.date,
                "State \"DONE\"" in e.body, e.text.endsWith("text"),
            )
            assertEquals(facts(Entry.parse(expected)), facts(mine), "At $now:\n$text\nEmacs:\n$expected\nReOrgz:\n${mine.raw}")
        }
    }
}
