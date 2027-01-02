package com.collintfr.reorgz.ui

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.agent.Decision
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import java.time.LocalDateTime
import kotlin.math.abs

private val SIGNS = actionSigns().associateBy { it.action }

/** What the user did with one card before deciding on it. */
@Stable
private class Draftwork {
    /** The user's own text for the note or the draft. */
    var edit by mutableStateOf<String?>(null)
    var without by mutableStateOf(emptySet<CardPart>())
    /** The plan for an email, after the user changed it. */
    var plan by mutableStateOf<EmailPlan?>(null)
    /** Which note of an email card the user changes: the task or the follow-up. */
    var inside by mutableStateOf<CardPart?>(null)
    /** The lines that show everything. */
    var open by mutableStateOf(emptySet<CardPart>())
    /** The part that the user changes now. */
    var changing by mutableStateOf<CardPart?>(null)
    var details by mutableStateOf(false)
    var org by mutableStateOf(false)
    var why by mutableStateOf<String?>(null)
}

/**
 * The cards that wait for the user, as a stack with one on top. [cards] are the ones to decide, and [done] counts
 * the ones from the same requests that are decided already.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Deck(chat: String, cards: List<Card>, done: Int, onDecide: (Decision) -> Unit, onAct: (Act) -> Unit) {
    val work = remember(chat) { mutableStateMapOf<Int, Draftwork>() }
    var folded by rememberSaveable(chat) { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    // The user can look at the next card first. These went to the back.
    var later by rememberSaveable(chat) { mutableStateOf(emptyList<Int>()) }
    val sorted = cards.sortedBy { later.indexOf(it.id) }
    val top = sorted.firstOrNull() ?: return
    // The keyboard for a message needs the room.
    val isFolded = folded || WindowInsets.ime.getBottom(LocalDensity.current) > 0 && !focused
    val waiting = pluralStringResource(R.plurals.suggestions, cards.size, cards.size)
    if (isFolded) {
        Surface({ folded = false }, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(20.dp), color = LocalMarks.current.needsBack, border = BorderStroke(1.dp, LocalMarks.current.needsEdge.copy(alpha = 0.45f))) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Hand(18.dp)
                Text(waiting, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Icon(Icons.Default.ExpandLess, stringResource(R.string.show_cards))
            }
        }
        return
    }
    val under = (cards.size - 1).coerceAtMost(2)
    val border = MaterialTheme.colorScheme.outlineVariant
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).onFocusChanged { focused = it.hasFocus }) {
        for (i in under downTo 1) Surface(
            Modifier.matchParentSize().padding(start = (i * 12).dp, end = (i * 12).dp, top = 20.dp, bottom = ((under - i) * 7).dp), RoundedCornerShape(24.dp),
            if (i == 1) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerHigh, border = BorderStroke(1.dp, border),
        ) {}
        Box(Modifier.padding(bottom = (under * 7).dp)) {
            key(top.id) {
                TopCard(
                    top, work.getOrPut(top.id) { Draftwork() }, sorted, if (cards.size + done > 1) done + 1 to cards.size + done else null, work,
                    { folded = true }, { later = later - top.id + top.id }, onDecide, onAct,
                )
            }
        }
    }
}

@Composable
private fun TopCard(card: Card, w: Draftwork, all: List<Card>, place: Pair<Int, Int>?, others: Map<Int, Draftwork>, onFold: () -> Unit, onLater: () -> Unit, onDecide: (Decision) -> Unit, onAct: (Act) -> Unit) {
    val ui = LocalUi.current
    val marks = LocalMarks.current
    val colors = MaterialTheme.colorScheme
    val original = card.change
    val change = original?.let { c -> w.edit?.let { c.copy(after = it) } ?: c }
    val email = w.plan ?: card.email
    val lines = remember(change, email, card) { cardLines(if (email != null) card.copy(asks = Asks.Email(email)) else if (change == null) card else card.copy(asks = Asks.Edit(change))) }
    val isNote = (email != null && CardPart.REPLY in w.without) || w.edit?.let { t -> if (original == null) t.isNotBlank() else original.kind == ChangeKind.CREATE_NOTEBOOK || Document.parse(t).let { it.size() == 1 && it.preamble().isBlank() } } != false
    val canApprove = card.question == null && isNote && lines.any { it.part !in w.without }
    val name = nameOf(card, change)
    fun approve() = onDecide(Decision(listOf(approval(card, w)), emptyList(), name))
    fun reject() = onDecide(Decision(emptyList(), listOf(card.id), name))

    // The desktop app decides a card with one key.
    val decidesNow = card.question == null && w.why == null && w.changing == null
    SideEffect { ui.decide = if (decidesNow) { yes -> if (!yes) reject() else if (canApprove) approve() } else null }
    DisposableEffect(ui) { onDispose { ui.decide = null } }
    var menu by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    val open = all.filter { it.question == null }
    val gone = open.count { it.change?.kind == ChangeKind.DELETE }
    val trash = trashCount(open.filter { CardPart.FOLDER !in others[it.id]?.without.orEmpty() }.map { c -> others[c.id]?.plan?.let { c.copy(asks = Asks.Email(it)) } ?: c })
    val words = stringResource(R.string.all_cards, open.size)
    fun approveAll() = onDecide(Decision(open.map { c -> approval(c, others[c.id]) }, emptyList(), words))
    if (asking) Ask(stringResource(R.string.approve_all_title, open.size), listOfNotNull(pluralStringResource(R.plurals.approve_all_deletes, gone, gone).takeIf { gone > 0 }, pluralStringResource(R.plurals.approve_all_trash, trash, trash).takeIf { trash > 0 }).joinToString("\n"), R.string.approve_all_yes, { asking = false }, ::approveAll)

    // The whole card follows the finger. Right approves, and left rejects.
    var at by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val drag = rememberDraggableState { at += it }
    val reach = width * 0.35f
    Box(Modifier.fillMaxWidth().onSizeChanged { width = it.width.coerceAtLeast(1) }.draggable(drag, Orientation.Horizontal, isPhone() && card.question == null && w.changing == null, onDragStopped = {
        val goes = abs(at) > reach && (at < 0 || canApprove)
        if (goes) {
            val yes = at > 0
            animate(at, if (yes) width * 1.2f else -width * 1.2f, animationSpec = tween(160)) { x, _ -> at = x }
            if (yes) approve() else reject()
        } else animate(at, 0f) { x, _ -> at = x }
    })) {
        if (at != 0f) {
            val yes = at > 0
            val ready = abs(at) > reach && (!yes || canApprove)
            val color = if (yes) marks.done else marks.todo
            Row(Modifier.matchParentSize().clip(RoundedCornerShape(24.dp)).background(color.copy(alpha = if (ready) 0.35f else 0.12f)).padding(horizontal = 24.dp), Arrangement.spacedBy(8.dp, if (yes) Alignment.Start else Alignment.End), Alignment.CenterVertically) {
                Icon(if (yes) Icons.Default.Check else Icons.Default.Close, null, tint = color)
                Text(stringResource(if (yes) R.string.approve else R.string.reject), color = color, style = MaterialTheme.typography.titleSmall)
            }
        }
        Surface(
            Modifier.fillMaxWidth().graphicsLayer { translationX = at; rotationZ = at / width * 4 }, RoundedCornerShape(24.dp), colors.surfaceContainerLow,
            border = BorderStroke(1.dp, marks.thoughty.copy(alpha = 0.45f)), shadowElevation = 3.dp,
        ) {
            // A question can be long, so all of its card scrolls. The other cards keep their title and buttons in place.
            val isQuestion = card.question != null
            val scroll = Modifier.verticalScroll(rememberScrollState())
            Column(Modifier.heightIn(max = LocalWindowInfo.current.containerDpSize.height * 0.55f).then(if (isQuestion) scroll else Modifier).padding(top = 14.dp, bottom = 14.dp)) {
                Row(Modifier.padding(start = 18.dp, end = 6.dp)) {
                    Column(Modifier.weight(1f).padding(top = 2.dp)) {
                        Text(name, maxLines = if (isQuestion) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        aboutOf(card, change)?.let { Hint(it) }
                    }
                    if (place != null) Hint(stringResource(R.string.card_place, place.first, place.second), Modifier.padding(start = 8.dp, top = 6.dp))
                    Box {
                        IconButtonSmall(Icons.Default.MoreVert, R.string.more_actions) { menu = true }
                        Menu(menu, { menu = false }) {
                            if (all.size > 1) Item(R.string.next_card, onLater)
                            if (original != null && lines.none { it.part == CardPart.WHOLE && it.action in WHOLE_ONLY }) Item(if (w.org) R.string.show_note else R.string.edit_org) { w.org = !w.org }
                            if (email != null) Item(R.string.email_folder) { w.changing = CardPart.FOLDER }
                            if (email != null) Item(R.string.show_contact) { ui.run { ui.ask { ui.go(Place.Person(ui.graph.thoughty.contactFor(nameIn(email.email.from), email.address))) } } }
                            if (w.edit != null || w.plan != null || w.without.isNotEmpty()) Item(R.string.undo_edit) { w.edit = null; w.plan = null; w.without = emptySet(); w.org = false }
                            if (card.question == null) Item(R.string.ask_thoughty) { ui.about = listOf(About.Card(card.id, name)); ui.typeNow = true }
                            if (card.question == null) Item(R.string.reject_why) { w.why = "" }
                            if (open.size > 1) {
                                Item(stringResource(R.string.approve_all, open.size)) { if (gone + trash > 0) asking = true else approveAll() }
                                Item(stringResource(R.string.reject_all_cards, open.size)) { onDecide(Decision(emptyList(), open.map { it.id }, words)) }
                            }
                        }
                    }
                    IconButtonSmall(Icons.Default.ExpandMore, R.string.hide_cards, onFold)
                }
                Column((if (isQuestion) Modifier else Modifier.weight(1f, fill = false).then(scroll)).padding(start = 10.dp, end = 10.dp, top = 6.dp), Arrangement.spacedBy(2.dp)) {
                    if (card.question != null) Answers(card) { onAct(Act.Answer(card.id, it)) }
                    else if (w.org && change != null) Box(Modifier.padding(horizontal = 8.dp)) { SoftField(change.after, label = R.string.org_text, lines = 4, mono = true) { w.edit = it } }
                    else if (change?.kind == ChangeKind.CREATE_NOTEBOOK) NotebookLines(change, lines, w)
                    else if (change != null) NoteLines(change, lines, w, ui)
                    else if (email != null) lines.forEach { l -> EmailLine(email, l, w) }
                    else lines.forEach { l -> OtherLine(card, l, w) }
                    if (!isNote) Trouble(if (original == null) R.string.draft_empty else R.string.edit_not_a_note, Modifier.padding(horizontal = 8.dp))
                    if (card.question == null) Details(card, change, w)
                }
                w.why?.let { why ->
                    Column(Modifier.padding(horizontal = 18.dp)) {
                        SoftField(why, Modifier.padding(vertical = 8.dp), hint = R.string.reject_reason) { w.why = it }
                        Row2 { Button({ onAct(Act.Reject(card.id, why)) }) { Text(stringResource(R.string.reject)) }; Cancel { w.why = null } }
                    }
                } ?: if (card.question == null) Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp), Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(::reject, Modifier.weight(1f)) { Icon(Icons.Default.Close, null, Modifier.padding(end = 6.dp).size(18.dp)); Text(stringResource(R.string.reject)) }
                    Button(::approve, Modifier.weight(1f), enabled = canApprove) { Icon(Icons.Default.Check, null, Modifier.padding(end = 6.dp).size(18.dp)); Text(stringResource(R.string.approve)) }
                } else Spacer(Modifier)
            }
        }
    }
    val entry = remember(change?.after) { change?.let { Document.parse(it.after) }?.takeIf { it.size() > 0 }?.entry(0) }
    if (email != null) {
        val note = when (w.inside) { CardPart.TASK -> email.task; CardPart.FOLLOW_UP -> email.followUp; else -> null }
        val inside = remember(note?.after) { note?.let { Document.parse(it.after) }?.takeIf { it.size() > 0 }?.entry(0) }
        if (w.changing == CardPart.FOLDER) FolderSheet(email.folder.orEmpty(), all.mapNotNull { it.email?.folder }, { w.changing = null }) { f -> w.plan = email.copy(folder = f); w.without -= CardPart.FOLDER; w.changing = null }
        else if (inside != null) Changing(inside, w) { f ->
            val new = note!!.copy(after = Document.parse(note.after).replace(0, f(inside)).text())
            w.plan = if (w.inside == CardPart.TASK) email.copy(task = new) else email.copy(followUp = new)
            w.without -= setOfNotNull(w.inside)
            w.changing = null
        }
    }
    if (entry != null) Changing(entry, w) { f -> w.edit = Document.parse(change!!.after).replace(0, f(entry)).text(); w.without -= setOfNotNull(w.changing); w.changing = null }
}

/** Changes to a note that replace all of it. They have no org text to edit. */
private val WHOLE_ONLY = setOf(Action.MOVE, Action.ARCHIVE, Action.DELETE)

