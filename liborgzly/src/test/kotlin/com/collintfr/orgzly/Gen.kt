package com.collintfr.orgzly

import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.next
import io.kotest.property.checkAll
import io.kotest.property.PropTestConfig
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.random.Random

/** Runs a property many times. A failure prints the seed that repeats it. */
fun <A> forAll(gen: Arb<A>, runs: Int = 300, test: (A) -> Unit) {
    runBlocking { checkAll(PropTestConfig(iterations = minOf(runs, Integer.getInteger("property.cases", runs))), gen) { test(it) } }
}

fun <T> gen(make: Random.() -> T): Arb<T> = arbitrary { Random(Arb.int().next(it)).make() }

fun <T> Random.of(vararg options: T): T = options[nextInt(options.size)]
fun Random.chance(percent: Int) = nextInt(100) < percent

fun Random.date(): LocalDate = LocalDate.of(2024, 1, 1).plusDays(nextLong(1100))
fun Random.time(): LocalTime = LocalTime.of(nextInt(24), nextInt(60))
fun Random.moment(): LocalDateTime = date().atTime(time())

fun Random.repeater(hours: Boolean = false) = Repeater(
    of(RepeatKind.FROM_DATE, RepeatKind.NEXT_FUTURE, RepeatKind.FROM_DONE), nextInt(1, 6),
    if (hours && chance(20)) TimeUnit.HOUR else of(TimeUnit.DAY, TimeUnit.WEEK, TimeUnit.MONTH, TimeUnit.YEAR),
)

fun Random.stamp(repeat: Int = 40): Timestamp {
    val time = if (chance(50)) time() else null
    return Timestamp(
        date(), time, active = true,
        repeater = if (chance(repeat)) repeater(hours = time != null) else null,
        delay = if (chance(20)) Delay(chance(30), nextInt(1, 9), TimeUnit.DAY) else null,
    )
}

fun Random.word() = of("Pay", "rent", "call", "Müller", "日本", "plan", "a/b", "TODO", "[1/2]", "x:y", "*bold*", "done")
fun Random.words(max: Int = 4) = List(nextInt(1, max + 1)) { word() }.joinToString(" ")
fun Random.tag() = of("work", "home", "alarm", "@shop", "über", "x_1")

/** A valid entry, in many of the shapes that people and Emacs write. */
fun Random.entryText(level: Int): String = buildString {
    append("*".repeat(level)).append(" ")
    if (chance(50)) append(of("TODO ", "DONE "))
    if (chance(20)) append("[#${of('A', 'B', 'C')}] ")
    append("Item ").append(words())
    if (chance(30)) append(of(" ", "      ")).append(List(nextInt(1, 3)) { tag() }.distinct().joinToString(":", ":", ":"))
    append("\n")
    if (chance(40)) {
        if (chance(40)) append("  ")
        append(listOf("SCHEDULED: ${stamp()}", "DEADLINE: ${stamp()}").shuffled(this@entryText).take(nextInt(1, 3)).joinToString(" ")).append("\n")
    }
    if (chance(30)) append(":PROPERTIES:\n:Effort:   0:30\n:NOTE: ${words()}\n:END:\n")
    if (chance(60)) repeat(nextInt(1, 4)) { append(of("", "  ")).append(of(words(), "", "- [ ] ${words()}", "See ${stamp(0)}")).append("\n") }
}

fun Random.orgText(): String = buildString {
    if (chance(40)) append("#+TITLE: Test\n").append(of("", "\n", "Intro text\n\n"))
    var level = 1
    repeat(nextInt(1, 7)) {
        append(entryText(level))
        level = nextInt(1, level + 2)
    }
}

/** Text that may break every rule. */
fun Random.anyText(): String = buildString {
    repeat(nextInt(0, 14)) {
        append(
            of(
                "* ", "** TODO ", "*", "***x", " * a", ":PROPERTIES:", ":END:", ":a: b", "SCHEDULED: <2026-02-30 Mon>",
                "DEADLINE: <2026-01-02 Fri 10:00 +1w>", "#+TODO: A B | C", "* A thing :x:", "\t", "[#A]", "::", "  ", "é😀", words(),
            )
        )
        append(of("\n", "\n", "\n", "\r\n", "", " "))
    }
}
