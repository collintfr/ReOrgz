package com.collintfr.reorgz.agent

import com.collintfr.reorgz.core.thoughty.Chat
import com.collintfr.reorgz.core.thoughty.ChatEffect
import com.collintfr.reorgz.core.thoughty.ChatEvent
import com.collintfr.reorgz.core.thoughty.Phase
import com.collintfr.reorgz.core.thoughty.SentReminder
import com.collintfr.reorgz.core.thoughty.Thoughty
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDateTime

/** Carries out what [Thoughty] decides: calls the model, writes approved changes and sends reminders. */
class ThoughtyRunner(
    private val chat: Store<Chat>, private val notes: Notes, private val client: ModelClient, private val scope: CoroutineScope,
    private val settings: () -> ThoughtySettings, private val key: () -> String, private val clock: () -> LocalDateTime,
    private val remind: (SentReminder) -> Unit, private val explain: (Answer.Bad) -> String,
) {
    private val lock = Mutex()
    private var request: Job? = null
    private val partial = MutableStateFlow("")
    val state: StateFlow<Chat> get() = chat.flow
    /** The reply so far, while the model writes it. */
    val typing: StateFlow<String> get() = partial

    init {
        // The app closed during a request, so let the user try again.
        if (chat.value.phase == Phase.THINKING) chat.update { it.copy(phase = Phase.FAILED, error = "") }
    }

    suspend fun send(event: ChatEvent) = lock.withLock {
        if (event == ChatEvent.Stop || event == ChatEvent.Clear) { request?.cancel(); partial.value = "" }
        val effects = mutableListOf<ChatEffect>()
        if (event is ChatEvent.Approve || event is ChatEvent.ApproveMany) {
            // Check and write in one step, so the entry can't change in between.
            val before = chat.value
            val saved = notes.edit { books ->
                val (next, more) = Thoughty.step(chat.value, event, books, settings(), clock())
                chat.update { next }
                effects += more
                more.filterIsInstance<ChatEffect.Write>().fold(emptyMap()) { all, w -> all + w.applied.documents }
            }
            // Keep the card if the file didn't save, so the user can try again.
            if (!saved && effects.any { it is ChatEffect.Write }) chat.update { before }
        } else {
            val (next, more) = Thoughty.step(chat.value, event, notes.notebooks.value, settings(), clock())
            chat.update { next }
            effects += more
        }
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
