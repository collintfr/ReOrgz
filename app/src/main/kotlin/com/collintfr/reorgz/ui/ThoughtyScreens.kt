package com.collintfr.reorgz.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Diff
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Entry
import com.collintfr.orgzly.Side
import com.collintfr.orgzly.Timestamp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.thoughty.Card
import com.collintfr.reorgz.core.thoughty.CardStatus
import com.collintfr.reorgz.core.thoughty.Change
import com.collintfr.reorgz.core.thoughty.ChangeKind
import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Message
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.Role
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.data.Secrets
import java.io.File
import java.time.LocalDateTime

@Composable
fun ThoughtyScreen(voice: () -> Unit) {
    val ui = LocalUi.current
    val chat by ui.graph.thoughty.state.collectAsState()
    val typing by ui.graph.thoughty.typing.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    var clearing by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    fun send(event: ChatEvent) = ui.run {
        val before = ui.graph.notes.undoCount.value
        ui.graph.thoughty.send(event)
        if (event is ChatEvent.Approve && ui.graph.notes.undoCount.value > before) ui.sayWithUndo(R.string.note_saved)
    }
    val messages = chat.messages.filter { !it.hidden && it.role != Role.TOOL && (it.text.isNotBlank() || it.calls.isNotEmpty()) }
    val answered = chat.cards.filter { it.status != CardStatus.OPEN }
    LaunchedEffect(messages.size, chat.cards.size, typing.length / 80) { val n = list.layoutInfo.totalItemsCount; if (n > 0) list.animateScrollToItem(n - 1) }
    if (clearing) Ask(stringResource(R.string.clear_chat_title), stringResource(R.string.clear_chat_text), R.string.clear_chat, { clearing = false }) { send(ChatEvent.Clear) }

    Page(
        stringResource(R.string.thoughty), back = false,
        actions = {
            if (messages.isNotEmpty()) Press(Icons.Default.DeleteSweep, R.string.clear_chat) { clearing = true }
            Press(Icons.Default.Settings, R.string.thoughty_settings) { ui.go(Place.ThoughtySetup) }
        },
    ) { space ->
        Column(Modifier.fillMaxSize().padding(space).imePadding()) {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (settings.thoughty.model.isBlank()) item {
                    Text(stringResource(R.string.thoughty_not_ready))
                    Button({ ui.go(Place.ThoughtySetup) }, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.set_up_thoughty)) }
                } else if (messages.isEmpty() && chat.openCards.isEmpty()) item {
                    Text(stringResource(R.string.thoughty_hello))
                    listOf(R.string.try_plan, R.string.try_late, R.string.try_tidy).forEach { t -> val ask = stringResource(t); AssistChip({ send(ChatEvent.Said(ask)) }, { Text(ask) }) }
                }
                items(messages.size) { i -> Bubble(messages[i], answered) }
                if (chat.openCards.count { it.change != null } > 1) item {
                    Row2 {
                        Text(pluralStringResource(R.plurals.suggestions, chat.openCards.size, chat.openCards.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        TextButton({ ui.run { chat.openCards.filter { it.change != null }.forEach { ui.graph.thoughty.send(ChatEvent.Approve(it.id)) } } }) { Text(stringResource(R.string.approve_all)) }
                    }
                }
                items(chat.openCards.size, { "card${chat.openCards[it].id}" }) { i -> val card = chat.openCards[i]; if (card.question != null) QuestionCard(card) { send(ChatEvent.Answer(card.id, it)) } else ChangeCard(card, ::send) }
                if (typing.isNotBlank()) item { Text(typing.trim()) }
                if (chat.phase == Phase.THINKING) item { LinearProgressIndicator(Modifier.fillMaxWidth()); Hint(R.string.thinking) }
                if (chat.phase == Phase.FAILED) item {
                    Text(chat.error.ifBlank { stringResource(R.string.model_problem) }, color = MaterialTheme.colorScheme.error)
                    TextButton({ send(ChatEvent.Retry) }) { Text(stringResource(R.string.try_again)) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(text, { text = it }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.ask_thoughty)) }, maxLines = 5, enabled = settings.thoughty.model.isNotBlank())
                if (chat.phase == Phase.THINKING) Press(Icons.Default.Stop, R.string.stop_thinking) { send(ChatEvent.Stop) }
                else if (text.isBlank()) Press(Icons.Default.Mic, R.string.voice_note, onClick = voice)
                else Press(Icons.AutoMirrored.Filled.Send, R.string.send) { send(ChatEvent.Said(text)); text = "" }
            }
        }
    }
}

