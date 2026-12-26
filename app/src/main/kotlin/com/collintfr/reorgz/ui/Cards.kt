package com.collintfr.reorgz.ui

import androidx.compose.material.icons.filled.Schedule
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle

private fun titleOf(c: Change): String = plain(Document.parse(c.after.ifEmpty { c.before }).let { if (it.size() > 0) it.entry(0).title else c.target?.title.orEmpty() })

/** An old and a new value. For a new note, both are the same. */
private data class Values(val old: String, val new: String)

/** A rounded card with Thoughty's color at its edge. */
@Composable
private fun CardFrame(content: @Composable ColumnScope.() -> Unit) {
    val marks = LocalMarks.current
    Surface(
        Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerLow, border = BorderStroke(1.5.dp, marks.thoughty),
    ) { Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp), content = content) }
}

/** What happened to a suggestion or a question, in one quiet line. */
@Composable
fun ClosedCard(c: Card) {
    val marks = LocalMarks.current
    val gray = MaterialTheme.colorScheme.onSurfaceVariant
    val (icon, color, word) = when (c.status) {
        CardStatus.APPROVED -> Triple(Icons.Default.CheckCircle, marks.done, if (c.question != null) R.string.answered else if (c.draft != null) R.string.draft_saved else R.string.approved)
        CardStatus.REJECTED -> Triple(Icons.Default.Cancel, gray, R.string.rejected)
        CardStatus.CANCELED -> Triple(Icons.Default.RemoveCircleOutline, gray, R.string.canceled)
        else -> Triple(Icons.Default.History, gray, R.string.expired)
    }
    Row(Modifier.padding(vertical = 2.dp), Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(18.dp), color)
        Hint(stringResource(word) + ": " + (c.question ?: c.task?.task?.name ?: c.draft?.let { stringResource(R.string.draft_to, it.to) } ?: c.mail?.let { mailTitle(it) } ?: c.change?.let { titleOf(it) }.orEmpty()) + if (c.answer.isBlank()) "" else " (${c.answer})")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuestionCard(card: Card, onAnswer: (String) -> Unit) = CardFrame {
    var text by rememberSaveable(card.id) { mutableStateOf("") }
    Text(card.question.orEmpty(), style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (card.asks as Asks.Question).choices.forEach { c -> OutlinedButton({ onAnswer(c) }) { Text(c) } } }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.your_answer)) }, shape = RoundedCornerShape(16.dp))
    Button({ onAnswer(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.send_answer)) }
}

/** A scheduled task that Thoughty suggests. It starts to run only after the user approves it. */
@Composable
fun TaskCard(card: Card, send: (Act) -> Unit) = CardFrame {
    val change = card.task!!
    val color = if (change.removes) MaterialTheme.colorScheme.error else LocalMarks.current.thoughty
    Text(stringResource(if (change.removes) R.string.task_remove else if (change.replaces) R.string.task_change else R.string.task_new), color = color, style = MaterialTheme.typography.titleSmall)
    Text(change.task.name, style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Default.Schedule, null, Modifier.size(20.dp), color)
        Text(taskTimes(change.task), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)
    }
    if (!change.removes) Text(change.task.prompt, style = MaterialTheme.typography.bodyMedium)
    Row2 {
        Button({ send(Act.Approve(listOf(Approval(card.id, null)), emptyList())) }) { Text(stringResource(R.string.approve)) }
        OutlinedButton({ send(Act.Reject(card.id, "")) }) { Text(stringResource(R.string.reject)) }
    }
}

