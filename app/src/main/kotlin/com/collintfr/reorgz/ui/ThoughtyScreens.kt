package com.collintfr.reorgz.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.InfiniteTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.data.Secrets
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.launch

/** A message on its way, and the chat that it comes after. */
private data class Sent(val words: String, val over: List<Message>, val again: Boolean)

/** Further than any message is long, so the list stops at its end. */
private const val FAR = 1_000_000

@Composable
fun ThoughtyScreen() {
    val ui = LocalUi.current
    val link by ui.graph.thoughty.data.collectAsState()
    val problem by ui.graph.thoughty.problem.collectAsState()
    val chat = link.state.chat
    val typing by ui.graph.thoughty.typing.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val list = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    val all = remember(chat) { chatTurns(chat) }
    val busy = chat.phase == Phase.THINKING
    val ready = settings.server.isNotBlank()
    // The message on its way to the server. The chat can come back before the request ends, so show only one of the two.
    var sent by remember { mutableStateOf<Sent?>(null) }
    val sending = sent?.takeIf { it.over == chat.messages }

    fun send(act: Act, onDone: () -> Unit = {}) {
        val before = ui.graph.notes.undoCount.value
        ui.act(act) {
            onDone()
            if (act is Act.Approve && ui.graph.notes.undoCount.value > before) ui.sayWithUndo(R.string.changes_saved)
        }
    }
    /** Sends a message. If that fails, the words come back into the box. */
    fun say(words: String, again: Boolean = false) {
        follow = true
        sent = Sent(words, chat.messages, again)
        ui.run {
            try { ui.graph.thoughty.act(if (again) Act.SayAgain(words) else Act.Say(words)) } catch (e: LinkFailure) { if (text.isBlank()) { text = words; editing = again }; if (ui.graph.thoughty.problem.value == null) ui.tell(ui.graph.explain(e)) } finally { sent = null }
        }
    }
    fun type() = scope.launch { withFrameNanos { }; runCatching { focus.requestFocus() }; keyboard?.show() }
    fun newChat() { editing = false; follow = true; ui.act(Act.NewChat); scope.launch { drawer.close() }; if (ready) type() }

    val shown = remember(typing, chat.id, chat.messages.size) { if (typing.chat == chat.id && typing.after == chat.messages.size) visibleText(typing.text) else "" }
    val turns = if (sending?.again == true) all.dropLast(1) else all
    val hello = !ready || turns.isEmpty() && sending == null
    val failed = chat.phase == Phase.FAILED && sending == null
    val end = listOf(hello, sending != null, failed).count { it } + turns.size - 1
    LaunchedEffect(list) { snapshotFlow { list.isScrollInProgress }.collect { moving -> if (!moving) follow = !list.canScrollForward } }
    LaunchedEffect(ui.typeNow) { if (ui.typeNow) { ui.typeNow = false; if (ready) type() } }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer({ PastChats(chat.id, ::newChat, { scope.launch { drawer.snapTo(DrawerValue.Closed); ui.go(Place.Tasks) } }) { id -> editing = false; follow = true; ui.act(Act.OpenChat(id)); scope.launch { drawer.close() } } }, drawerState = drawer) {
        Page(
            if (chat.kind == ChatKind.TASK || chat.kind == ChatKind.MAIL) chat.name else stringResource(when (chat.kind) { ChatKind.USER -> R.string.thoughty; ChatKind.REVIEW -> R.string.review_chat; else -> R.string.reminder_chat }), lead = { Press(Icons.Default.Menu, R.string.past_chats) { keyboard?.hide(); scope.launch { drawer.open() } } },
            actions = {
                if (turns.isNotEmpty()) Press(Icons.Default.EditNote, R.string.new_chat) { newChat() }
                Press(Icons.Default.Settings, R.string.thoughty_settings) { ui.go(Place.ThoughtySetup) }
            },
            // The box sits in the page's bottom slot, so a short message never covers it.
            bottom = {
                Column(Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
                    val trouble = problem?.let { ui.graph.explain(it) } ?: link.state.problem.takeIf { it.isNotBlank() }?.let { stringResource(R.string.server_no_git) }
                    if (ready && trouble != null) Text(trouble, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (chat.from > 0) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Hint(R.string.chat_long, Modifier.weight(1f))
                        TextButton({ newChat() }) { Text(stringResource(R.string.new_chat)) }
                    }
                    InputBox(text, { text = it }, focus, ready && sent == null, busy, editing, { editing = false; text = "" }, { send(Act.Stop) }) {
                        val (words, again) = text to editing
                        text = ""
                        editing = false
                        say(words, again)
                    }
                }
            },
        ) { space ->
            Column(Modifier.fillMaxSize().padding(space)) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    // Stay at the end while Thoughty writes or the keyboard opens, but only if the user hasn't gone up to
                    // read. This runs before the list takes its new size, so the text never jumps.
                    DisposableEffect(turns, shown, busy, sending, failed, constraints.maxHeight) {
                        if (follow && !list.isScrollInProgress) list.requestScrollToItem(end, FAR)
                        onDispose { }
                    }
                    LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(22.dp)) {
                        if (!ready) item { Welcome(Modifier.fillParentMaxSize(), R.string.thoughty_not_ready) { Button({ ui.go(Place.ThoughtySetup) }) { Text(stringResource(R.string.set_up_thoughty)) } } }
                        else if (hello) item {
                            Welcome(Modifier.fillParentMaxSize(), R.string.thoughty_hello) {
                                listOf(R.string.try_plan, R.string.try_wake, R.string.try_late, R.string.try_tidy).forEach { t ->
                                    val ask = stringResource(t)
                                    Surface({ say(ask) }, Modifier.widthIn(max = 420.dp).fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) { Text(ask, Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) }
                                }
                            }
                        }
                        val lastSaid = turns.lastOrNull { it.said != null }
                        items(turns.size, { "${chat.id}-${turns[it].key}" }) { i ->
                            val turn = turns[i]
                            val last = i == turns.lastIndex
                            TurnView(
                                turn, live = last && busy && sending == null, typing = if (last) shown else "", send = { send(it) },
                                onEdit = if (turn === lastSaid && !busy) ({ text = turn.said!!.text; editing = true; type() }) else null,
                                onAgain = if (last && lastSaid != null && !busy) ({ say(lastSaid.said!!.text, again = true) }) else null,
                            )
                        }
                        if (sending != null) item { Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) { Said(sending.words, null); Live(null) } }
                        if (failed) item {
                            Text(chat.error.ifBlank { stringResource(R.string.model_problem) }, color = MaterialTheme.colorScheme.error)
                            TextButton({ send(Act.Retry) }) { Text(stringResource(R.string.try_again)) }
                        }
                    }
                    if (!follow && list.canScrollForward) SmallFloatingActionButton({ follow = true; list.requestScrollToItem(end, FAR) }, Modifier.align(Alignment.BottomCenter).padding(8.dp), CircleShape) {
                        Icon(Icons.Default.ArrowDownward, stringResource(R.string.go_latest))
                    }
                }
            }
        }
    }
}