@Composable
private fun Bubble(m: Message, answered: List<Card>) = Column(Modifier.fillMaxWidth(), horizontalAlignment = if (m.role == Role.USER) Alignment.End else Alignment.Start) {
    if (m.text.isNotBlank()) {
        if (m.role == Role.USER) Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) { Text(m.text, Modifier.padding(12.dp)) }
        else Text(rich(m.text.replace(Regex("""\*\*(.+?)\*\*"""), "*$1*")))
    }
    val ids = m.calls.map { it.id }.toSet()
    if (m.calls.any { it.name in setOf("list_notebooks", "read_notebook", "read_entry", "search", "agenda") }) Hint(R.string.read_notes)
    answered.filter { it.callId in ids }.forEach { c ->
        val status = stringResource(when (c.status) { CardStatus.APPROVED -> if (c.question != null) R.string.answered else R.string.approved; CardStatus.REJECTED -> R.string.rejected; else -> R.string.expired })
        Hint(status + ": " + (c.question ?: c.change?.let { titleOf(it) }.orEmpty()) + if (c.answer.isBlank()) "" else " (${c.answer})")
    }
}

private fun titleOf(c: Change): String = plain(Document.parse(c.after.ifEmpty { c.before }).entries.firstOrNull()?.title ?: c.target?.title.orEmpty())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(card: Card, onAnswer: (String) -> Unit) = OutlinedCard(Modifier.fillMaxWidth()) {
    var text by rememberSaveable(card.id) { mutableStateOf("") }
    Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
        Text(card.question.orEmpty(), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { card.choices.forEach { c -> OutlinedButton({ onAnswer(c) }) { Text(c) } } }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.your_answer)) })
        Button({ onAnswer(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.send_answer)) }
    }
}

/** Shows exactly what a change does to the org text. Nothing changes until the user approves it. */
@Composable
private fun ChangeCard(card: Card, send: (ChatEvent) -> Unit) {
    val change = card.change!!
    var edit by rememberSaveable(card.id) { mutableStateOf<String?>(null) }
    var rejecting by rememberSaveable(card.id) { mutableStateOf(false) }
    var reason by rememberSaveable(card.id) { mutableStateOf("") }
    OutlinedCard(Modifier.fillMaxWidth(), colors = CardDefaults.outlinedCardColors(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
            val kind = stringResource(when (change.kind) { ChangeKind.CREATE -> R.string.change_create; ChangeKind.UPDATE -> R.string.change_update; ChangeKind.MOVE -> R.string.change_move; ChangeKind.ARCHIVE -> R.string.change_archive; ChangeKind.DELETE -> R.string.change_delete })
            Text(kind, color = if (change.kind == ChangeKind.DELETE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            Text(titleOf(change), style = MaterialTheme.typography.titleMedium)
            Hint((listOf(change.notebook.removeSuffix(".org")) + (change.parent?.path.orEmpty()).map { plain(it) }).joinToString(" › "))
            if (edit != null) OutlinedTextField(edit!!, { edit = it }, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), label = { Text(stringResource(R.string.org_text)) })
            else if (change.kind == ChangeKind.CREATE || change.kind == ChangeKind.UPDATE) DiffView(change.before, change.after)
            else if (Document.parse(change.before).entries.size > 1) Hint(pluralStringResource(R.plurals.with_inside, Document.parse(change.before).entries.size - 1, Document.parse(change.before).entries.size - 1))
            if (rejecting) {
                OutlinedTextField(reason, { reason = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.reject_reason)) })
                Row2 { Button({ send(ChatEvent.Reject(card.id, reason)) }) { Text(stringResource(R.string.reject)) }; TextButton({ rejecting = false }) { Text(stringResource(R.string.cancel)) } }
            } else Row2 {
                val valid = edit == null || Document.parse(edit!!).let { it.entries.size == 1 && it.preamble.isBlank() }
                Button({ send(ChatEvent.Approve(card.id, edit)) }, enabled = valid) { Text(stringResource(R.string.approve)) }
                if (change.kind == ChangeKind.CREATE || change.kind == ChangeKind.UPDATE) TextButton({ edit = if (edit == null) change.after else null }) { Text(stringResource(if (edit == null) R.string.edit else R.string.undo_edit)) }
                TextButton({ rejecting = true }) { Text(stringResource(R.string.reject)) }
            }
        }
    }
}

@Composable
fun DiffView(before: String, after: String) = Surface(Modifier.fillMaxWidth(), RoundedCornerShape(8.dp), MaterialTheme.colorScheme.surfaceContainer) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(8.dp)) {
        val lines = if (before.isEmpty()) after.trimEnd().lines().map { com.collintfr.orgzly.DiffLine(Side.ADDED, it) } else Diff.lines(before, after)
        lines.forEach { l ->
            val (mark, color) = when (l.side) { Side.ADDED -> "+ " to colors.primary; Side.REMOVED -> "− " to colors.error; Side.SAME -> "  " to colors.onSurfaceVariant }
            Text(mark + l.text.trimEnd('\n'), Modifier.fillMaxWidth().background(if (l.side == Side.SAME) androidx.compose.ui.graphics.Color.Transparent else color.copy(alpha = 0.12f)), color, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
        }
    }
}