/** Every suggestion from one turn. Nothing changes until the user approves it. */
@Composable
fun BatchCard(cards: List<Card>, send: (Act) -> Unit) = CardFrame {
    var off by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val edits = remember { mutableStateMapOf<Int, String>() }
    val on = cards.filter { it.id !in off }
    val one = cards.size == 1
    if (!one) {
        Text(pluralStringResource(R.plurals.suggestions, cards.size, cards.size), style = MaterialTheme.typography.titleMedium)
        Hint(R.string.untick_hint)
    }
    cards.forEach { c ->
        val ticked = if (one) null else c.id !in off
        val onTick = { v: Boolean -> off = if (v) off - c.id else off + c.id }
        if (c.draft != null) DraftPart(c, ticked, onTick, edits[c.id] ?: c.draft!!.text) { edits[c.id] = it }
        else if (c.mail != null) MailPart(c, ticked, onTick)
        else ChangePart(c, ticked, onTick, edits[c.id], { v -> if (v == null) edits.remove(c.id) else edits[c.id] = v }, { why -> send(Act.Reject(c.id, why)) })
    }
    val valid = on.all { c -> edits[c.id]?.let { t -> if (c.draft != null) t.isNotBlank() else Document.parse(t).let { it.size() == 1 && it.preamble().isBlank() } } != false }
    if (!valid) Text(stringResource(if (on.any { c -> c.draft != null && edits[c.id]?.isBlank() == true }) R.string.draft_empty else R.string.edit_not_a_note), color = MaterialTheme.colorScheme.error)
    Row2 {
        Button({ send(Act.Approve(on.map { Approval(it.id, edits[it.id]) }, off.filter { id -> cards.any { it.id == id } })) }, enabled = valid && on.isNotEmpty()) {
            Text(if (one) stringResource(R.string.approve) else pluralStringResource(R.plurals.approve_changes, on.size, on.size))
        }
        OutlinedButton({ if (one) send(Act.Reject(cards[0].id, "")) else send(Act.Approve(emptyList(), cards.map { it.id })) }) { Text(stringResource(if (one) R.string.reject else R.string.reject_all)) }
    }
}

/** What a change does to a mailbox, such as "Move 3 emails to Classes/History and mark them as read". */
@Composable
private fun mailTitle(change: MailChange): String {
    val (count, folder) = change.emails.size to change.folder
    val move = when (change.read) {
        true -> R.plurals.mail_move_read
        false -> R.plurals.mail_move_unread
        null -> R.plurals.mail_move
    }
    if (folder != null) return pluralStringResource(move, count, count, folder)
    return pluralStringResource(if (change.read == true) R.plurals.mail_read else R.plurals.mail_unread, count, count)
}

/** Emails to mark or to move. The mailbox changes only after the user approves it. */
@Composable
private fun MailPart(card: Card, ticked: Boolean?, onTick: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth()) {
    val change = card.mail!!
    val title = mailTitle(change)
    var all by rememberSaveable(card.id) { mutableStateOf(false) }
    if (ticked != null) Checkbox(ticked, onTick, Modifier.semantics { contentDescription = title })
    Column(Modifier.weight(1f).padding(top = if (ticked == null) 0.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.mail_change, change.account), color = LocalMarks.current.thoughty, style = MaterialTheme.typography.titleSmall)
        if (card.why.isNotBlank()) Hint(card.why)
        Text(title, style = MaterialTheme.typography.titleMedium)
        change.emails.take(if (all) change.emails.size else FEW_EMAILS).forEach { Text("${it.from}: ${it.subject}", style = MaterialTheme.typography.bodyMedium) }
        if (!all && change.emails.size > FEW_EMAILS) TextButton({ all = true }) { Text(stringResource(R.string.mail_show_all, change.emails.size)) }
    }
}

private const val FEW_EMAILS = 5

/** A draft that the server couldn't save. Approval tries again. Only the user can send it. */
@Composable
private fun DraftPart(card: Card, ticked: Boolean?, onTick: (Boolean) -> Unit, text: String, onText: (String) -> Unit) = Row(Modifier.fillMaxWidth()) {
    val draft = card.draft!!
    if (ticked != null) Checkbox(ticked, onTick, Modifier.semantics { contentDescription = draft.subject })
    Column(Modifier.weight(1f).padding(top = if (ticked == null) 0.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.draft_new), color = LocalMarks.current.thoughty, style = MaterialTheme.typography.titleSmall)
        if (card.why.isNotBlank()) Hint(card.why)
        Text(draft.subject, style = MaterialTheme.typography.titleMedium)
        Hint(stringResource(R.string.draft_to, draft.to))
        Field(R.string.draft_text, text, lines = 4, onChange = onText)
        Hint(stringResource(R.string.draft_hint, draft.account))
    }
}