@Composable
private fun Welcome(modifier: Modifier, words: Int, content: @Composable () -> Unit) = Column(modifier, Arrangement.spacedBy(12.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
    Icon(Icons.Default.AutoAwesome, null, Modifier.size(40.dp), LocalMarks.current.thoughty)
    Text(stringResource(words), Modifier.padding(horizontal = 24.dp, vertical = 8.dp), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleMedium)
    content()
}

/** The text and its buttons in one rounded box. */
@Composable
private fun InputBox(text: String, onText: (String) -> Unit, focus: FocusRequester, ready: Boolean, busy: Boolean, editing: Boolean, onCancel: () -> Unit, onStop: () -> Unit, onSend: () -> Unit) {
    val ui = LocalUi.current
    val voice = ui.graph.settings.collectVoice()
    Surface(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 10.dp), RoundedCornerShape(26.dp), MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            if (editing) Row(Modifier.padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Hint(R.string.editing_message, Modifier.weight(1f))
                Press(Icons.Default.Close, R.string.cancel, onClick = onCancel)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                val none = Color.Transparent
                TextField(
                    text, onText, Modifier.weight(1f).focusRequester(focus), enabled = ready, placeholder = { Text(stringResource(R.string.ask_thoughty)) }, maxLines = 7,
                    colors = TextFieldDefaults.colors(focusedContainerColor = none, unfocusedContainerColor = none, disabledContainerColor = none, focusedIndicatorColor = none, unfocusedIndicatorColor = none, disabledIndicatorColor = none),
                )
                Row(Modifier.padding(end = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (voice && ready && !busy) VoiceButton { words -> onText((text.trim() + " " + words).trim()) }
                    if (busy) FilledIconButton(onStop) { Icon(Icons.Default.Stop, stringResource(R.string.stop_thinking)) }
                    else FilledIconButton(onSend, enabled = ready && text.isNotBlank()) { Icon(Icons.Default.ArrowUpward, stringResource(R.string.send)) }
                }
            }
        }
    }
}