/** Turns speech into a note. It saves the words first, and then Thoughty suggests where they go. */
@Composable
fun VoiceSheet(onClose: () -> Unit) {
    val ui = LocalUi.current
    val settings = ui.graph.settings.value
    val useServer = settings.thoughty.voiceUrl.isNotBlank()
    var allowed by remember { mutableStateOf(ui.context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    var text by rememberSaveable { mutableStateOf("") }
    var partial by remember { mutableStateOf("") }
    var listening by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val recording = remember { File(ui.context.cacheDir, "voice.m4a") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    val speech = remember {
        if (useServer || !SpeechRecognizer.isRecognitionAvailable(ui.context) && !SpeechRecognizer.isOnDeviceRecognitionAvailable(ui.context)) null
        else if (SpeechRecognizer.isOnDeviceRecognitionAvailable(ui.context)) SpeechRecognizer.createOnDeviceSpeechRecognizer(ui.context) else SpeechRecognizer.createSpeechRecognizer(ui.context)
    }
    val request = remember { Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true) }

    fun begin() {
        problem = null
        if (useServer) runCatching {
            recorder = MediaRecorder(ui.context).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000); setAudioSamplingRate(16_000); setOutputFile(recording.path); prepare(); start()
            }
            listening = true
        }.onFailure { problem = R.string.voice_no_mic }
        else if (speech == null) problem = R.string.voice_missing
        else { listening = true; speech.startListening(request) }
    }
    fun end() {
        listening = false
        if (!useServer) { speech?.stopListening(); return }
        runCatching { recorder?.stop() }; recorder?.release(); recorder = null
        working = true
        ui.run {
            runCatching { ui.graph.client.transcribe(settings.thoughty.voiceUrl, ui.graph.secrets[Secrets.VOICE], settings.thoughty.voiceModel, recording) }
                .onSuccess { text = (text.trim() + " " + it).trim(); recording.delete() }.onFailure { problem = R.string.voice_server_problem }
            working = false
        }
    }
    DisposableEffect(speech) {
        speech?.setRecognitionListener(object : RecognitionListener {
            private fun words(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onResults(results: Bundle?) { text = (text.trim() + " " + words(results)).trim(); partial = ""; if (listening) speech.startListening(request) }
            override fun onPartialResults(partialResults: Bundle?) { partial = words(partialResults) }
            override fun onError(error: Int) {
                // Silence isn't a problem. Keep listening until the user stops.
                if (listening && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) speech.startListening(request)
                else if (listening) { listening = false; problem = if (error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) R.string.voice_language else R.string.voice_problem }
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        onDispose { listening = false; speech?.destroy(); recorder?.release() }
    }
    LaunchedEffect(allowed) { if (allowed) begin() else ask.launch(Manifest.permission.RECORD_AUDIO) }

    fun save(tell: Boolean) {
        val words = text.trim()
        listening = false
        onClose()
        ui.run {
            // Save the words first, so nothing is lost if the model fails.
            val title = words.lineSequence().first().let { if (it.length <= 60) it else it.take(60).substringBeforeLast(' ') + "…" }
            ui.graph.actions.add(settings.inbox, null) { k -> Entry.create(1, title, keywords = k).withProperty("CREATED", Timestamp(LocalDateTime.now().toLocalDate(), LocalDateTime.now().toLocalTime().withSecond(0).withNano(0), active = false).toString()).withText(words) }
            if (tell) { ui.root(Place.Thoughty); ui.graph.thoughty.send(Thoughty.voice(words)) } else ui.sayWithUndo(R.string.note_saved)
        }
    }

    Sheet(stringResource(R.string.voice_note), onClose) {
        if (!allowed) { Text(stringResource(R.string.voice_permission)); Button({ ask.launch(Manifest.permission.RECORD_AUDIO) }) { Text(stringResource(R.string.allow_mic)) } } else {
            if (listening) { Text(stringResource(R.string.listening), color = MaterialTheme.colorScheme.primary); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (working) { Hint(R.string.voice_working); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            OutlinedTextField(if (listening && partial.isNotEmpty()) (text + " " + partial).trim() else text, { text = it }, Modifier.fillMaxWidth(), minLines = 3, label = { Text(stringResource(R.string.your_words)) }, readOnly = listening)
            Row2 { if (listening) Button({ end() }) { Text(stringResource(R.string.stop_listening)) } else OutlinedButton({ begin() }, enabled = !working) { Text(stringResource(R.string.speak_more)) } }
            val done = !listening && !working && text.isNotBlank()
            if (settings.thoughty.model.isNotBlank()) Button({ save(tell = true) }, Modifier.fillMaxWidth(), enabled = done) { Text(stringResource(R.string.save_and_ask)) }
            OutlinedButton({ save(tell = false) }, Modifier.fillMaxWidth(), enabled = done) { Text(stringResource(R.string.save_only)) }
        }
    }
}
