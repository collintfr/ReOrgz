package com.collintfr.reorgz.core

import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.RepeatKind
import com.collintfr.orgzly.Repeater
import com.collintfr.orgzly.TimeUnit
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.withRepeatUntil
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.next
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlin.random.Random

/** Runs a property many times. A failure prints the seed that repeats it. */
fun <A> forAll(runs: Int = 300, make: Random.() -> A, test: (A) -> Unit) {
    runBlocking { checkAll(PropTestConfig(iterations = minOf(runs, Integer.getInteger("property.cases", runs))), arbitrary { Random(Arb.int().next(it)).make() }) { test(it) } }
}

val TODAY: LocalDate = LocalDate.of(2026, 12, 23)
val NOW: LocalDateTime = TODAY.atTime(10, 0)

fun <T> Random.of(vararg options: T): T = options[nextInt(options.size)]
fun Random.chance(percent: Int) = nextInt(100) < percent

fun Random.stamp(repeat: Int = 40) = Timestamp(
    TODAY.plusDays(nextLong(-40, 40)), if (chance(60)) LocalTime.of(nextInt(24), nextInt(60)) else null,
    repeater = if (chance(repeat)) Repeater(of(*RepeatKind.entries.toTypedArray()), nextInt(1, 4), of(TimeUnit.DAY, TimeUnit.WEEK, TimeUnit.MONTH)) else null,
)

fun Random.notebook(name: String = "home.org"): Notebook {
    var level = 1
    val entries = List(nextInt(1, 7)) {
        var e = Entry.create(
            level, of("Pay", "Call", "Plan") + nextInt(4), state = of(null, "TODO", "TODO", "DONE"),
            tags = listOf("alarm", "nag", "silent", "work").filter { chance(25) }, text = of("", "Some text"),
        )
        if (chance(50)) e = e.withPlan("SCHEDULED", stamp())
        if (chance(50)) e = e.withPlan("DEADLINE", stamp())
        if (chance(20)) e = e.withRepeatUntil(TODAY.plusDays(nextLong(-10, 60)))
        if (chance(20)) e = e.withProperty("ALARM_LEAD", of("10", "1h 1d", "soon"))
        if (chance(15)) e = e.withProperty("ALARM_DAYS", "mon fri")
        level = nextInt(1, level + 2)
        e
    }
    return Notebook(name, Document.parse(entries.joinToString("") { it.raw }))
}

fun book(text: String, name: String = "home.org") = Notebook(name, Document.parse(text.trimIndent() + "\n"))