private fun approval(card: Card, w: Draftwork?) = Approval(card.id, w?.edit, w?.without.orEmpty().toList(), w?.plan)

@Composable
private fun IconButtonSmall(icon: androidx.compose.ui.graphics.vector.ImageVector, label: Int, onClick: () -> Unit) =
    androidx.compose.material3.IconButton(onClick, Modifier.size(36.dp)) { Icon(icon, stringResource(label), Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant) }

/** What the card is about, in a few words. */
@Composable
private fun nameOf(card: Card, change: Change?): String = when {
    change != null -> titleOf(change)
    card.email != null -> card.email!!.email.subject
    card.draft != null -> card.draft!!.subject
    card.task != null -> card.task!!.task.name
    card.mail != null -> card.mail!!.emails.singleOrNull()?.subject ?: pluralStringResource(R.plurals.emails, card.mail!!.emails.size, card.mail!!.emails.size)
    else -> card.question.orEmpty()
}

private fun place(notebook: String, path: List<String>) = (listOf(notebook.removeSuffix(".org")) + path.map { plain(it) }).joinToString(" › ")

@Composable
private fun aboutOf(card: Card, change: Change?): String? = when {
    change?.kind == ChangeKind.CREATE || change?.kind == ChangeKind.CREATE_NOTEBOOK -> null
    change != null -> change.target?.let { place(it.notebook, it.path.dropLast(1)) }
    card.email != null -> card.email!!.let { nameIn(it.email.from) + if (it.isImportant) " · " + stringResource(R.string.important) else "" }
    card.draft != null -> stringResource(R.string.draft_to, card.draft!!.to)
    card.mail != null -> card.mail!!.emails.singleOrNull()?.from ?: card.mail!!.account
    else -> null
}