@Composable
private fun ChangePart(card: Card, ticked: Boolean?, onTick: (Boolean) -> Unit, edit: String?, onEdit: (String?) -> Unit, onReject: (String) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val reminders = ui.graph.settings.value.reminders
    val original = card.change!!
    val change = if (edit == null) original else original.copy(after = edit)
    var showOrg by rememberSaveable(card.id) { mutableStateOf(false) }
    var editing by rememberSaveable(card.id) { mutableStateOf(false) }
    var rejecting by rememberSaveable(card.id) { mutableStateOf(false) }
    var reason by rememberSaveable(card.id) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    val canEdit = change.kind == ChangeKind.CREATE || change.kind == ChangeKind.UPDATE
    val effect = remember(change, books, reminders) { runCatching { effectOf(change, books, reminders, LocalDateTime.now()) }.getOrNull() }
    Row(Modifier.fillMaxWidth()) {
        if (ticked != null) {
            val name = titleOf(change)
            Checkbox(ticked, onTick, Modifier.semantics { contentDescription = name })
        }
        Column(Modifier.weight(1f).padding(top = if (ticked == null) 0.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
            val kind = stringResource(when (change.kind) { ChangeKind.CREATE -> R.string.change_create; ChangeKind.UPDATE -> R.string.change_update; ChangeKind.MOVE -> R.string.change_move; ChangeKind.ARCHIVE -> R.string.change_archive; ChangeKind.DELETE -> R.string.change_delete })
            fun place(notebook: String, path: List<String>) = (listOf(notebook.removeSuffix(".org")) + path.map { plain(it) }).joinToString(" › ")
            val from = change.target?.let { place(it.notebook, it.path.dropLast(1)) }
            val to = place(change.notebook, change.parent?.path.orEmpty())
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(kind, color = if (change.kind == ChangeKind.DELETE) MaterialTheme.colorScheme.error else LocalMarks.current.thoughty, style = MaterialTheme.typography.titleSmall)
                    Hint(if (change.kind == ChangeKind.MOVE && from != null) stringResource(R.string.from_to, from, to) else if (change.kind == ChangeKind.CREATE) to else from ?: to)
                }
                Box {
                    Press(Icons.Default.MoreVert, R.string.more_actions) { menu = true }
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun item(label: Int, block: () -> Unit) = DropdownMenuItem({ Text(stringResource(label)) }, { menu = false; block() })
                        if (canEdit) item(if (editing) R.string.show_note else R.string.edit) { editing = !editing }
                        if (edit != null && edit != original.after) item(R.string.undo_edit) { onEdit(null); editing = false }
                        if (!editing) item(if (showOrg) R.string.hide_org else R.string.show_org) { showOrg = !showOrg }
                        item(R.string.reject_why) { rejecting = true }
                    }
                }
            }
            if (card.why.isNotBlank()) Hint(card.why)
            val preview = remember(change) { previewOf(change) }
            if (editing) Field(R.string.org_text, change.after, lines = 4, mono = true) { onEdit(it) }
            else if (preview != null) PreviewNote(preview, hideReminder = effect != null) { effect?.let { EffectText(it) } }
            if (showOrg && !editing) DiffView(change.before, if (canEdit) change.after else change.before)
            if (preview != null && preview.inside > 0) Hint(pluralStringResource(R.plurals.with_inside, preview.inside, preview.inside))
            if (rejecting) {
                OutlinedTextField(reason, { reason = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.reject_reason)) })
                Row2 { Button({ onReject(reason) }) { Text(stringResource(R.string.reject)) }; TextButton({ rejecting = false }) { Text(stringResource(R.string.cancel)) } }
            }
        }
    }
}

