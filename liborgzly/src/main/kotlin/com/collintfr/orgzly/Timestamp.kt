package com.collintfr.orgzly

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

enum class TimeUnit(val letter: Char) {
    HOUR('h'), DAY('d'), WEEK('w'), MONTH('m'), YEAR('y');

    companion object {
        fun of(letter: Char): TimeUnit = entries.first { it.letter == letter }
    }
}

/** What happens to a repeating date when you finish the task. */
enum class RepeatKind(val mark: String) {
    /** Move the date by one step, even if the result is in the past. */
    FROM_DATE("+"),

    /** Move the date by whole steps until it is after today. */
    NEXT_FUTURE("++"),

    /** Count one step from the day you finish. */
    FROM_DONE(".+");

    companion object {
        fun of(mark: String): RepeatKind = entries.first { it.mark == mark }
    }
}

/** [habitLimit] keeps the "/3d" part of a habit such as ".+2d/3d". */
data class Repeater(val kind: RepeatKind, val value: Int, val unit: TimeUnit, val habitLimit: String? = null) {
    override fun toString(): String = "${kind.mark}$value${unit.letter}${habitLimit?.let { "/$it" } ?: ""}"
}

/** "-3d" warns before a deadline or delays a scheduled task. "--3d" does so only the first time. */
data class Delay(val firstOnly: Boolean, val value: Int, val unit: TimeUnit) {
    override fun toString(): String = (if (firstOnly) "--" else "-") + value + unit.letter
}

data class Timestamp(
    val date: LocalDate,
    val time: LocalTime? = null,
    val endTime: LocalTime? = null,
    val active: Boolean = true,
    val repeater: Repeater? = null,
    val delay: Delay? = null,
) {
    /** The start. A date with no time starts at midnight, as in Emacs. */
    val start: LocalDateTime get() = date.atTime(time ?: LocalTime.MIDNIGHT)

    override fun toString(): String = buildString {
        append(if (active) '<' else '[')
        append(date).append(' ').append(DAY_NAMES[date.dayOfWeek.value - 1])
        time?.let { append(' ').append(clock(it)) }
        endTime?.let { append('-').append(clock(it)) }
        repeater?.let { append(' ').append(it) }
        delay?.let { append(' ').append(it) }
        append(if (active) '>' else ']')
    }

    /** Moves the date by [steps] repeats. Returns the same timestamp if it doesn't repeat. */
    fun shift(steps: Long = 1): Timestamp {
        val r = repeater ?: return this
        return moveTo(start.add(r.value * steps, r.unit))
    }

    /** The timestamp after you finish the task at [now]. Follows Emacs' org-auto-repeat-task. */
    fun afterDone(now: LocalDateTime): Timestamp {
        val r = repeater ?: return this
        if (r.value <= 0) return this
        return when (r.kind) {
            RepeatKind.FROM_DATE -> shift()
            // Emacs moves past the whole of today unless the task repeats by the hour.
            RepeatKind.NEXT_FUTURE ->
                nextAfter(if (r.unit == TimeUnit.HOUR) now else now.toLocalDate().atTime(LocalTime.MAX), atLeastOneStep = true)
            RepeatKind.FROM_DONE ->
                if (r.unit == TimeUnit.HOUR) moveTo(now.truncatedTo(ChronoUnit.MINUTES)).shift()
                else copy(date = now.toLocalDate()).shift()
        }
    }

    /**
     * The first date in this repeat that starts after [now]. Each step starts from the result of
     * the one before, as in Emacs, so a monthly repeat on the 31st moves the same way in both.
     */
    fun nextAfter(now: LocalDateTime, atLeastOneStep: Boolean = false): Timestamp {
        val r = repeater ?: return this
        if (r.value <= 0) return this
        var current = if (atLeastOneStep) shift() else this
        if (current.start > now) return current
        // Whole days and hours have a fixed length, so jump straight there.
        val hours = when (r.unit) {
            TimeUnit.HOUR -> r.value.toLong()
            TimeUnit.DAY -> r.value * 24L
            TimeUnit.WEEK -> r.value * 168L
            else -> 0L
        }
        if (hours > 0) current = current.shift(ChronoUnit.HOURS.between(current.start, now) / hours)
        while (current.start <= now) {
            val next = current.shift()
            // A date with no time can't move by one hour, so it would never get past now.
            if (next.start <= current.start) return current
            current = next
        }
        return current
    }

    /** The day a deadline warning starts, or the day a delayed task first shows. */
    fun warningDate(defaultDays: Long): LocalDate {
        val d = delay ?: return date.minusDays(defaultDays)
        return when (d.unit) {
            TimeUnit.HOUR -> start.minusHours(d.value.toLong()).toLocalDate()
            else -> date.atStartOfDay().add(-d.value.toLong(), d.unit).toLocalDate()
        }
    }

    private fun moveTo(target: LocalDateTime): Timestamp {
        val end = if (time != null && endTime != null) {
            endTime.plusMinutes(ChronoUnit.MINUTES.between(time, target.toLocalTime()))
        } else endTime
        return copy(date = target.toLocalDate(), time = time?.let { target.toLocalTime() }, endTime = end)
    }

    companion object {
        private val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        private const val INNER =
            """(\d{4})-(\d{2})-(\d{2})(?: +[^\]\[+0-9<>\r\n -][^\]\[+0-9<>\r\n -]*)?(?: +(\d{1,2}):(\d{2})(?:-(\d{1,2}):(\d{2}))?)?((?: +(?:\.\+|\+\+|\+|--|-)\d+[hdwmy](?:/\d+[hdwmy])?)*) *"""
        val PATTERN = Regex("<$INNER>|\\[$INNER]")
        val ACTIVE_PATTERN = Regex("<$INNER>")
        private val COOKIE = Regex("""(\.\+|\+\+|\+|--|-)(\d+)([hdwmy])(?:/(\d+[hdwmy]))?""")

        fun parse(text: String): Timestamp? = PATTERN.matchEntire(text.trim())?.let(::fromMatch)

        /** Returns null for dates that don't exist, such as February 30. */
        fun fromMatch(match: MatchResult): Timestamp? {
            val active = match.value.startsWith("<")
            val g = match.groupValues.drop(if (active) 1 else 9).take(8)
            return runCatching {
                var repeater: Repeater? = null
                var delay: Delay? = null
                COOKIE.findAll(g[7]).forEach { c ->
                    val (mark, value, unit, limit) = c.destructured
                    if (mark.startsWith("-")) {
                        delay = delay ?: Delay(mark == "--", value.toInt(), TimeUnit.of(unit[0]))
                    } else {
                        repeater = repeater
                            ?: Repeater(RepeatKind.of(mark), value.toInt(), TimeUnit.of(unit[0]), limit.ifEmpty { null })
                    }
                }
                Timestamp(
                    date = LocalDate.of(g[0].toInt(), g[1].toInt(), g[2].toInt()),
                    time = if (g[3].isEmpty()) null else LocalTime.of(g[3].toInt(), g[4].toInt()),
                    endTime = if (g[5].isEmpty()) null else LocalTime.of(g[5].toInt(), g[6].toInt()),
                    active = active, repeater = repeater, delay = delay,
                )
            }.getOrNull()
        }

        fun clock(time: LocalTime): String = "%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute)
    }
}