@Composable
private fun com.collintfr.reorgz.data.Store<com.collintfr.reorgz.data.AppSettings>.collectVoice(): Boolean { val s by flow.collectAsState(); return s.thoughty.voiceUrl.isNotBlank() }

@Composable
private fun TurnView(turn: Turn, live: Boolean, typing: String, send: (Act) -> Unit, onEdit: (() -> Unit)?, onAgain: (() -> Unit)?) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    val ui = LocalUi.current
    turn.said?.let { Said(it.text, onEdit) }
    if (turn.reasoning().isNotBlank()) Quiet(Icons.Default.Lightbulb, stringResource(R.string.reasoning)) { Hint(turn.reasoning()) }
    if (turn.steps.isNotEmpty()) {
        val one = turn.steps.distinct().singleOrNull()
        if (one != null) QuietLine(Icons.Default.AutoAwesome, stepText(one, done = true)) else {
            val n = turn.steps.distinct().size
            Quiet(Icons.Default.AutoAwesome, pluralStringResource(if (turn.steps.all { it.look == Look.NOTE }) R.plurals.looked_at_notes else R.plurals.looked_at_places, n, n)) { turn.steps.distinct().forEach { Hint(stepText(it, done = true)) } }
        }
    }
    val texts = turn.replies.filter { it.text.isNotBlank() }
    if (texts.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { texts.forEach { Reply(it.text) } }
    if (typing.isNotBlank()) Reply(typing)
    turn.cards.filter { it.status != CardStatus.OPEN }.forEach { ClosedCard(it) }
    turn.cards.filter { it.status == CardStatus.OPEN && (it.change != null || it.draft != null || it.mail != null) }.let { open -> if (open.isNotEmpty()) BatchCard(open, send) }
    turn.cards.filter { it.status == CardStatus.OPEN && it.task != null }.forEach { TaskCard(it, send) }
    turn.cards.filter { it.status == CardStatus.OPEN && it.question != null }.forEach { c -> QuestionCard(c) { send(Act.Answer(c.id, it)) } }
    // Both lines are equally high, so nothing moves when Thoughty is done.
    if (live) Live(turn.steps.lastOrNull()) else if (texts.isNotEmpty()) Row {
        SmallPress(Icons.Default.ContentCopy, R.string.copy) { copy(ui, texts.joinToString("\n\n") { it.text }) }
        if (onAgain != null) SmallPress(Icons.Default.Refresh, R.string.try_again, onAgain)
    }
}

fun copy(ui: Ui, text: String) {
    ui.context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("ReOrgz", text))
}

@Composable
private fun SmallPress(icon: ImageVector, label: Int, onClick: () -> Unit) = IconButton(onClick) { Icon(icon, stringResource(label), Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant) }

