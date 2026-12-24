package com.collintfr.reorgz.core

import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Timestamp
import com.collintfr.orgzly.repeatUntil
import com.collintfr.reorgz.core.recognition.ObjectCategories
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

/** Tags and properties that ReOrgz acts on. */
object AppTags {
    const val ALARM = "alarm"
    const val NOTIFY = "notify"
    const val NAG = "nag"
    const val SILENT = "silent"
    val all = listOf(ALARM, NOTIFY, NAG, SILENT)

    const val ALARM_AT = "ALARM_AT"
    const val ALARM_LEAD = "ALARM_LEAD"
    const val ALARM_DISMISS = "ALARM_DISMISS"
    const val ALARM_SOUND = "ALARM_SOUND"
    const val ALARM_SNOOZE = "ALARM_SNOOZE"
    const val ALARM_DAYS = "ALARM_DAYS"
    /** Turns an alarm off and keeps its settings. */
    const val ALARM_OFF = "ALARM_OFF"
}

object MomentSerializer : KSerializer<LocalDateTime> {
    override val descriptor = PrimitiveSerialDescriptor("Moment", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: LocalDateTime) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): LocalDateTime = LocalDateTime.parse(decoder.decodeString())
}
typealias Moment = @Serializable(MomentSerializer::class) LocalDateTime

enum class NotifyStyle { SILENT, STANDARD, PERSISTENT, NAG, ALARM }

/** How you stop an alarm. In org text: "none", "code:Kitchen", "object:toothbrush", "item:Pills, Vitamins", "slider", "numbers", "reason". */
@Serializable
sealed interface StopMethod {
    @Serializable data object Button : StopMethod
    @Serializable data class Code(val name: String) : StopMethod
    @Serializable data class Thing(val category: String) : StopMethod
    @Serializable data class Items(val names: List<String>) : StopMethod

    /** These three need no camera, so they are also the ways out when you can't scan. */
    @Serializable data object Slider : StopMethod
    @Serializable data object Numbers : StopMethod
    @Serializable data object WrittenReason : StopMethod

    val text: String
        get() = when (this) {
            Button -> "none"
            is Code -> "code:$name"
            is Thing -> "object:$category"
            is Items -> "item:" + names.joinToString(", ")
            Slider -> "slider"
            Numbers -> "numbers"
            WrittenReason -> "reason"
        }

    companion object {
        /** Returns null if the text isn't valid. */
        fun parse(text: String?): StopMethod? {
            val kind = text?.substringBefore(':')?.trim()?.lowercase() ?: return Button
            val value = text.substringAfter(':', "").trim()
            return when {
                kind.isEmpty() || kind == "none" -> Button
                kind == "slider" -> Slider
                kind == "numbers" -> Numbers
                kind == "reason" -> WrittenReason
                kind == "code" && value.isNotEmpty() -> Code(value)
                kind == "object" -> ObjectCategories.ids.firstOrNull { it.equals(value, true) }?.let(::Thing)
                kind == "item" -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.let(::Items)
                else -> null
            }
        }
    }
}

/** What you did to stop an alarm. */
sealed interface Proof {
    data object Pressed : Proof
    data class Scanned(val codeName: String) : Proof
    data class Seen(val category: String) : Proof
    data class SeenItems(val names: Set<String>) : Proof
    data object SliderMatched : Proof
    data object NumbersTapped : Proof
    data object ReasonWritten : Proof
}

/** The ways to stop an alarm if you can't scan. */
@Serializable
data class WaysOut(
    val slider: Boolean = true, val sliderMatches: Int = 10,
    val numbers: Boolean = true,
    val reason: Boolean = true, val reasonWords: Int = 150,
) {
    /** The ways to offer. An alarm always has a way out, so turning all of them off counts as all on. */
    val offered: List<StopMethod>
        get() = listOfNotNull(StopMethod.Slider.takeIf { slider }, StopMethod.Numbers.takeIf { numbers }, StopMethod.WrittenReason.takeIf { reason })
            .ifEmpty { listOf(StopMethod.Slider, StopMethod.Numbers, StopMethod.WrittenReason) }
}

val StopMethod.usesCamera: Boolean get() = this is StopMethod.Code || this is StopMethod.Thing || this is StopMethod.Items