/** One action: its sign, and what it does. A tap opens its choices or shows all of it. */
@Composable
private fun LineRow(line: Line, w: Draftwork, onChange: (() -> Unit)?, canLeaveOut: Boolean = true, changes: List<Pair<Int, () -> Unit>> = listOfNotNull(onChange?.let { R.string.change_line to it }), more: (@Composable ColumnScope.() -> Unit)? = null, text: @Composable () -> AnnotatedString) {
    val sign = SIGNS.getValue(line.action)
    val color = sign.shade.color(LocalMarks.current.dark)
    val isOut = line.part in w.without
    val isOpen = line.part in w.open
    var menu by remember { mutableStateOf(false) }
    val tap = if (more != null && !isOut) ({ w.open = if (isOpen) w.open - line.part else w.open + line.part }) else if (canLeaveOut) ({ menu = true }) else null
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (tap != null) Modifier.clickable(onClick = tap) else Modifier).padding(horizontal = 8.dp, vertical = 5.dp)) {
        Row(Modifier.alpha(if (isOut) 0.5f else 1f), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).background(color.copy(alpha = 0.16f), CircleShape), Alignment.Center) { Text(sign.emoji, style = MaterialTheme.typography.bodyMedium) }
            Column(Modifier.weight(1f)) {
                Text(text(), textDecoration = if (isOut) TextDecoration.LineThrough else null, maxLines = if (more != null && !isOpen) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                if (isOut) Hint(R.string.line_left_out)
            }
            if (more != null && !isOut) Icon(if (isOpen) Icons.Default.ExpandLess else Icons.Default.ExpandMore, stringResource(if (isOpen) R.string.show_less else R.string.show_more), Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (more != null && isOpen && !isOut) Column(Modifier.padding(start = 44.dp, top = 6.dp)) {
            more()
            if (canLeaveOut) Row {
                if (onChange != null) TextButton(onChange) { Text(stringResource(R.string.change_line)) }
                TextButton({ w.without += line.part }) { Text(stringResource(R.string.leave_out)) }
            }
        }
        Menu(menu, { menu = false }) {
            changes.forEach { (label, act) -> Item(label, act) }
            if (isOut) Item(R.string.put_back) { w.without -= line.part } else Item(R.string.leave_out) { w.without += line.part }
        }
    }
}

