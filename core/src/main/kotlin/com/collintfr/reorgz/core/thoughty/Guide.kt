package com.collintfr.reorgz.core.thoughty

import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.NotifyStyle
import com.collintfr.reorgz.core.ReminderSettings
import com.collintfr.reorgz.core.recognition.ObjectCategories

/** What the user set up on this phone. The org files hold only the names. */
data class Setup(val codes: List<String> = emptyList(), val items: List<String> = emptyList(), val reminders: ReminderSettings = ReminderSettings(), val tasks: List<ScheduledTask> = emptyList()) {
    fun saved(): String =
        "Saved codes: ${codes.joinToString().ifEmpty { "none" }}. Saved items: ${items.joinToString().ifEmpty { "none" }}."
}

/** What Thoughty knows about ReOrgz. The model gets a short guide each time, and asks for more by topic. */
object Guide {
    /** Each way to remind the user, and the tag that asks for it. */
    val REMINDERS: Map<String, String?> = linkedMapOf(
        "alarm" to AppTags.ALARM, "nag" to AppTags.NAG, "notify" to AppTags.NOTIFY, "silent" to AppTags.SILENT, "usual" to null,
    )
    val SOUNDS = listOf("gentle_guitar", "kalimba", "classic_alarm", "alarm_clock", "air_horn", "rooster")
    const val STOPS = "button, code:<saved code>, item:<saved item>, object:<thing>, slider, numbers or reason"

    private const val THINGS = "toothbrush, cup, book, sink, refrigerator and laptop"

    private fun usual(s: ReminderSettings) = when (s.style) {
        NotifyStyle.SILENT -> "a silent notification"
        NotifyStyle.STANDARD -> "one notification"
        NotifyStyle.PERSISTENT -> "a notification that stays until the user acts"
        NotifyStyle.NAG -> "a notification that repeats until the user acts"
        NotifyStyle.ALARM -> "an alarm"
    }

    fun brief(setup: Setup): String = buildString {
        val s = setup.reminders
        val nine = s.allDayTime.toString()
        appendLine("What ReOrgz can do:")
        appendLine("- An entry is a note. With a state such as TODO, it is a task. 'scheduled' is the day to start, and 'deadline' is the day it is due.")
        appendLine("- Every task with a date reminds the user. The usual way is ${usual(s)}. A date with no time reminds at $nine.")
        appendLine("- The 'reminder' field changes that for one entry, and saves it as a tag:")
        appendLine("  alarm (:${AppTags.ALARM}:) rings over the lock screen until the user stops it. Use it for \"wake me\" and \"set an alarm\".")
        appendLine("  nag (:${AppTags.NAG}:) sends a notification every ${s.nagMinutes} minutes until the user acts. Use it for \"keep bugging me\".")
        appendLine("  notify (:${AppTags.NOTIFY}:) sends one notification. silent (:${AppTags.SILENT}:) sends one with no sound. usual removes the special reminder.")
        appendLine("- An alarm can make the user prove that they are up: 'alarm_stop' asks for a saved code (code:Name), a photo of a saved item (item:Name) or of a common thing (object:toothbrush), a slider, a number puzzle or a written reason. ${setup.saved()}")
        appendLine("  The camera knows ${ObjectCategories.ids.size} common things without any setup, such as $THINGS. If the user names another thing, a kind of thing or a place, or asks what is possible, call find_alarm_stop first. It searches all of them.")
        appendLine("- Alarms also have an early time, weekdays, a sound and a snooze time. See the fields of create_entry.")
        appendLine("- For a time counted from now, such as \"in 5 minutes\" or \"a timer for an hour\", write the length in the date field: 'in 5 min' or 'in 1h 30min'. ReOrgz counts from the user's message and sets the clock time. Never work out that time yourself.")
        appendLine("- A repeat goes in the date: ' ++1w' for each week. 'repeat_until' ends it. For weekdays only, use ' ++1d' with remind_days 'mon tue wed thu fri'.")
        appendLine("- send_reminder sends one message without a note. When it's due, it opens its own chat, so the user can answer. For anything the user must do or wake up for, use an entry with a reminder.")
        appendLine("- schedule_task makes you do something at set times, such as a plan for the day each morning. Each run opens a new chat and sends a notification. Scheduled tasks now: ${setup.tasks.joinToString { it.line }.ifEmpty { "none" }}.")
        appendLine("- Each notebook has an archive for finished notes. You can read it. When the user asks about the past, or something isn't in the notebooks, look in the archives too: use search with archives set to true, or read_notebook with a name such as home.org_archive. The user can undo every change.")
        append("- For details, call app_help. Call it before you tell the user that ReOrgz can't do something.")
    }