fun StopMethod.accepts(proof: Proof, ways: WaysOut = WaysOut()): Boolean = when (this) {
    StopMethod.Button -> proof == Proof.Pressed
    is StopMethod.Code -> proof is Proof.Scanned && proof.codeName.equals(name, true)
    is StopMethod.Thing -> proof is Proof.Seen && proof.category == category
    is StopMethod.Items -> proof is Proof.SeenItems && proof.names.map { it.lowercase() }.containsAll(names.map { it.lowercase() })
    StopMethod.Slider -> proof == Proof.SliderMatched
    StopMethod.Numbers -> proof == Proof.NumbersTapped
    StopMethod.WrittenReason -> proof == Proof.ReasonWritten
} || usesCamera && ways.offered.any { it.accepts(proof) }

/** False if this phone doesn't have the code or item. Then only the ways out stop the alarm. */
fun StopMethod.isOnPhone(codes: Collection<String>, items: Collection<String>): Boolean = when (this) {
    is StopMethod.Code -> codes.any { it.equals(name, true) }
    is StopMethod.Items -> names.all { n -> items.any { it.equals(n, true) } }
    else -> true
}

/** Move a slider to a target, again and again. [left] is how many matches are still to come. */
data class SliderTask(val target: Int, val left: Int) {
    val isDone: Boolean get() = left <= 0
    fun release(value: Int, nextTarget: Int): SliderTask = if (value != target || isDone) this else SliderTask(nextTarget, left - 1)

    companion object { val RANGE = 1..100 }
}

/** Tap the numbers 1 to 25 in order. [order] is where each number is on the grid. */
data class NumbersTask(val order: List<Int>, val next: Int = 1) {
    val isDone: Boolean get() = next > order.size
    fun tap(number: Int): NumbersTask = if (number == next) copy(next = next + 1) else this

    companion object { const val SIDE = 5; val NUMBERS = 1..SIDE * SIDE }
}

@Serializable
data class NotifyRule(val tag: String = "", val notebook: String = "", val style: NotifyStyle, val leadMinutes: List<Int> = listOf(0))

@Serializable
data class ReminderSettings(
    val allDayHour: Int = 9, val allDayMinute: Int = 0,
    val remindScheduled: Boolean = true, val remindDeadlines: Boolean = true, val remindEvents: Boolean = true,
    val style: NotifyStyle = NotifyStyle.STANDARD, val leadMinutes: List<Int> = listOf(0),
    val rules: List<NotifyRule> = emptyList(),
    val nagMinutes: Int = 10, val snoozeMinutes: Int = 10, val sound: String = "gentle_guitar",
    val summaryHour: Int? = null, val summaryMinute: Int = 0, val waysOut: WaysOut = WaysOut(),
) {
    val allDayTime: LocalTime get() = LocalTime.of(allDayHour, allDayMinute)
}

/** One alarm or notification at a set time. */
@Serializable
data class Ring(
    val ref: EntryRef, val kind: DateKind, val at: Moment, val due: Moment, val allDay: Boolean, val style: NotifyStyle,
    val stop: StopMethod = StopMethod.Button, val sound: String = "", val snoozeMinutes: Int = 10, val hasTask: Boolean = false,
) {
    /** Two rings of the same date share a key, so a later one replaces the earlier notification. */
    val key: String get() = ref.handle + kind.ordinal
}

val Entry.isAlarmOff: Boolean get() = !property(AppTags.ALARM_OFF).isNullOrBlank()

/** One line in the list of alarms. [next] is null if the alarm is off, or if it has no date ahead. */
data class AlarmLine(val ref: EntryRef, val entry: Entry, val next: Ring?) {
    val isOff: Boolean get() = entry.isAlarmOff
}

object AlarmPlan {
    private val SPAN = Regex("""^(\d+)\s*(m|min|h|d|w)?$""", RegexOption.IGNORE_CASE)

    /** Reads "10", "10min", "2h", "1d 1h". Returns minutes. */
    fun parseLead(text: String?): List<Int> = text?.split(' ', ',')?.mapNotNull { part ->
        SPAN.find(part.trim())?.let { m ->
            val unit = when (m.groupValues[2].lowercase()) { "h" -> 60; "d" -> 1440; "w" -> 10080; else -> 1 }
            m.groupValues[1].toIntOrNull()?.takeIf { it <= 100_000 }?.times(unit)
        }
    }.orEmpty()

