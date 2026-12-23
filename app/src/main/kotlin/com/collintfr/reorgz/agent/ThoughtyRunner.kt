package com.collintfr.reorgz.agent

import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.core.thoughty.ChatEffect
import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.Setup
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.Store
import com.collintfr.reorgz.data.writeSafely
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime

/** Carries out what [Thoughty] decides: calls the model, writes approved changes and sends reminders. */
class ThoughtyRunner(
    private val files: ChatFiles, private val setup: () -> Setup,
    private val chat: Store<Chat>, private val notes: Notes, private val client: ModelClient, private val scope: CoroutineScope,
    private val settings: () -> ThoughtySettings, private val key: () -> String, private val clock: () -> LocalDateTime,
    private val remind: (SentReminder) -> Unit, private val explain: (Answer.Bad) -> String,
) {
    private val lock = Mutex()
    private val history = MutableStateFlow(emptyList<PastChat>())
    /** Every chat with a message, newest first. The open one is in it too. */
    val past: StateFlow<List<PastChat>> get() = history
    private var request: Job? = null
    private val partial = MutableStateFlow("")
    val state: StateFlow<Chat> get() = chat.flow
    /** The reply so far, while the model writes it. */
    val typing: StateFlow<String> get() = partial

    init {
        // The app closed during a request, so let the user try again.
        if (chat.value.phase == Phase.THINKING) chat.update { it.copy(phase = Phase.FAILED, error = "") }
        scope.launch(Dispatchers.IO) { lock.withLock { list(files.all()) } }
    }

    private fun list(others: List<PastChat>) {
        val now = chat.value
        history.value = (others.filter { it.id != now.id && it.id.isNotEmpty() } + listOfNotNull(if (now.title.isEmpty()) null else PastChat(now.id, now.title, now.last))).sortedByDescending { it.last }
    }

    /** Puts the open chat away and shows [next] in its place. */
    private suspend fun show(next: () -> Chat?) = withContext(Dispatchers.IO) {
        lock.withLock {
            request?.cancel(); partial.value = ""
            val old = Thoughty.step(chat.value, ChatEvent.Stop, notes.notebooks.value, settings(), clock(), setup()).first
            val new = next() ?: return@withLock
            if (old.title.isNotEmpty()) files.save(old.copy(id = old.id.ifEmpty { "chat-" + clock().toString().filter { it.isLetterOrDigit() } }, last = old.last ?: clock()))
            // These belong to Thoughty as a whole, not to one chat.
            chat.update { new.copy(reminders = old.reminders, nativeTools = old.nativeTools) }
            if (new.id.isNotEmpty()) files.delete(new.id)
            list(files.all())
        }
    }

    suspend fun fresh() = show { Chat() }
    suspend fun open(id: String) { if (id != chat.value.id) show { files.open(id) } }
    suspend fun delete(id: String) {
        if (id == chat.value.id) send(ChatEvent.Clear) else withContext(Dispatchers.IO) { lock.withLock { files.delete(id) } }
        withContext(Dispatchers.IO) { lock.withLock { list(files.all()) } }
    }

    suspend fun send(event: ChatEvent) = lock.withLock {
        if (event == ChatEvent.Stop || event == ChatEvent.Clear) { request?.cancel(); partial.value = "" }
        val effects = mutableListOf<ChatEffect>()
        if (event is ChatEvent.Approve || event is ChatEvent.ApproveMany) {
            // Check and write in one step, so the entry can't change in between.
            val before = chat.value
            val saved = notes.edit(mark = true) { books ->
                val (next, more) = Thoughty.step(chat.value, event, books, settings(), clock(), setup())
                chat.update { next }
                effects += more
                more.filterIsInstance<ChatEffect.Write>().fold(emptyMap()) { all, w -> all + w.applied.documents }
            }
            // Keep the card if the file didn't save, so the user can try again.
            if (!saved && effects.any { it is ChatEffect.Write }) chat.update { before }
        } else {
            val (next, more) = Thoughty.step(chat.value, event, notes.notebooks.value, settings(), clock(), setup())
            chat.update { next }
            effects += more
        }
        if (event is ChatEvent.Said || event is ChatEvent.SayAgain) list(history.value)
        effects.forEach { e ->
            when (e) {
                is ChatEffect.CallModel -> call(e)
                is ChatEffect.Remind -> remind(e.reminder)
                is ChatEffect.Write -> Unit
            }
        }
    }

    private fun call(effect: ChatEffect.CallModel) {
        partial.value = ""
        val s = settings()
        request = scope.launch {
            val answer = client.ask(s.url, key(), s.model, effect, chat.value.messages.size) { partial.value += it }
            partial.value = ""
            send(
                when (answer) {
                    is Answer.Good -> ChatEvent.Replied(answer.reply)
                    Answer.NoTools -> ChatEvent.NoToolSupport
                    is Answer.Bad -> ChatEvent.Failed(explain(answer))
                }
            )
        }
    }

    /** Starts a review and waits for it to end. Returns how many new cards wait for the user. */
    suspend fun review(): Int {
        val before = chat.value.openCards.map { it.id }.toSet()
        if (chat.value.phase == Phase.THINKING || settings().model.isBlank()) return 0
        send(Thoughty.review(settings(), notes.notebooks.value, clock()))
        state.first { it.phase != Phase.THINKING }
        return chat.value.openCards.count { it.id !in before }
    }
}

/** One line in the list of past chats. */
data class PastChat(val id: String, val title: String, val last: LocalDateTime?)

/** The chats that aren't open now. Each one is a file on the phone, and none of them sync. */
class ChatFiles(private val folder: File) {
    private val known = HashMap<String, PastChat>()

    private fun file(id: String) = File(folder, id.filter { it.isLetterOrDigit() || it == '-' } + ".json")
    fun open(id: String): Chat? = read(file(id))
    private fun read(f: File): Chat? = if (!f.exists()) null else runCatching { Store.json.decodeFromString(Chat.serializer(), f.readText()) }.getOrNull()

    fun save(chat: Chat) {
        file(chat.id).writeSafely(Store.json.encodeToString(Chat.serializer(), chat).toByteArray())
        known[chat.id] = PastChat(chat.id, chat.title, chat.last)
    }

    fun delete(id: String) { file(id).delete(); known.remove(id) }

    fun all(): List<PastChat> {
        if (known.isEmpty()) folder.listFiles().orEmpty().filter { it.name.endsWith(".json") }.mapNotNull(::read).forEach { known[it.id] = PastChat(it.id, it.title, it.last) }
        return known.values.toList()
    }
}
