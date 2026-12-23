package com.collintfr.reorgz.core.thoughty

import com.collintfr.orgzly.Repeater
import com.collintfr.orgzly.repeatUntil
import com.collintfr.reorgz.core.AlarmPlan
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.NotifyStyle
import com.collintfr.reorgz.core.ReminderSettings
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** How the phone reminds the user of one note. It comes from [AlarmPlan], so it is what really happens. */
data class Reminding(
    val style: NotifyStyle, val at: LocalDateTime?, val due: LocalDateTime?, val leads: List<Int>, val repeat: Repeater?, val until: LocalDate?,
    val days: Set<DayOfWeek>, val stop: StopMethod, val sound: String, val snooze: Int,
)

/** What a change does on the phone, beyond the text in the file. Null means there is no reminder. */
data class Effect(val old: Reminding?, val new: Reminding?) {
    val isAlarm: Boolean get() = (new ?: old)?.style == NotifyStyle.ALARM

    companion object {
        fun of(change: Change, notebooks: List<Notebook>, reminders: ReminderSettings, now: LocalDateTime): Effect? {
            val old = change.target?.let { notebooks.find(it) }?.let { reminding(it.notebook, it.index, reminders, now) }
            val done = change.apply(notebooks, now) as? Applied.Done ?: return null
            val new = when (change.kind) {
                ChangeKind.ARCHIVE, ChangeKind.DELETE -> null
                ChangeKind.CREATE -> done.documents[change.notebook]?.let { reminding(Notebook(change.notebook, it), done.shift.at, reminders, now) }
                ChangeKind.UPDATE, ChangeKind.MOVE -> {
                    val place = change.target?.let { t -> notebooks.find(t)?.let { done.shift.place(t.notebook, it.index, done.added) } }
                    place?.let { (name, i) -> done.documents[name]?.let { reminding(Notebook(name, it), i, reminders, now) } }
                }
            }
            return if (old == new) null else Effect(old, new)
        }

        private fun reminding(n: Notebook, index: Int, s: ReminderSettings, now: LocalDateTime): Reminding? {
            val e = n.doc.entries.getOrNull(index) ?: return null
            val ref = n.ref(index)
            val rings = AlarmPlan.build(listOf(n), now, s, ahead = 1).filter { it.ref == ref }
            val first = rings.firstOrNull()
            // An alarm that never rings is worth a warning. Other notes just have no reminder.
            if (first == null && (AppTags.ALARM !in e.tags || e.isDone)) return null
            val stamp = listOfNotNull(e.deadline, e.scheduled).firstOrNull { it.repeater != null }
            return Reminding(
                first?.style ?: NotifyStyle.ALARM, first?.at, first?.due, AlarmPlan.parseLead(e.property(AppTags.ALARM_LEAD)), stamp?.repeater, e.repeatUntil,
                AlarmPlan.parseDays(e.property(AppTags.ALARM_DAYS)), first?.stop ?: StopMethod.Button, first?.sound ?: s.sound, first?.snoozeMinutes ?: s.snoozeMinutes,
            )
        }
    }
}