    fun formatLead(minutes: List<Int>): String = minutes.joinToString(" ") {
        when {
            it > 0 && it % 1440 == 0 -> "${it / 1440}d"
            it > 0 && it % 60 == 0 -> "${it / 60}h"
            else -> "${it}min"
        }
    }

    fun parseDays(text: String?): Set<DayOfWeek> = text?.split(' ', ',')?.mapNotNull { word ->
        DayOfWeek.entries.firstOrNull { word.length >= 2 && it.name.startsWith(word.trim(), true) }
    }.orEmpty().toSet()

    fun formatDays(days: Set<DayOfWeek>): String? =
        if (days.isEmpty() || days.size == 7) null else days.sorted().joinToString(" ") { it.name.take(3).lowercase() }

    private fun dates(e: Entry, wanted: String?, hasAlarm: Boolean, s: ReminderSettings): List<Pair<DateKind, Timestamp>> {
        val scheduled = e.scheduled?.let { DateKind.SCHEDULED to it }
        val deadline = e.deadline?.let { DateKind.DEADLINE to it }
        val events = e.events.map { DateKind.EVENT to it.from }
        if (!hasAlarm) return listOfNotNull(scheduled.takeIf { s.remindScheduled }, deadline.takeIf { s.remindDeadlines }) +
            events.filter { s.remindEvents }
        return when (wanted?.trim()?.lowercase()) {
            "deadline" -> listOfNotNull(deadline)
            "scheduled" -> listOfNotNull(scheduled)
            "event" -> events
            "all" -> listOfNotNull(scheduled, deadline) + events
            else -> listOfNotNull(deadline ?: scheduled ?: events.minByOrNull { it.second.start })
        }
    }

    /** True if the entry has a date, but still no settings for its alarm. */
    fun isPlain(e: Entry): Boolean = (e.scheduled ?: e.deadline) != null && e.property(AppTags.ALARM_DISMISS) == null

    /** The alarms of every open note in every notebook: the next to ring first, then the ones that won't ring. */
    fun list(notebooks: List<Notebook>, now: LocalDateTime, s: ReminderSettings): List<AlarmLine> {
        val next = build(notebooks, now, s, ahead = 1).filter { it.style == NotifyStyle.ALARM }.groupBy { it.ref }
        return notebooks.filterNot { it.isArchive }.flatMap { n ->
            n.doc.entries.indices.filter { i -> n.doc.entries[i].let { AppTags.ALARM in it.tags && !it.isDone } && Entry.ARCHIVE_TAG !in n.doc.allTags(i) }
                .map { i -> n.ref(i).let { AlarmLine(it, n.doc.entries[i], next[it]?.first()) } }
        }.sortedWith(compareBy({ it.next == null }, { it.next?.at }, { it.isOff }))
    }

