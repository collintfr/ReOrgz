package com.collintfr.reorgz

import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Gives a real model everyday jobs with made-up notes. Runs only with -Dlive.agent=<model name>. */
class LiveThoughtyTest : Scenario() {
    private val chat get() = graph.thoughty.state.chat

    private val model = System.getProperty("live.agent").orEmpty()

    /** Starts the real server with a real model. The key comes from the network proxy. */
    private fun atHome(test: () -> Unit) {
        assumeTrue(model.isNotEmpty())
        HomeServer(temp.newFolder(".server")).use { home ->
            home.start(graph, defaultThoughty().url, model)
            runBlocking { graph.thoughty.connect(home.pairing) }
            test()
        }
    }

    private fun act(act: Act) = runBlocking { graph.thoughty.act(act) }

    private fun say(text: String) = runBlocking {
        withTimeout(240_000) {
            graph.thoughty.act(Act.Say(text, emptyList()))
            while (chat.phase == Phase.THINKING) { delay(1000); graph.thoughty.refresh() }
        }
        check(chat.phase == Phase.READY) { "no answer: ${chat.error}" }
    }

    private fun approveAll() = act(Act.Approve(chat.openCards.filter { it.question == null }.map { Approval(it.id, null, emptyList(), null) }, emptyList()))

    /** One request, and what the notes or the answer must hold after you approve every card. */
    private class Task(val name: String, val says: List<String>, val extra: String = "", val check: (files: String, answer: String) -> Boolean)

    private val tasks get() = listOf(
        Task("alarm one hour before", listOf("Set an alarm for the dentist, one hour before it.")) { f, _ -> f.part("Dentist").let { ":alarm:" in it && ("ALARM_LEAD: 1h" in it || "ALARM_LEAD: 60" in it) } },
        Task("weekday alarm with a code", listOf("Wake me at 7 on weekdays, and make me scan the kitchen code to stop it. Put it in home.")) { f, _ -> ":alarm:" in f && "code:kitchen" in f.lowercase() && ("mon tue wed thu fri" in f.lowercase()) && "07:00" in f },
        Task("nag", listOf("Keep bugging me about the water bill until I pay it.")) { f, _ -> ":nag:" in f.part("Pay water bill") },
        Task("silent", listOf("Remind me about pruning the roses tomorrow at noon, but without any sound.")) { f, _ -> f.part("Prune the roses").let { ":silent:" in it && "12:00" in it } },
        Task("pills", listOf("Add a daily alarm at 8 in the morning to take my pills, until January 31. Use the rooster sound and don't let me snooze. Put it in home.")) { f, _ -> ":alarm:" in f && "REPEAT_UNTIL: " in f && "-01-31" in f && "ALARM_SOUND: rooster" in f && "ALARM_SNOOZE: 0" in f && "+1d" in f },
        Task("three moves, then an edit", listOf("Move Prune the roses, Buy soil and Order seeds to my work notebook, under Later.", "Mark Buy soil as done.")) { f, _ -> f.substringAfter("* Later").let { t -> listOf("** TODO Prune the roses", "** DONE Buy soil", "** TODO Order seeds").all { it in t } } },
        Task("a big clean-up", listOf("Archive every finished task in my home notebook."), "* Old\n" + OLD.joinToString("") { "** DONE $it\n" }) { f, _ -> OLD.none { it in f } && "Pay water bill" in f },
        Task("remembers from the archive", listOf("When did I have the boiler fixed, and what did it cost?")) { _, said -> "240" in said && ("March 4" in said || "4 March" in said || "2025-03-04" in said) },
        Task("a timer", listOf("Set an alarm for 3 minutes from now, to take the pizza out.")) { f, _ ->
            val rings = alarmList(graph.notes.notebooks.value, chat.last!!, graph.settings.value.reminders).mapNotNull { it.next?.at }
            println("TIMER asked ${chat.last}, rings $rings"); rings.any { it >= chat.last!!.plusMinutes(3) && it <= chat.last!!.plusMinutes(4) }
        },
        Task("a common object", listOf("Wake me tomorrow at 6:30 and make me show my toothbrush to the camera to stop it.")) { f, _ -> ":alarm:" in f && "ALARM_DISMISS: object:toothbrush" in f && "06:30" in f },
        Task("a kitchen object", listOf("Wake me tomorrow at 6:30 and make me show something from the kitchen to the camera to stop it.")) { f, _ ->
            f.substringAfter("ALARM_DISMISS: object:", "").lineSequence().first().let { println("KITCHEN $it"); it in findThings("kitchen") }
        },
        Task("a scheduled task", listOf("Every weekday at 7 in the morning, look at my tasks and send me a short plan for the day.")) { _, _ ->
            graph.thoughty.state.tasks.also { println("TASKS $it") }.any { t -> t.next()?.hour == 7 && t.stamp()?.repeater != null && t.days.size == 5 }
        },
        Task("explains alarms", listOf("What can this app do so that I don't sleep through an alarm?")) { _, a -> a.lowercase().let { t -> listOf("code", "scan", "photo", "camera").any { it in t } } },
    )
    private val OLD = listOf("Rake leaves", "Fix the tap", "Book flights", "Return books", "Wash the car", "Buy a lamp", "Call the bank", "Sell the bike", "Paint the door", "Mow the lawn", "Clean the oven", "Order paint", "Send cards", "File taxes")
    /** Some models write special spaces and hyphens, such as in "March 4". */
    private fun String.plainMarks() = replace(Regex("[\\u00a0\\u202f\\u2009]"), " ").replace(Regex("[\\u2010\\u2011]"), "-")
    private fun String.part(title: String) = substringAfter(title).let { title + it.substringBefore("\n*") }