/** The user's own words. A tap or a long press opens the menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Said(text: String, onEdit: (() -> Unit)?) = Box(Modifier.fillMaxWidth().padding(start = 48.dp), Alignment.CenterEnd) {
    val ui = LocalUi.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Text(text, Modifier.combinedClickable(onClickLabel = stringResource(R.string.more_actions), onLongClick = { menu = true }) { menu = true }.padding(horizontal = 16.dp, vertical = 11.dp), style = MaterialTheme.typography.bodyLarge)
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.copy)) }, { menu = false; copy(ui, text) })
            if (onEdit != null) DropdownMenuItem({ Text(stringResource(R.string.edit_send_again)) }, { menu = false; onEdit() })
            DropdownMenuItem({ Text(stringResource(R.string.save_to_inbox)) }, { menu = false; saveToInbox(ui, text) })
        }
    }
}

private fun saveToInbox(ui: Ui, words: String) = ui.run {
    val now = LocalDateTime.now()
    val title = words.lineSequence().first().let { if (it.length <= 60) it else it.take(60).substringBeforeLast(' ') + "…" }
    val made = ui.graph.actions.add(ui.graph.settings.value.inbox, null) { k ->
        createEntry(title, emptyList(), k).withProperty("CREATED", inactiveStamp(now).toString()).let { if (title == words) it else it.withText(words) }
    }
    ui.sayWithUndo(if (made == null) R.string.not_saved else R.string.note_saved)
}

/** Thoughty's words over the full width, with lists, bold text and code. */
@Composable
private fun Reply(text: String) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
    val body = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp)
    remember(text) { proseBlocks(text) }.forEach { b ->
        when (b) {
            is Block.Heading -> Text(rich(b.v1, ""), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
            is Block.Paragraph -> Text(rich(b.v1, ""), style = body)
            is Block.Item -> Row(Modifier.padding(start = (4 + b.depth.coerceAtMost(4) * 16).dp)) {
                Text(b.mark.ifEmpty { "•" }, Modifier.widthIn(min = 20.dp).padding(end = 6.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = body)
                Text(rich(b.text, ""), style = body)
            }
            is Block.Code -> Surface(Modifier.fillMaxWidth(), RoundedCornerShape(12.dp), MaterialTheme.colorScheme.surfaceContainer) {
                Text(b.v1, Modifier.horizontalScroll(rememberScrollState()).padding(12.dp), style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            }
        }
    }
}

@Composable
private fun QuietLine(icon: ImageVector, text: String, end: ImageVector? = null, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, modifier: Modifier = Modifier) = Row(modifier.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(16.dp), color)
    Text(text, Modifier.weight(1f, fill = false), color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    if (end != null) Icon(end, null, Modifier.size(18.dp), color)
}

/** A small gray row that opens when the user taps it. */
@Composable
private fun Quiet(icon: ImageVector, text: String, content: @Composable () -> Unit) = Column {
    var open by rememberSaveable { mutableStateOf(false) }
    QuietLine(icon, text, if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open })
    if (open) Column(Modifier.padding(start = 24.dp, top = 4.dp), Arrangement.spacedBy(4.dp)) { content() }
}

/** Names what Thoughty does right now. */
@Composable
private fun Live(step: Step?) {
    val move = rememberInfiniteTransition()
    val glow by move.animateFloat(1f, 0.55f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
    val color = LocalMarks.current.thoughty
    Row(Modifier.heightIn(min = 48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Spark(move, color)
        Text(step?.let { stepText(it, done = false) } ?: stringResource(R.string.thinking), Modifier.graphicsLayer { alpha = glow }, color, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The three stars of Thoughty's sign: how far each one is from the center, its size, and when it shines. */
private val STARS = listOf(floatArrayOf(-0.22f, 0.08f, 0.78f, 0f), floatArrayOf(0.62f, -0.62f, 0.38f, 0.33f), floatArrayOf(0.66f, 0.62f, 0.3f, 0.66f))

/** Thoughty's sign. Its stars shine in turn for as long as Thoughty works. */
@Composable
private fun Spark(move: InfiniteTransition, color: Color) {
    val time by move.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)))
    val path = remember { Path() }
    Canvas(Modifier.size(24.dp)) {
        val unit = size.minDimension / 2
        for ((x, y, reach, later) in STARS) {
            val shine = (1 - cos((time - later) * 2 * PI.toFloat())) / 2
            val r = unit * reach * (0.62f + 0.38f * shine)
            val near = r * 0.1f
            val c = Offset(center.x + x * unit, center.y + y * unit)
            path.rewind()
            path.moveTo(c.x, c.y - r)
            path.quadraticTo(c.x + near, c.y - near, c.x + r, c.y)
            path.quadraticTo(c.x + near, c.y + near, c.x, c.y + r)
            path.quadraticTo(c.x - near, c.y + near, c.x - r, c.y)
            path.quadraticTo(c.x - near, c.y - near, c.x, c.y - r)
            drawPath(path, color, 0.35f + 0.65f * shine)
        }
    }
}

@Composable
private fun stepText(s: Step, done: Boolean): String = when (s.look) {
    Look.NOTEBOOKS -> stringResource(if (done) R.string.did_notebooks else R.string.doing_notebooks)
    Look.NOTEBOOK -> stringResource(if (done) R.string.did_read else R.string.doing_read, s.what)
    Look.NOTE -> stringResource(if (done) R.string.did_read else R.string.doing_read, plain(s.what).ifEmpty { stringResource(R.string.a_note) })
    Look.SEARCH -> stringResource(if (done) R.string.did_search else R.string.doing_search, s.what)
    Look.AGENDA -> stringResource(if (done) R.string.did_agenda else R.string.doing_agenda)
    Look.STOPS -> stringResource(if (done) R.string.did_stops else R.string.doing_stops)
    Look.CALENDARS -> stringResource(if (done) R.string.did_calendars else R.string.doing_calendars)
    Look.MAIL -> stringResource(if (done) R.string.did_mail else R.string.doing_mail, s.what)
    Look.INBOX -> stringResource(if (done) R.string.did_inbox else R.string.doing_inbox)
    Look.FOLDERS -> stringResource(if (done) R.string.did_folders else R.string.doing_folders)
    Look.EMAIL -> if (s.what.isBlank()) stringResource(if (done) R.string.did_email else R.string.doing_email) else stringResource(if (done) R.string.did_read else R.string.doing_read, s.what)
    Look.HELP -> stringResource(if (done) R.string.did_help else R.string.doing_help)
}

/** The panel with every chat. */
@Composable
private fun PastChats(now: String, onNew: () -> Unit, onTasks: () -> Unit, onOpen: (String) -> Unit) = ModalDrawerSheet(Modifier.width(310.dp), drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
    val ui = LocalUi.current
    val link by ui.graph.thoughty.data.collectAsState()
    val chats = link.state.chats
    var deleting by remember { mutableStateOf<PastChat?>(null) }
    var canceling by remember { mutableStateOf<SentReminder?>(null) }
    deleting?.let { c -> Ask(stringResource(R.string.delete_chat_title), stringResource(R.string.delete_chat_text), R.string.delete, { deleting = null }) { ui.act(Act.DeleteChat(c.id)) } }
    canceling?.let { r -> Ask(stringResource(R.string.cancel_reminder_title), r.text, R.string.cancel_reminder, { canceling = null }) { ui.act(Act.CancelReminder(r)) } }
    val today = LocalDate.now()
    val coming = link.state.coming.sortedBy { it.at }
    val groups = chats.groupBy { c ->
        when (c.kind) {
            ChatKind.SCHEDULED, ChatKind.TASK -> R.string.scheduled_chats
            ChatKind.REVIEW -> R.string.review_chats
            ChatKind.MAIL -> R.string.mail_chats
            ChatKind.USER -> c.last?.toLocalDate().let { d -> if (d == today) R.string.today else if (d != null && d > today.minusDays(7)) R.string.this_week else R.string.older }
        }
    }
    // The sections that Thoughty fills start short, so the user's own chats stay in view.
    val filled = listOf(R.string.scheduled_chats, R.string.mail_chats, R.string.review_chats)
    var all by remember { mutableStateOf(emptySet<Int>()) }
    LazyColumn(Modifier.padding(horizontal = 12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item { NavigationDrawerItem({ Text(stringResource(R.string.new_chat)) }, false, onNew, icon = { Icon(Icons.Default.EditNote, null, tint = LocalMarks.current.thoughty) }) }
        item { NavigationDrawerItem({ Text(stringResource(R.string.scheduled_tasks)) }, false, onTasks, icon = { Icon(Icons.Default.Schedule, null) }) }
        if (chats.isEmpty() && coming.isEmpty()) item { Hint(R.string.no_chats, Modifier.padding(16.dp)) }
        (filled + listOf(R.string.today, R.string.this_week, R.string.older)).forEach { g ->
            val every = groups[g].orEmpty()
            val part = if (g in all || g !in filled) every else every.take(3)
            val next = if (g == R.string.scheduled_chats) coming else emptyList()
            if (every.isEmpty() && next.isEmpty()) return@forEach
            item { Text(stringResource(g), Modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge) }
            items(next.size, { "next-$g-$it" }) { i ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(next[i].text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                        Hint(stringResource(R.string.reminds_at, chatTime(next[i].at)))
                    }
                    SmallPress(Icons.Default.Close, R.string.cancel_reminder) { canceling = next[i] }
                }
            }
            items(part.size, { part[it].id }) { i ->
                val c = part[i]
                NavigationDrawerItem(
                    {
                        Column {
                            val byTime = c.kind == ChatKind.REVIEW
                            Text(if (byTime && c.last != null) chatTime(c.last) else c.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (c.kind != ChatKind.USER && c.waiting > 0) Hint(pluralStringResource(R.plurals.review_waiting, c.waiting, c.waiting))
                            if (!byTime && g != R.string.today) c.last?.let { Hint(if (c.kind == ChatKind.USER) shortDay(it.toLocalDate()) else chatTime(it)) }
                        }
                    }, c.id == now, { onOpen(c.id) },
                    badge = { SmallPress(Icons.Default.Delete, R.string.delete_chat) { deleting = c } },
                )
            }
            if (part.size < every.size) item { TextButton({ all = all + g }, Modifier.padding(start = 4.dp)) { Text(pluralStringResource(R.plurals.more_chats, every.size - part.size, every.size - part.size)) } }
        }
    }
}

private fun chatTime(at: LocalDateTime) = shortTime(at)

/** Records speech and turns it into text with the user's own speech service. */
@Composable
private fun VoiceButton(onWords: (String) -> Unit) {
    val ui = LocalUi.current
    val file = remember { File(ui.context.cacheDir, "voice.m4a") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var working by remember { mutableStateOf(false) }
    fun begin() {
        runCatching {
            recorder = MediaRecorder(ui.context).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000); setAudioSamplingRate(16_000); setOutputFile(file.path); prepare(); start()
            }
        }.onFailure { recorder = null; ui.say(R.string.voice_no_mic) }
    }
    fun end() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        working = true
        val s = ui.graph.settings.value.thoughty
        ui.run {
            runCatching { ui.graph.speech.transcribe(s.voiceUrl, ui.graph.secrets[Secrets.VOICE], s.voiceModel, file) }.onSuccess(onWords).onFailure { ui.say(R.string.voice_server_problem) }
            file.delete()
            working = false
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) begin() else ui.say(R.string.voice_permission) }
    DisposableEffect(Unit) { onDispose { recorder?.release() } }
    if (recorder != null) Press(Icons.Default.Stop, R.string.stop_listening, MaterialTheme.colorScheme.error) { end() }
    else Press(Icons.Default.Mic, if (working) R.string.voice_working else R.string.voice_note, enabled = !working) {
        if (ui.context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin() else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}