    /**
     * Every ring after [after], in order. Each repeating date gives its next [ahead] rings, so
     * alarms still work after a restart, before the phone unlocks and the app can read notes.
     */
    fun build(notebooks: List<Notebook>, after: LocalDateTime, s: ReminderSettings, ahead: Int = 3): List<Ring> {
        val rings = mutableListOf<Ring>()
        for (n in notebooks) if (!n.isArchive) n.doc.entries.forEachIndexed { i, e ->
            if (e.isDone || e.scheduled == null && e.deadline == null && e.events.isEmpty()) return@forEachIndexed
            val tags = n.doc.allTags(i)
            if (Entry.ARCHIVE_TAG in tags) return@forEachIndexed
            // Only the entry's own tag sets an alarm, so tagging a parent never sets off its children.
            val hasAlarm = AppTags.ALARM in e.tags
            if (hasAlarm && e.isAlarmOff) return@forEachIndexed
            val rule = s.rules.firstOrNull { r ->
                (r.tag.isEmpty() || tags.any { it.equals(r.tag, true) }) &&
                    (r.notebook.isEmpty() || n.name.removeSuffix(".org").equals(r.notebook.removeSuffix(".org"), true)) &&
                    (r.tag.isNotEmpty() || r.notebook.isNotEmpty())
            }
            val style = when {
                hasAlarm -> NotifyStyle.ALARM
                AppTags.NAG in tags -> NotifyStyle.NAG
                AppTags.SILENT in tags -> NotifyStyle.SILENT
                AppTags.NOTIFY in tags -> NotifyStyle.STANDARD
                else -> rule?.style ?: s.style
            }
            val leads = parseLead(e.property(AppTags.ALARM_LEAD)).ifEmpty { if (hasAlarm) listOf(0) else rule?.leadMinutes ?: s.leadMinutes }
            val weekdays = parseDays(e.property(AppTags.ALARM_DAYS))
            val until = e.repeatUntil
            val ref by lazy { n.ref(i) }
            for ((kind, stamp) in dates(e, e.property(AppTags.ALARM_AT), hasAlarm, s)) {
                val timed = if (stamp.time == null) stamp.copy(time = s.allDayTime) else stamp
                for (lead in leads.distinct()) {
                    var next: Timestamp? = timed.takeIf { it.start.minusMinutes(lead.toLong()) > after } ?: timed.nextAfter(after.plusMinutes(lead.toLong()))
                    var found = 0
                    var tries = 0
                    while (next != null && found < ahead && tries++ < 400) {
                        val at = next.start.minusMinutes(lead.toLong())
                        if (at <= after || until != null && next.date > until && next.date > stamp.date) break
                        if (weekdays.isEmpty() || next.date.dayOfWeek in weekdays) {
                            found++
                            rings += Ring(
                                ref, kind, at, next.start, stamp.time == null, style,
                                stop = StopMethod.parse(e.property(AppTags.ALARM_DISMISS)) ?: StopMethod.Button,
                                sound = e.property(AppTags.ALARM_SOUND) ?: s.sound,
                                snoozeMinutes = e.property(AppTags.ALARM_SNOOZE)?.trim()?.toIntOrNull()?.coerceIn(0, 120) ?: s.snoozeMinutes,
                                hasTask = e.isOpen,
                            )
                        }
                        next = next.shift().takeIf { it.start > next!!.start }
                    }
                }
            }
        }
        return rings.sortedWith(compareBy({ it.at }, { it.key }))
    }
}

@Serializable
data class Later(val ring: Ring, val at: Moment)

/** Everything the app needs to ring, even before the phone unlocks. */
@Serializable
data class AlarmState(
    /** The app has handled every ring up to this time. */
    val handled: Moment,
    val planned: List<Ring> = emptyList(),
    val snoozed: List<Later> = emptyList(),
    val nagging: List<Later> = emptyList(),
    val ringing: Ring? = null,
    val waiting: List<Ring> = emptyList(),
    val quietUsed: Boolean = false,
)

sealed interface AlarmEvent {
    /** Notes or settings changed. [build] makes a new plan for the rings after a given time. */
    class Changed(val build: (LocalDateTime) -> List<Ring>) : AlarmEvent
    data object Tick : AlarmEvent
    data object Snooze : AlarmEvent
    data class Stop(val proof: Proof) : AlarmEvent
    /** The user needs quiet for a moment to scan something. Each ring allows this once. */
    data object AskQuiet : AlarmEvent
    /** The user acted on a notification or removed it. */
    data class Seen(val key: String) : AlarmEvent
    data class SnoozeNotification(val key: String, val minutes: Int) : AlarmEvent
}

sealed interface AlarmEffect {
    data class StartRinging(val ring: Ring) : AlarmEffect
    data object StopRinging : AlarmEffect
    data class GoQuiet(val seconds: Int) : AlarmEffect
    data class Notify(val ring: Ring) : AlarmEffect
    data class ShowMissed(val ring: Ring) : AlarmEffect
    data class Remove(val key: String) : AlarmEffect
}

object Alarms {
    /** An alarm that comes later than this is a missed alarm, not one to ring. */
    const val LATEST_RING_MINUTES = 60L
    const val QUIET_SECONDS = 30

