import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.core.thoughty.*
import java.time.DayOfWeek
import java.time.LocalDateTime

// Answers the cases about Thoughty. compare/src/chat.rs does the same with the Rust copy.

private const val ITEM = '\u0001'
private const val SMALL = "\u0003"

private fun Reminding?.show() = this?.run {
    listOf(style.name.lowercase(), "$at", "$due", "$leads", "$repeat", "$until", "${days.sorted().map { it.ordinal }}", stop.text, sound, "$snooze").joinToString(" ")
}.show()

private fun EntryRef?.brief() = this?.let { "$notebook ${path.show()} $copy" }.show()
private fun ScheduledTask.show() = listOf(id, prompt, line, "$made", "$last", "$next", "$stamp").joinToString(SMALL)
private fun Change.show() = listOf(kind.name.lowercase(), notebook, target.brief(), parent.brief(), before, after, "$isTimer").joinToString(SMALL)
private fun Message.show() = listOf(role.name.lowercase(), "$hidden $starts", callId.show(), text, reasoning, calls.joinToString { "${it.id} ${it.name} ${it.arguments}" }).joinToString(SMALL)
private fun Card.show() = listOf(
    "$id $callId ${status.name.lowercase()} $request $created", answer, change?.show().show(), task?.run { "${task.show()} $removes $replaces" }.show(), question.show(), choices.show(),
).joinToString(SMALL)
private fun Block.show() = when (this) {
    is Block.Heading -> "heading $text"
    is Block.Paragraph -> "paragraph $text"
    is Block.Item -> "item $mark $depth $text"
    is Block.Code -> "code $text"
}
private fun Preview.show() = listOf(
    "${title.old} ${title.new}", "${state.old} ${state.new}", "${priority.old} ${priority.new}", "${start.old} ${start.new}", "${due.old} ${due.new}", "${lastDate.old} ${lastDate.new}",
    "${tags.map { "${it.first} ${it.second.name.lowercase()}" }}", "${properties.map { "${it.first} ${it.second.old} ${it.second.new}" }}",
    "${text.map { "${it.side.name.lowercase()} ${it.text}" }}", "$inside $changesText $isEmpty",
).joinToString(SMALL)

fun Answer.prose(text: String) = add("prose") { Prose.blocks(text).map { it.show() } }

fun Answer.whenever(text: String, now: LocalDateTime) {
    add("when") { "${Tools.parseWhen(text)} ${Tools.parseWhen(text, now)}" }
}

private fun Reply.show() = listOf(text, reasoning, "$tokens", "${calls.map { "${it.id} ${it.name} ${it.arguments}" }}").joinToString(SMALL)

fun Answer.wire(a: List<String>) {
    val c = Wire.Collector()
    for (line in a.drop(1)) add("line") { "${c.line(line)} ${c.error}" }
    add("reply") { c.reply(3).show() }
    add("visible") { Wire.visible(a[0]) }
    add("calls") { Wire.readTextCalls(a[0], 7).show() }
    for (flags in 0..7) add("request") {
        val messages = listOf(Message(Role.USER, a[0]), Message(Role.ASSISTANT, "b", c.reply(3).calls), Message(Role.TOOL, a[0], callId = "c1"))
        Wire.request("m", "s", messages, flags and 1 != 0, flags and 2 != 0, flags and 4 != 0)
    }
}

private fun String.number() = toInt()

private fun String.event(open: List<Card>): ChatEvent {
    val e = split(ITEM)
    // A card that is open now, so that most events do something.
    fun card(text: String) = if (open.isEmpty()) text.toInt() else open[text.toInt() % open.size].id
    return when (e[0]) {
        "said" -> ChatEvent.Said(e[2], e[3], e[4] == "true")
        "again" -> ChatEvent.SayAgain(e[2])
        "replied" -> ChatEvent.Replied(Reply(e[2], e.drop(5).mapIndexed { i, c -> c.split('\u0002').let { ToolCall("c$i-${e[1]}", it[0], it[1]) } }, e[3], e[4].toInt()))
        "failed" -> ChatEvent.Failed(e[2])
        "no tools" -> ChatEvent.NoToolSupport
        "approve" -> ChatEvent.Approve(card(e[2]), e[3].read())
        "many" -> ChatEvent.ApproveMany(open.take(e[2].toInt()).associate { it.id to null }, open.drop(e[2].toInt()).take(1).map { it.id })
        "reject" -> ChatEvent.Reject(card(e[2]), e[3])
        "answer" -> ChatEvent.Answer(card(e[2]), e[3])
        "stop" -> ChatEvent.Stop
        "retry" -> ChatEvent.Retry
        else -> ChatEvent.Clear
    }
}