    val TOPICS: Map<String, (Setup) -> String> = linkedMapOf(
        "alarms" to { s ->
            "Set 'reminder' to alarm. The entry needs a date. It rings at the deadline, or else at the scheduled time, or else at the first date in the text. 'alarm_at' chooses another.\n" +
                "remind_before: how early, such as '1h', or '1d 1h' for two alarms.\nremind_days: only these weekdays.\n" +
                "alarm_stop: button is the usual way. code:<name> scans a saved barcode or QR code. item:<name>, <name> takes a photo of saved items. object:<thing> takes a photo of a common thing. " +
                "slider matches a number many times. numbers taps 1 to 25 in order. reason writes a long text. If the user can't scan, the app offers the last three.\n" +
                "Things for object: include $THINGS. find_alarm_stop searches all ${ObjectCategories.ids.size} of them, and the saved codes and items.\n${s.saved()} The user adds more in Settings > Ways to stop alarms. You can't add them.\n" +
                "alarm_sound: ${SOUNDS.joinToString()}. The usual one is ${s.reminders.sound}.\nalarm_snooze: minutes, or 0 for no snooze. The usual time is ${s.reminders.snoozeMinutes}.\n" +
                "Only the entry's own tag rings, not a tag on its parent. An alarm for a finished task doesn't ring.\n" +
                "The Alarms screen, in the bar at the bottom, lists the alarms from every notebook. The user can turn one off there and keep its settings (ALARM_OFF). To turn it on again, set 'reminder' to alarm."
        },
        "reminders" to { s ->
            "The usual reminder is ${usual(s.reminders)}. The user can set rules for a tag or a notebook in Settings > Reminders and alarms. " +
                "The tags nag, notify and silent also work on a parent, for every entry under it.\n" +
                "Rules now: " + s.reminders.rules.joinToString("; ") { r -> (if (r.tag.isNotEmpty()) "tag ${r.tag}" else "notebook ${r.notebook}") + " uses " + r.style.name.lowercase() }.ifEmpty { "none" } + "."
        },
        "dates" to {
            "Dates look like '2026-12-24' or '2026-12-24 10:00' or '2026-12-24 10:00-11:00'. Add a repeat at the end:\n" +
                "' ++1w' goes to the next date that is still ahead. ' +1w' goes one step on from the old date. ' .+1w' counts from the day the user finishes. Units are h, d, w, m and y.\n" +
                "'in 20 min', 'in 2h' or 'in 3 days' counts from the user's message. 'in 5 min ++1d' also repeats.\n" +
                "'repeat_until' holds the last date. After it, the task is done. When the user finishes a repeating task, it stays open and moves to its next date.\n" +
                "An event is a date in the text, such as <2026-12-24 Thu 12:30>. It shows in the agenda without a state."
        },
        "tags" to {
            "The user can make any tag. Entries get the tags of their parents. These tags do something: ${AppTags.all.joinToString()}. Set those with 'reminder'.\n" +
                "Tag names hold letters, numbers and _."
        },
        "archive" to { "archive_entry moves an entry and everything under it to a file next to the notebook, such as home.org_archive. It leaves the agenda and the app's search, and its alarms stop. You can still read it and search it. The user can restore it. \"Archive all done tasks\" at the top of a notebook does this for every finished task at once." },
        "links" to {
            "Write a link in the body as [[address][words]]. [[*Title]] goes to an entry in the same notebook, and [[file:work.org::*Title][words]] to one in another. " +
                "*bold*, /italic/, =code=, lists with '- ', and checkboxes with '- [ ]' also work."
        },
        "search" to {
            "Words find entries with those words. b.home is a notebook, t.work a tag, i.todo a state, it.todo open tasks, it.done finished tasks. " +
                "s.today and d.7d find start and due dates up to that day. p.a is a priority, o.d sorts by due date. A dot in front, as in .it.done, means the opposite. 'or' takes either side."
        },
        "scheduled tasks" to { s ->
            "schedule_task runs a prompt at set times, each time in a new chat. 'at' is the first time, with a repeat if it should run again: '2026-12-25 07:00 ++1d' for every day, ' ++1w' for every week, ' ++3h' for every three hours. 'days' keeps only some weekdays. " +
                "The prompt must make sense on its own, because the new chat knows nothing about this one. In that chat you can read notes, suggest changes and write to the user. " +
                "To change a task, call schedule_task with the same name. To remove one, call remove_task. The user sees them all under Thoughty > menu > Scheduled tasks, and can run, change or turn off each one.\n" +
                "Scheduled tasks now: ${s.tasks.joinToString("; ") { it.line + ": " + it.prompt }.ifEmpty { "none" }}"
        },
        "app" to {
            "Agenda shows tasks to come, late tasks, and each day. Calendar shows a month, a week or a day. Both hide finished tasks unless the user ticks \"Show done\". In a notebook, a swipe right deletes a note and a swipe left archives it. Notebooks lists the files, with colors and icons that the user picks. " +
                "The Thoughty screen keeps past chats. ReOrgz syncs with Syncthing, WebDAV or Git, and has home screen widgets. The user changes settings, you can't."
        },
    )

    fun help(topic: String, setup: Setup): String? = TOPICS[topic.trim().lowercase()]?.invoke(setup)
}