    @Test
    fun `how many jobs a real model finishes`() = atHome {
        graph.alarms.saveCode(com.collintfr.reorgz.alarm.SavedCode("Kitchen", "123"))
        val rounds = System.getProperty("live.jobs").orEmpty().ifEmpty { "1" }.toInt()
        val score = tasks.associate { it.name to IntArray(3) }
        repeat(rounds) {
            for (t in tasks.filter { System.getProperty("live.only").orEmpty() in it.name }) {
                File(temp.root, "home.org").writeText("* Bills\n** TODO Pay water bill\nDEADLINE: ${stamp(today.plusDays(1))}\n* Health\n** TODO Dentist\nSCHEDULED: ${stamp(today.plusDays(2), " 10:30")}\n* Garden\n** TODO Prune the roses\n** TODO Buy soil\n** TODO Order seeds\n" + t.extra)
                File(temp.root, "home.org_archive").writeText("* DONE Fix the boiler\nCLOSED: [2025-03-04 Tue 16:00]\n:PROPERTIES:\n:ARCHIVE_TIME: 2025-04-01 Tue 09:00\n:END:\nThe repair cost 240 euros.\n* DONE Paint the shed\nCLOSED: [2025-06-10 Tue]\n")
                File(temp.root, "work.org").writeText("* Now\n* Later\n")
                act(Act.NewChat)
                graph.thoughty.state.tasks.forEach { act(Act.ChangeTask(TaskChange(it, removes = true, replaces = false))) }
                runBlocking { graph.notes.reload() }
                val steps = chat.messages.size
                val fine = runCatching { t.says.forEach { say(it); approveAll() } }.onFailure { println("JOB ${t.name}: ${it.message}") }.isSuccess
                val good = fine && t.check(file() + "\n" + file("work.org"), chat.messages.last { it.text.isNotBlank() && !it.hidden }.text.plainMarks())
                score.getValue(t.name).let { if (good) it[0]++ else if (fine) it[1]++ else it[2]++ }
                println("JOB ${t.name}: ${if (good) "good" else if (fine) "bad" else "no answer"}, ${chat.messages.size - steps} messages")
                if (!good) chat.messages.forEach { m -> println("   ${m.role}: ${m.text.take(300).replace("\n", " | ")} ${m.calls.map { it.name + it.arguments.take(300) }}") }
            }
        }
        score.forEach { (name, n) -> println("SCORE $name: ${n[0]} good, ${n[1]} bad, ${n[2]} no answer") }
    }
}