fun Answer.chat(a: List<String>) {
    var now = a[0].moment()
    val s = a[1].split(ITEM)
    val settings = ThoughtySettings(
        instructions = s[0], hiddenNotebooks = s[1].list().toSet(), quietFromHour = s[2].toInt(), quietToHour = s[3].toInt(), remindersPerDay = s[4].toInt(),
        maxSteps = s[5].toInt(), contextTokens = s[6].toInt(), turnTokens = s[7].toInt(), reviewEveryDays = s[8].toInt(), reviewHour = s[9].toInt(),
    )
    fun style(i: Int) = NotifyStyle.entries[(s[10].toInt() + i) % NotifyStyle.entries.size]
    var setup = Setup(
        listOf("Kitchen", "cup"), listOf("Pills", "apple"),
        ReminderSettings(style = style(0), rules = listOf(NotifyRule("work", "", style(1)), NotifyRule("", "home.org", style(3)))),
    )
    val count = a[2].toInt()
    var books = a.drop(3).take(count).notebooks()
    var chat = Chat()
    for (event in a.drop(3 + count)) {
        val e = event.split(ITEM)
        now = now.plusSeconds(e[1].toLong())
        if (e[0] == "notes") {
            // Another app changes a file.
            val i = e[2].toInt() % books.size
            books = books.mapIndexed { at, n -> if (at == i) Notebook(n.name, Document.parse(e[3])) else n }
            continue
        }
        if (e[0] == "old") {
            // A chat from an app version that didn't mark its turns.
            chat = chat.copy(messages = chat.messages.map { it.copy(starts = false) })
            continue
        }
        val seen = chat.messages.size
        for (card in chat.openCards) card.change?.let { c ->
            add("effect") { Effect.of(c, books, setup.reminders, now)?.let { "${it.old.show()} ${it.new.show()} ${it.isAlarm}" } }
            add("preview") { Preview.of(c)?.show() }
        }
        val sent = if (e[0] == "review") Thoughty.review(settings, books, now) else event.event(chat.openCards)
        val (next, effects) = Thoughty.step(chat, sent, books, settings, now, setup)
        chat = next
        for (effect in effects) when (effect) {
            is ChatEffect.CallModel -> add("call") { listOf(effect.system, "${effect.messages.size}", "${effect.nativeTools}").joinToString(SMALL) }
            is ChatEffect.Write -> {
                val done = effect.applied
                val shift = done.shift
                add("write") {
                    // An empty range has no place of its own.
                    val from = if (shift.from.isEmpty()) "0..0" else shift.from.show()
                    done.documents.toSortedMap().map { "${it.key} ${it.value.text}" }.joinToString(SMALL) + " ${shift.source} $from ${shift.to} ${shift.at} ${done.added}"
                }
                books = books.map { n -> done.documents[n.name]?.let { Notebook(n.name, it) } ?: n } + done.documents.toSortedMap().filterKeys { d -> books.none { it.name == d } }.map { Notebook(it.key, it.value) }
            }
            is ChatEffect.Remind -> add("remind") {
                val r = Thoughty.reminderChat(effect.reminder)
                "${effect.reminder.text} ${effect.reminder.at} ${r.id} ${r.title}"
            }
            is ChatEffect.Schedule -> {
                setup = setup.copy(tasks = setup.tasks.with(effect.change))
                add("tasks") { setup.tasks.joinToString("$ITEM") { it.show() } }
            }
        }
        add("messages") { chat.messages.drop(minOf(seen, chat.messages.size)).joinToString("$ITEM") { it.show() } }
        add("chat") {
            with(chat) { "$phase $error $steps $nextId $nativeTools $request $id $last $from ${perToken.toRawBits()} ${messages.size} $title ${reminders.map { "${it.text} ${it.at}" }}" }
        }
        add("cards") { chat.cards.joinToString("$ITEM") { it.show() } }
        add("ids") { chat.ids.map { "${it.id} ${it.ref.brief()} ${it.head} ${it.rest}" } }
    }
    for (t in Turns.of(chat)) add("turn") {
        listOf("${t.said?.text}", "${t.replies.map { it.text }}", "${t.steps.map { "${it.look.name.lowercase()} ${it.what}" }}", "${t.cards.map { it.id }} ${t.key}", t.reasoning).joinToString(SMALL)
    }
    add("last words") { Thoughty.lastWords(chat) }
    add("next review") { "${Thoughty.nextReview(settings, null, now)} ${Thoughty.nextReview(settings, chat.last, now)}" }
    add("review chat") { Thoughty.reviewChat(chat, now).let { "${it.id} ${it.kind} ${it.nativeTools} ${it.reminders.size}" } }
    setup.tasks.firstOrNull()?.let { t ->
        add("task chat") { Thoughty.taskChat(t, chat, now).let { "${it.id} ${it.kind} ${it.name} ${it.title}" } }
        add("task run") { Thoughty.runTask(t).let { "${it.text} ${it.note} ${it.review}" } }
        add("turned") { "${t.turn(false, now).next} ${t.turn(true, now).next} ${t.copy(days = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)).next}" }
    }
    for (topic in Guide.TOPICS.keys) add("help") { Guide.help(topic, setup) }
}