    fun step(state: AlarmState, event: AlarmEvent, now: LocalDateTime, nagMinutes: Int = 10, ways: WaysOut = WaysOut()): Pair<AlarmState, List<AlarmEffect>> =
        when (event) {
            is AlarmEvent.Changed -> {
                val plan = event.build(state.handled)
                val live = plan.map { it.key }.toSet()
                // Stop repeating a notification for a task that is done or gone.
                val gone = state.nagging.filter { it.ring.key !in live && !it.ring.stillIn(plan) }
                fire(state.copy(planned = plan, nagging = state.nagging - gone.toSet()), now, nagMinutes)
                    .let { (s, effects) -> s to gone.map { AlarmEffect.Remove(it.ring.key) } + effects }
            }
            AlarmEvent.Tick -> fire(state, now, nagMinutes)
            AlarmEvent.Snooze -> {
                val ring = state.ringing
                if (ring == null || ring.snoozeMinutes <= 0) state to emptyList()
                else next(state.copy(snoozed = state.snoozed + Later(ring, now.plusMinutes(ring.snoozeMinutes.toLong()))))
            }
            is AlarmEvent.Stop -> {
                val ring = state.ringing
                if (ring == null || !ring.stop.accepts(event.proof, ways)) state to emptyList() else next(state)
            }
            AlarmEvent.AskQuiet ->
                if (state.ringing == null || state.quietUsed) state to emptyList()
                else state.copy(quietUsed = true) to listOf(AlarmEffect.GoQuiet(QUIET_SECONDS))
            is AlarmEvent.Seen ->
                state.copy(nagging = state.nagging.filter { it.ring.key != event.key }) to listOf(AlarmEffect.Remove(event.key))
            is AlarmEvent.SnoozeNotification -> {
                val ring = (state.nagging.map { it.ring } + state.planned).firstOrNull { it.key == event.key }
                val rest = state.copy(nagging = state.nagging.filter { it.ring.key != event.key })
                (if (ring == null) rest else rest.copy(snoozed = rest.snoozed + Later(ring, now.plusMinutes(event.minutes.toLong())))) to
                    listOf(AlarmEffect.Remove(event.key))
            }
        }

    private fun Ring.stillIn(plan: List<Ring>) = plan.any { it.ref == ref }

    /** The next times to wake up: one for alarms, one for notifications. */
    fun nextWake(state: AlarmState): Pair<LocalDateTime?, LocalDateTime?> {
        val rings = state.planned.filter { it.at > state.handled }.map { it.at to it.style } +
            state.snoozed.map { it.at to it.ring.style } + state.nagging.map { it.at to NotifyStyle.NAG }
        val (alarms, others) = rings.partition { it.second == NotifyStyle.ALARM }
        return alarms.minOfOrNull { it.first } to others.minOfOrNull { it.first }
    }

    private fun next(state: AlarmState): Pair<AlarmState, List<AlarmEffect>> {
        val ring = state.waiting.firstOrNull()
        return state.copy(ringing = ring, waiting = state.waiting.drop(1), quietUsed = false) to
            listOfNotNull(AlarmEffect.StopRinging, ring?.let { AlarmEffect.StartRinging(it) })
    }

    private fun fire(state: AlarmState, now: LocalDateTime, nagMinutes: Int): Pair<AlarmState, List<AlarmEffect>> {
        val effects = mutableListOf<AlarmEffect>()
        val fresh = state.planned.filter { it.at > state.handled && it.at <= now }
        val woken = state.snoozed.filter { it.at <= now }
        val due = fresh.map { it to it.at } + woken.map { it.ring to it.at }
        val (alarms, notes) = due.partition { it.first.style == NotifyStyle.ALARM }
        val (onTime, missed) = alarms.partition { (_, at) -> at.plusMinutes(LATEST_RING_MINUTES) >= now }
        missed.forEach { effects += AlarmEffect.ShowMissed(it.first) }
        val nags = state.nagging.filter { it.at <= now }.map { it.ring }
        (notes.map { it.first } + nags).distinctBy { it.key }.forEach { effects += AlarmEffect.Notify(it) }
        val again = (notes.map { it.first }.filter { it.style == NotifyStyle.NAG } + nags).distinctBy { it.key }
            .map { Later(it, now.plusMinutes(nagMinutes.coerceAtLeast(1).toLong())) }
        val queue = state.waiting + onTime.map { it.first }.filter { r -> r != state.ringing && r !in state.waiting }
        val start = if (state.ringing == null) queue.firstOrNull() else null
        start?.let { effects += AlarmEffect.StartRinging(it) }
        return state.copy(
            handled = maxOf(state.handled, now),
            planned = state.planned.filter { it.at > now },
            snoozed = state.snoozed - woken.toSet(),
            nagging = state.nagging.filter { it.at > now && it.ring.key !in again.map { a -> a.ring.key } } + again,
            ringing = state.ringing ?: start,
            waiting = if (start != null) queue.drop(1) else queue,
            quietUsed = if (start != null) false else state.quietUsed,
        ) to effects
    }
}