/** Two dates joined by "--". */
data class TimeRange(val from: Timestamp, val to: Timestamp?) {
    operator fun contains(day: LocalDate): Boolean = day >= from.date && day <= (to?.date ?: from.date)

    companion object {
        /** Active dates in free text. A range counts as one item. */
        fun findActive(text: String): List<TimeRange> {
            if ('<' !in text) return emptyList()
            val matches = Timestamp.ACTIVE_PATTERN.findAll(text)
                .mapNotNull { m -> Timestamp.fromMatch(m)?.let { m.range to it } }.toList()
            val result = mutableListOf<TimeRange>()
            var i = 0
            while (i < matches.size) {
                val (range, stamp) = matches[i]
                val next = matches.getOrNull(i + 1)
                if (next != null && next.first.first == range.last + 3 &&
                    text.startsWith("--", range.last + 1) && next.second.date >= stamp.date
                ) {
                    result += TimeRange(stamp, next.second)
                    i += 2
                } else {
                    result += TimeRange(stamp, null)
                    i++
                }
            }
            return result
        }
    }
}

/**
 * Adds time as Emacs does. A month step that lands on a missing day rolls into the next month:
 * January 31 plus one month is March 3, or March 2 in a leap year.
 */
fun LocalDateTime.add(amount: Long, unit: TimeUnit): LocalDateTime = when (unit) {
    TimeUnit.HOUR -> plusHours(amount)
    TimeUnit.DAY -> plusDays(amount)
    TimeUnit.WEEK -> plusWeeks(amount)
    TimeUnit.MONTH -> withDayOfMonth(1).plusMonths(amount).plusDays(dayOfMonth - 1L)
    TimeUnit.YEAR -> withDayOfMonth(1).plusYears(amount).plusDays(dayOfMonth - 1L)
}