/** The lines for a change to a note. */
@Composable
private fun NoteLines(change: Change, lines: List<Line>, w: Draftwork, ui: Ui) {
    val books by ui.graph.notes.notebooks.collectAsState()
    val reminders = ui.graph.settings.value.reminders
    val kept = remember(change, w.without) { withoutLines(change, w.without.toList()) }
    val effect = remember(kept, books, reminders) { runCatching { effectOf(kept, books, reminders, LocalDateTime.now()) }.getOrNull() }
    val full = remember(change, books, reminders) { runCatching { effectOf(change, books, reminders, LocalDateTime.now()) }.getOrNull() }
    val p = remember(change) { previewOf(change) } ?: return
    val isNew = change.kind == ChangeKind.CREATE
    val to = place(change.notebook, change.parent?.path.orEmpty())
    @Composable fun day(label: Int, old: Timestamp?, new: Timestamp?) = buildAnnotatedString {
        append(stringResource(label) + ": ")
        append(marked(if (isNew) "" else old?.let { stampText(it.copy(repeater = null)) }.orEmpty(), new?.let { stampText(it.copy(repeater = null)) }.orEmpty()).let { if (isNew) AnnotatedString(it.text) else it })
    }
    @Composable fun values(old: String, new: String) = if (isNew) AnnotatedString(new) else marked(old, new)
    lines.forEach { l ->
        // A tap on the text shows all of it. The other parts open the sheet that the note itself uses.
        val onChange = if (l.part == CardPart.WHOLE || l.part == CardPart.STATE || l.part == CardPart.PROPERTIES || l.part == CardPart.PRIORITY) null else ({ w.changing = l.part })
        if (l.part == CardPart.TEXT) LineRow(l, w, onChange, more = { TextChange(p.text) }) {
            rich((p.text.firstOrNull { it.side == Side.ADDED && it.text.isNotBlank() } ?: p.text.firstOrNull { it.text.isNotBlank() })?.text.orEmpty().trim(), showAddress = true)
        } else LineRow(l, w, onChange, canLeaveOut = l.part != CardPart.WHOLE) {
            when (l.part) {
                CardPart.WHOLE -> AnnotatedString(when (change.kind) {
                    ChangeKind.CREATE -> stringResource(if (l.action == Action.TASK) R.string.line_task else R.string.line_note, to)
                    ChangeKind.CREATE_NOTEBOOK -> stringResource(R.string.new_notebook)
                    ChangeKind.MOVE -> stringResource(R.string.line_move, change.target?.let { place(it.notebook, it.path.dropLast(1)) }.orEmpty(), to)
                    ChangeKind.ARCHIVE -> stringResource(R.string.change_archive)
                    ChangeKind.DELETE -> stringResource(R.string.change_delete)
                    ChangeKind.UPDATE -> stringResource(R.string.change_update)
                } + if (p.inside > 0) ". " + pluralStringResource(R.plurals.with_inside, p.inside, p.inside) else "")
                CardPart.TITLE -> values(plain(p.old.title), plain(p.new.title))
                CardPart.STATE -> values(p.old.state?.let { stateName(it) } ?: stringResource(R.string.plain_note), p.new.state?.let { stateName(it) } ?: stringResource(R.string.plain_note))
                CardPart.START -> day(R.string.start_date, p.old.start, p.new.start)
                CardPart.DUE -> day(R.string.due_date, p.old.due, p.new.due)
                CardPart.REPEAT -> {
                    @Composable fun turns(f: Face) = listOfNotNull((f.due?.repeater ?: f.start?.repeater)?.let { repeatText(it) }, f.lastDate?.let { stringResource(R.string.effect_until, shortDay(it)) }).joinToString(", ")
                    values(turns(p.old), turns(p.new))
                }
                CardPart.ALARM -> (full ?: effect)?.let { effectText(it) } ?: buildAnnotatedString {
                    append(stringResource(R.string.alarm) + ": ")
                    append(p.properties.filter { it.old != it.new }.joinToString(", ") { "${it.name.removePrefix("ALARM_").lowercase()} ${it.new.orEmpty()}" })
                }
                CardPart.PRIORITY -> buildAnnotatedString { append(stringResource(R.string.priority) + ": "); append(values(p.old.priority.orEmpty(), p.new.priority.orEmpty())) }
                CardPart.TAGS -> buildAnnotatedString {
                    append(stringResource(R.string.tags) + ": ")
                    p.tags.filter { it.tag !in ORG.tags }.forEachIndexed { i, (t, side) -> if (i > 0) append("  "); append(if (side == Side.SAME) AnnotatedString(t) else if (side == Side.ADDED) values("", t) else marked(t, "")) }
                }
                CardPart.PROPERTIES -> buildAnnotatedString {
                    p.properties.filter { it.old != it.new && !it.name.startsWith("ALARM_") }.forEachIndexed { i, x -> if (i > 0) append("\n"); append("${x.name}: "); append(values(x.old.orEmpty(), x.new.orEmpty())) }
                }
                else -> AnnotatedString("")
            }
        }
    }
    // A date alone can bring a reminder. It goes away with the date.
    if (effect != null && lines.none { it.part == CardPart.ALARM }) LineRow(Line(if (effect.isAlarm()) Action.ALARM else Action.REMINDER, CardPart.WHOLE), w, null, canLeaveOut = false) { effectText(effect) }
}