/** Says what the change does on the phone, such as "Adds an alarm. It rings tomorrow at 7:00." */
@Composable
private fun EffectText(effect: Effect) {
    val alarm = effect.isAlarm()
    val new = effect.new
    val head = stringResource(when {
        new == null -> if (alarm) R.string.effect_alarm_gone else R.string.effect_reminder_gone
        // A plain reminder that becomes an alarm is a new alarm for the user.
        effect.old == null || alarm && effect.old?.style != NotifyStyle.ALARM -> if (alarm) R.string.effect_alarm_new else R.string.effect_reminder_new
        else -> if (alarm) R.string.effect_alarm_changed else R.string.effect_reminder_changed
    })
    val details = mutableListOf<String>()
    val at = new?.at
    if (new != null && at == null) details += stringResource(R.string.effect_never)
    if (new != null && at != null) {
        val today = LocalDate.now()
        val clock = Notifications.clock(at)
        val day = when (at.toLocalDate()) { today -> stringResource(R.string.today_at, clock); today.plusDays(1) -> stringResource(R.string.tomorrow_at, clock); else -> stringResource(R.string.day_at, shortDay(at.toLocalDate()), clock) }
        val early = new.leads.filter { it > 0 }.map { leadName(it) }
        details += stringResource(if (alarm) R.string.effect_rings else R.string.effect_comes, (listOf(day) + early + listOfNotNull(new.repeat?.takeIf { new.days.isEmpty() || it.unit != TimeUnit.DAY || it.value != 1 }?.let { repeatText(it).lowercase() })).joinToString(", "))
        if (new.days.isNotEmpty()) { val locale = LocalConfiguration.current.locales[0]; details += stringResource(R.string.effect_days, new.days.sorted().joinToString(", ") { it.getDisplayName(TextStyle.SHORT, locale) }) }
        new.until?.let { details += stringResource(R.string.effect_until, shortDay(it)) }
        if (alarm) {
            when (val stop = new.stop) {
                StopMethod.Button -> null
                is StopMethod.Code -> stringResource(R.string.effect_stop_code, stop.name)
                is StopMethod.Items -> stringResource(R.string.effect_stop_show, stop.names.joinToString(", "))
                is StopMethod.Thing -> stringResource(R.string.effect_stop_show, thingName(stop.category))
                StopMethod.Slider -> stringResource(R.string.effect_stop_slider)
                StopMethod.Numbers -> stringResource(R.string.effect_stop_numbers)
                StopMethod.WrittenReason -> stringResource(R.string.effect_stop_reason)
            }?.let { details += it }
            val usual = LocalUi.current.graph.settings.value.reminders
            if (new.sound != usual.sound) details += stringResource(R.string.effect_sound, soundName(new.sound))
            if (new.snooze != usual.snoozeMinutes) details += if (new.snooze == 0) stringResource(R.string.effect_no_snooze) else stringResource(R.string.effect_snooze, stringResource(R.string.minutes, new.snooze))
        }
    }
    val warn = new != null && at == null
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (alarm) Icons.Default.Alarm else Icons.Default.Notifications, null, Modifier.size(20.dp), if (warn) MaterialTheme.colorScheme.error else LocalMarks.current.thoughty)
        Text(buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(head) }
            if (details.isNotEmpty()) append(" " + details.joinToString(" "))
        }, color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The note as it looks in the app. Old values are crossed out, and new ones have a color. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewNote(p: Preview, hideReminder: Boolean, effect: @Composable () -> Unit) {
    // The effect says these in words.
    val tags = if (hideReminder) p.tags.filter { it.tag !in ORG.tags } else p.tags
    val properties = p.properties.filter { it.old != it.new && !(hideReminder && it.name.startsWith("ALARM_")) }
    val colors = MaterialTheme.colorScheme
    val gone = SpanStyle(colors.error, textDecoration = TextDecoration.LineThrough)
    val new = SpanStyle(colors.onPrimaryContainer, background = colors.primaryContainer)
    fun marked(v: Values) = buildAnnotatedString {
        if (v.old == v.new) append(v.new) else {
            if (v.old.isNotEmpty()) { withStyle(gone) { append(v.old) }; append("  ") }
            if (v.new.isNotEmpty()) withStyle(new) { append(v.new) }
        }
    }
    val note = stringResource(R.string.plain_note)
    @Composable fun state(s: String?) = if (s == null) note else stateName(s)
    @Composable fun stamp(s: Timestamp?): String = s?.let { t ->
        listOfNotNull(shortDay(t.date), t.time?.let { com.collintfr.reorgz.alarm.Notifications.clock(t.date.atTime(it)) }, t.repeater?.let { repeatText(it).lowercase() }).joinToString(", ")
    }.orEmpty()
    @Composable fun line(label: Int, v: Values) { if (v.old.isNotEmpty() || v.new.isNotEmpty()) Text(buildAnnotatedString { append(stringResource(label) + ": "); append(marked(v)) }, style = MaterialTheme.typography.bodyMedium) }

    Text(marked(Values(plain(p.old.title), plain(p.new.title))), style = MaterialTheme.typography.titleMedium)
    effect()
    if (p.old.state != p.new.state || p.new.state != null) line(R.string.state, Values(state(p.old.state), state(p.new.state)))
    line(R.string.start_date, Values(stamp(p.old.start), stamp(p.new.start)))
    line(R.string.due_date, Values(stamp(p.old.due), stamp(p.new.due)))
    line(R.string.repeats_to, Values(p.old.lastDate?.let { shortDay(it) }.orEmpty(), p.new.lastDate?.let { shortDay(it) }.orEmpty()))
    line(R.string.priority, Values(p.old.priority.orEmpty(), p.new.priority.orEmpty()))
    if (tags.isNotEmpty()) Text(buildAnnotatedString {
        append(stringResource(R.string.tags) + ": ")
        tags.forEachIndexed { i, (t, side) -> if (i > 0) append("  "); when (side) { Side.SAME -> append(t); Side.REMOVED -> withStyle(gone) { append(t) }; Side.ADDED -> withStyle(new) { append(t) } } }
    }, style = MaterialTheme.typography.bodyMedium)
    properties.forEach { p -> Text(buildAnnotatedString { append("${p.name}: "); append(marked(Values(p.old.orEmpty(), p.new.orEmpty()))) }, style = MaterialTheme.typography.bodySmall) }
    // In a long note, show only the lines near a change.
    val near = p.text.indices.filter { i -> p.text.size <= 12 || p.text.all { it.side == Side.SAME } && i < 6 || (i - 1..i + 1).any { p.text.getOrNull(it)?.side.let { s -> s != null && s != Side.SAME } } }
    var last = -1
    Column { near.forEach { i ->
        if (i > last + 1) Hint("…")
        last = i
        val l = p.text[i]
        val t = l.text.trimEnd('\n', '\r')
        when (l.side) {
            Side.SAME -> Text(rich(t), style = MaterialTheme.typography.bodyMedium)
            Side.REMOVED -> Text(rich(t), color = colors.error, textDecoration = TextDecoration.LineThrough, style = MaterialTheme.typography.bodyMedium)
            Side.ADDED -> Text(rich(t), Modifier.background(colors.primaryContainer), colors.onPrimaryContainer, style = MaterialTheme.typography.bodyMedium)
        }
    }; if (last in 0 until p.text.lastIndex) Hint("…") }
}

@Composable
fun DiffView(before: String, after: String) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(8.dp), MaterialTheme.colorScheme.surfaceContainer) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(8.dp)) {
        val lines = if (before.isEmpty()) after.trimEnd().lines().map { com.collintfr.orgzly.DiffLine(Side.ADDED, it) } else diffLines(before, after)
        lines.forEach { l ->
            val (mark, color) = when (l.side) { Side.ADDED -> "+ " to colors.primary; Side.REMOVED -> "− " to colors.error; Side.SAME -> "  " to colors.onSurfaceVariant }
            Text(mark + l.text.trimEnd('\n'), Modifier.fillMaxWidth().background(if (l.side == Side.SAME) androidx.compose.ui.graphics.Color.Transparent else color.copy(alpha = 0.12f)), color, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}
