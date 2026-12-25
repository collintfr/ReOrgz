import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.core.recognition.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

// Answers the cases about the smaller parts of :core. compare/src/parts.rs does the same with the Rust copy.

private const val ITEM = '\u0001'

fun Answer.colors(a: Int, b: Int) {
    add("hue") { Palette.hue(a) }
    add("contrast") { Palette.contrast(a, b).toRawBits() }
    add("beside") { Palette.thoughtyBeside(a).let { "${it.on(true)} ${it.on(false)}" } }
    add("fixed") {
        with(Palette) {
            (listOf(todo, otherState, done, late, thoughty, thoughtySpare, fresh, lateBack, lateRow, selected, alongside) + notebooks.values).map { "${it.dark} ${it.light}" } +
                listOf(delete, onDelete, archive, onArchive) + notebooks.keys
        }
    }
}

fun Answer.sync(a: List<String>) {
    add("conflict") { SyncPlan.conflictOf(a[0]).show() }
    val actions = mutableListOf<FileAction>()
    for (shared in listOf(null, Shared("a", "1"))) for (here in listOf(null, "a", "b")) for (there in listOf(null, "1", "2")) actions += SyncPlan.decide(shared, here, there)
    add("plan") { actions.map { it.name.lowercase() } }
    val chosen = a[1].list().map { FileAction.entries[it.toInt()] }
    add("mistake") { SyncPlan.looksLikeMistake(chosen) }
    var health = Health()
    var now = 1_000_000L
    for (step in a.drop(2)) {
        val s = step.split(ITEM)
        now += s[0].toLong()
        val outcome = if (s[1] == "4") Outcome.Success else Outcome.Failed(Failure.entries[s[1].toInt()], s[2], s[3].read()?.toLong())
        health = health.after(outcome, now, s[4].toInt() / 100.0)
        val later = now + s[5].toLong()
        add("health") {
            with(health) {
                listOf(
                    "$failures ${failingSince?.toString().show()} $nextTry ${lastSuccess?.toString().show()} ${lastFailure?.name?.lowercase().show()} $detail",
                    Trigger.entries.map { mayRun(it, later) }, notice(later).name.lowercase(),
                ).joinToString("$ITEM")
            }
        }
    }
}

fun Answer.update(answer: String, current: String) {
    add("update") {
        try { Updates.find(answer, current)?.let { listOf(it.version, it.notes, it.url, "${it.size}", it.sha256).joinToString("$ITEM") }.show() } catch (e: IllegalArgumentException) { "unreadable" }
    }
    add("newer") { Updates.isNewer(answer, current) }
}

private fun String.proof(): Proof = split('\u0003').let {
    when (it[0]) {
        "pressed" -> Proof.Pressed
        "scanned" -> Proof.Scanned(it[1])
        "seen" -> Proof.Seen(it[1])
        "items" -> Proof.SeenItems(it.drop(1).toSet())
        "slider" -> Proof.SliderMatched
        "numbers" -> Proof.NumbersTapped
        else -> Proof.ReasonWritten
    }
}

private fun String.rings(base: LocalDateTime) = split('\u0002').filter { it.isNotEmpty() }.map { r ->
    val p = r.split('\u0003')
    val at = base.plusMinutes(p[2].toLong())
    Ring(EntryRef("a.org", listOf(p[0])), DateKind.entries[p[1].toInt()], at, at, false, NotifyStyle.entries[p[3].toInt()], StopMethod.parse(p[4]) ?: StopMethod.Button, snoozeMinutes = p[5].toInt())
}

private fun Ring.brief() = "${ref.title} ${kind.ordinal} $at ${style.name.lowercase()} ${stop.text}"

