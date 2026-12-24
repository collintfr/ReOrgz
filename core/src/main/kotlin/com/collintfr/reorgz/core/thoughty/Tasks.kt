package com.collintfr.reorgz.core.thoughty

import com.collintfr.orgzly.Timestamp
import com.collintfr.reorgz.core.Moment
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Something that Thoughty does at set times, each time in a new chat. [at] is an org date with an
 * optional repeat, such as "2026-12-25 07:00 ++1d". [days] keeps only some weekdays.
 */
@Serializable
data class ScheduledTask(
    val id: String, val name: String, val prompt: String, val at: String, val days: Set<DayOfWeek> = emptySet(),
    val on: Boolean = true, val made: Moment, val last: Moment? = null,
) {
    val stamp: Timestamp? get() = Tools.parseWhen(at)?.let { it.copy(time = it.time ?: LocalTime.of(9, 0)) }

    /** The first time after the last run. A time that passed while the phone was off still counts, but only once. */
    val next: LocalDateTime?
        get() {
            val after = last ?: made
            var t = stamp?.takeIf { on } ?: return null
            repeat(400) {
                if (t.start <= after) t = t.nextAfter(after)
                if (t.start <= after) return null
                if (days.isEmpty() || t.date.dayOfWeek in days) return t.start
                t = t.shift().takeIf { it.start > t.start } ?: return null
            }
            return null
        }

    /** Turned on again, it doesn't make up for the times that it missed. */
    fun turn(on: Boolean, now: LocalDateTime) = copy(on = on, last = if (on) now else last)

    /** The words that Thoughty reads. */
    val line: String get() = "\"$name\" (${at.trim('<', '>')}${if (days.isEmpty()) "" else ", only " + days.sorted().joinToString(" ") { it.name.take(3).lowercase() }}${if (on) "" else ", off"})"
}

/** A new, changed or removed scheduled task that waits for approval. */
@Serializable
data class TaskChange(val task: ScheduledTask, val removes: Boolean = false, val replaces: Boolean = false)

/** Puts an approved change into the list. Tasks with the same id are the same task. */
fun List<ScheduledTask>.with(change: TaskChange): List<ScheduledTask> = when {
    change.removes -> filter { it.id != change.task.id }
    any { it.id == change.task.id } -> map { if (it.id == change.task.id) change.task else it }
    else -> this + change.task
}