/** A new notebook, and each note that comes with it. */
@Composable
private fun NotebookLines(change: Change, lines: List<Line>, w: Draftwork) {
    val doc = remember(change) { Document.parse(change.after) }
    val count = doc.size()
    lines.forEach { l -> LineRow(l, w, null, canLeaveOut = false) { AnnotatedString(if (count == 0) stringResource(R.string.line_notebook) else pluralStringResource(R.plurals.line_notebook_notes, count, count)) } }
    for (i in 0 until count) {
        val e = doc.entry(i)
        val dates = entryNote(e)
        Box(Modifier.padding(start = ((e.level - 1).coerceAtMost(4) * 18).dp)) {
            LineRow(Line(if (e.state != null && !e.isDone) Action.TASK else Action.NEW_NOTE, CardPart.WHOLE), w, null, canLeaveOut = false) {
                buildAnnotatedString { append(plain(e.title)); if (dates.isNotEmpty()) append("\n" + dates) }
            }
        }
    }
}

/** The lines for a draft, a scheduled task or a change to email. */
@Composable
private fun OtherLine(card: Card, l: Line, w: Draftwork) {
    val (draft, task, mail) = Triple(card.draft, card.task, card.mail)
    when {
        draft != null -> {
            val text = w.edit ?: draft.text
            LineRow(l, w, null, canLeaveOut = false, more = { SoftField(text, label = R.string.draft_text, lines = 4) { w.edit = it }; Hint(stringResource(R.string.draft_hint, draft.account), Modifier.padding(top = 8.dp)) }) {
                AnnotatedString(if (l.part in w.open) stringResource(R.string.line_draft) else stringResource(R.string.line_reply, text.lineSequence().filter { it.isNotBlank() }.joinToString(" ")))
            }
        }
        task != null -> {
            LineRow(l, w, null, canLeaveOut = false) { AnnotatedString(stringResource(if (task.removes) R.string.task_remove else if (task.replaces) R.string.task_change else R.string.task_new) + "\n" + taskTimes(task.task)) }
            if (!task.removes) Text(task.task.prompt, Modifier.padding(start = 52.dp, end = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyMedium)
        }
        mail != null -> LineRow(l, w, null) { AnnotatedString(if (l.part == CardPart.FOLDER) folderText(l, mail.folder.orEmpty()) else stringResource(if (mail.read == true) R.string.line_read else R.string.line_unread)) }
    }
}

/** One line of the card for an email. */
@Composable
private fun EmailLine(plan: EmailPlan, l: Line, w: Draftwork) {
    @Composable fun note(change: Change?, label: Int) {
        val e = remember(change?.after) { change?.let { Document.parse(it.after) }?.takeIf { it.size() > 0 }?.entry(0) } ?: return
        fun part(part: CardPart) = { w.inside = l.part; w.changing = part }
        LineRow(l, w, null, changes = listOf(R.string.change_title to part(CardPart.TITLE), R.string.change_dates to part(CardPart.DUE), R.string.change_text to part(CardPart.TEXT))) {
            AnnotatedString(listOf(stringResource(label, plain(e.title)), entryNote(e)).filter { it.isNotEmpty() }.joinToString("\n"))
        }
    }
    when (l.part) {
        CardPart.REPLY -> {
            val text = w.edit ?: plan.reply?.text.orEmpty()
            LineRow(l, w, null, more = { SoftField(text, label = R.string.draft_text, lines = 4) { w.edit = it }; Hint(stringResource(R.string.reply_hint, plan.account), Modifier.padding(top = 8.dp)) }) {
                val start = if (l.part in w.open) stringResource(R.string.reply) else stringResource(R.string.reply_start, text.lineSequence().filter { it.isNotBlank() }.joinToString(" "))
                // The sender can ask for the answer at any address, so you see it if it isn't theirs.
                val other = plan.reply?.to?.takeIf { !it.contains(plan.address, ignoreCase = true) }
                AnnotatedString(if (other == null) start else stringResource(R.string.reply_elsewhere, other) + "\n" + start)
            }
        }
        CardPart.TASK -> note(plan.task, R.string.line_email_task)
        CardPart.FOLLOW_UP -> note(plan.followUp, R.string.line_follow_up)
        CardPart.FOLDER -> LineRow(l, w, { w.changing = CardPart.FOLDER }) { AnnotatedString(folderText(l, plan.folder.orEmpty())) }
        else -> LineRow(l, w, null) { AnnotatedString(stringResource(if (plan.read == true) R.string.line_read else R.string.line_unread)) }
    }
}

@Composable
private fun folderText(l: Line, folder: String) = when (l.action) {
    Action.DELETE -> stringResource(R.string.line_trash)
    Action.ARCHIVE -> stringResource(R.string.line_archive)
    else -> stringResource(R.string.line_file, folder)
}

/** The name in "Ana Lopez <ana@example.com>". */
private fun nameIn(from: String) = from.substringBefore('<').trim().trim('"').ifEmpty { from }

/** Picks where an email goes: a folder from the other cards, or any other one. */
@Composable
private fun FolderSheet(now: String, others: List<String>, onClose: () -> Unit, onSave: (String) -> Unit) = Sheet(stringResource(R.string.email_folder), onClose) {
    var name by remember { mutableStateOf(now) }
    Chips { (others + usualFolders()).distinct().forEach { f -> Choice(name == f, f) { name = f } } }
    SoftField(name, label = R.string.folder) { name = it }
    Hint(R.string.folder_hint)
    WideButton(R.string.use_folder, name.isNotBlank()) { onSave(name.trim()) }
}

/** Why Thoughty suggests it, the emails it is about, and the exact change to the file. */
@Composable
private fun Details(card: Card, change: Change?, w: Draftwork) {
    val mail = card.mail
    val diff = change?.takeIf { it.before != it.after || it.before.isNotEmpty() }
    val email = card.email
    if (card.why.isBlank() && mail == null && email == null && diff == null) return
    Row(Modifier.clip(RoundedCornerShape(14.dp)).clickable { w.details = !w.details }.padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Hint(R.string.details)
        Icon(if (w.details) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (w.details) Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp)) {
        if (card.why.isNotBlank()) Hint(card.why)
        if (email != null) {
            Hint(listOfNotNull(email.email.from, email.date?.let { shortTime(it) }, email.account).joinToString(" · "))
            Text(email.text.trim(), style = MaterialTheme.typography.bodyMedium)
        }
        mail?.emails?.forEach { Text("${it.from}: ${it.subject}", style = MaterialTheme.typography.bodyMedium) }
        if (diff != null) {
            val canEdit = diff.kind == ChangeKind.CREATE_NOTEBOOK || diff.kind == ChangeKind.CREATE || diff.kind == ChangeKind.UPDATE
            DiffView(diff.before, if (canEdit) withoutLines(diff, w.without.toList()).after else diff.before)
        }
    }
}

/** The answers to pick from, one in each row. The last row is for the user's own words. */
@Composable
private fun Answers(card: Card, onAnswer: (String) -> Unit) = Column(Modifier.padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp)) {
    var text by rememberSaveable(card.id) { mutableStateOf("") }
    val choices = (card.asks as Asks.Question).choices
    choices.forEachIndexed { i, c ->
        Surface({ onAnswer(c) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) { Number(i + 1); Text(c, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium) }
        }
    }
    SoftField(
        text, hint = if (choices.isEmpty()) R.string.your_answer else R.string.other_answer, start = if (choices.isEmpty()) null else ({ Number(choices.size + 1) }),
        end = if (text.isBlank()) null else ({ FilledIconButton({ onAnswer(text.trim()) }, Modifier.size(36.dp)) { Icon(Icons.Default.ArrowUpward, stringResource(R.string.send_answer), Modifier.size(20.dp)) } }),
    ) { text = it }
}