fun Answer.ringing(a: List<String>) {
    val base = a[0].moment()
    val w = a[1].split(' ')
    val ways = WaysOut(slider = w[0] == "true", numbers = w[1] == "true", reason = w[2] == "true")
    add("offered") { ways.offered.map { it.text } }
    val nag = w[3].toInt()
    var state = AlarmState(base)
    var now = base
    for (event in a.drop(3)) {
        val e = event.split(ITEM)
        now = now.plusMinutes(e[1].toLong())
        val key = EntryRef("a.org", listOf(e[2])).handle + (e[3].ifEmpty { "0" })
        val before = state
        val (next, effects) = Alarms.step(state, when (e[0]) {
            "changed" -> AlarmEvent.Changed { after -> e[4].rings(base).filter { it.at > after } }
            "tick" -> AlarmEvent.Tick
            "snooze" -> AlarmEvent.Snooze
            "stop" -> AlarmEvent.Stop(e[4].proof())
            "quiet" -> AlarmEvent.AskQuiet
            "seen" -> AlarmEvent.Seen(key)
            else -> AlarmEvent.SnoozeNotification(key, e[4].toInt())
        }, now, nag, ways)
        state = next
        if (e[0] == "stop") before.ringing?.let { r ->
            add("stop") { "${r.stop.usesCamera} ${r.stop.isOnPhone(listOf("Kitchen"), listOf("pills", "Vitamins"))}" }
        }
        add("effects") {
            effects.map {
                when (it) {
                    is AlarmEffect.StartRinging -> "start ${it.ring.brief()}"
                    AlarmEffect.StopRinging -> "stop"
                    is AlarmEffect.GoQuiet -> "quiet ${it.seconds}"
                    is AlarmEffect.Notify -> "notify ${it.ring.brief()}"
                    is AlarmEffect.ShowMissed -> "missed ${it.ring.brief()}"
                    is AlarmEffect.Remove -> "remove ${it.key}"
                }
            }
        }
        add("state") {
            with(state) {
                fun List<Later>.show() = map { "${it.at} ${it.ring.brief()}" }
                listOf(handled, planned.map { it.brief() }, snoozed.show(), nagging.show(), ringing?.brief(), waiting.map { it.brief() }, quietUsed, Alarms.nextWake(state)).joinToString("$ITEM")
            }
        }
    }
    var slider = SliderTask(a[2].length, 3)
    for (c in a[2]) slider = slider.release(c.code % 8, c.code % 5)
    var numbers = NumbersTask(listOf(2, 1, 3))
    for (c in a[2]) numbers = numbers.tap(c.code % 5)
    add("tasks") { "${slider.target} ${slider.left} ${slider.isDone} ${numbers.next} ${numbers.isDone}" }
}

fun Answer.label(a: List<String>) {
    val frames = a.map { LabelText.tokens(it.list()) }
    add("tokens") { frames.map { it.toList() } }
    val keywords = LabelText.selectKeywords(frames)
    add("keywords") { "$keywords ${LabelText.isUsable(keywords)}" }
    for (known in listOf(keywords, frames[0].toList())) for (frame in frames) add("verify") { LabelText.verify(known, frame).let { "${it.matched} ${it.verified}" } }
}

fun Answer.confirm(a: List<String>) {
    val c = ObjectConfirmation(if (a[0] == "0") ObjectConfirmation.COCO_POLICY else ObjectConfirmation.LABEL_TEXT_POLICY)
    var at = 0L
    for (step in a.drop(1)) {
        val (gap, confidence) = step.split(ITEM)
        at += gap.toLong()
        add("seen") { "${c.observe(confidence.read()?.let { it.toInt() / 100f }, at)} ${c.progress.toRawBits()}" }
    }
}

fun Answer.reason(text: String, english: Boolean, min: Int) {
    add("reason") {
        val r = WrittenReason.validate(text, if (english) Locale.ENGLISH else Locale.GERMAN, min)
        "${r.wordCount} " + r.issues.map {
            when (it) {
                is WrittenReason.Issue.TooShort -> "too_short ${it.wordCount}"
                is WrittenReason.Issue.TooLong -> "too_long ${it.wordCount}"
                WrittenReason.Issue.TooRepetitive -> "too_repetitive"
                is WrittenReason.Issue.OverusedWord -> "overused_word ${it.word}"
                WrittenReason.Issue.RepeatedPhrases -> "repeated_phrases"
                WrittenReason.Issue.TooFewSentences -> "too_few_sentences"
                WrittenReason.Issue.UnreadableWords -> "unreadable_words"
                WrittenReason.Issue.NotProse -> "not_prose"
                WrittenReason.Issue.FillerText -> "filler_text"
            }
        }
    }
}