@Composable
private fun Number(n: Int) = Box(Modifier.size(26.dp).background(LocalMarks.current.thoughty.copy(alpha = 0.16f), CircleShape), Alignment.Center) { Text("$n", style = MaterialTheme.typography.labelLarge) }

/** The sheet for the part that the user changes. */
@Composable
private fun Changing(entry: Entry, w: Draftwork, onSave: ((Entry) -> Entry) -> Unit) {
    val close = { w.changing = null }
    when (w.changing) {
        CardPart.START, CardPart.DUE, CardPart.REPEAT -> WhenSheet(entry, close, onSave)
        CardPart.ALARM -> AlarmSheet(entry, close, onSave)
        CardPart.TAGS -> TagSheet(entry.tags, close) { tags -> onSave { it.withTags(tags) } }
        CardPart.TITLE, CardPart.TEXT -> {
            val isTitle = w.changing == CardPart.TITLE
            var words by remember { mutableStateOf(if (isTitle) entry.title else entry.text) }
            Sheet(stringResource(if (isTitle) R.string.title else R.string.draft_text), close) {
                SoftField(words, label = if (isTitle) R.string.title else R.string.draft_text, lines = if (isTitle) 1 else 6) { words = it }
                WideButton(R.string.use_text, words.isNotBlank()) { onSave { if (isTitle) it.withTitle(words.trim()) else it.withText(words) } }
            }
        }
        else -> Unit
    }
}

/** Says what the user decided just now, and lets them take it back for a moment. */
@Composable
fun JustDecided(decision: Decision, onUndo: () -> Unit) = Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Hint(stringResource(if (decision.approve.isEmpty()) R.string.rejected else R.string.approved) + ": " + decision.name, Modifier.weight(1f))
    TextButton(onUndo) { Text(stringResource(R.string.undo)) }
}
