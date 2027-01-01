package com.collintfr.reorgz.desktop

import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.alarm.AlarmData
import com.collintfr.reorgz.alarm.Alarms
import com.collintfr.reorgz.alarm.SavedCode
import com.collintfr.reorgz.alarm.SavedItem
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.HAND
import java.time.LocalDateTime
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Shows the alarms by the same rules as the phone. It never rings. */
class AlarmView(private val saved: Store<AlarmData>) : Alarms {
    override val flow: StateFlow<AlarmData> get() = saved.flow

    /** Only the phone knows what a code or an item looks like. Its name is enough to choose it. */
    fun know(phone: Phone) { saved.update { d -> d.copy(codes = phone.codes.map { SavedCode(it, "") }, items = phone.items.map { SavedItem(it, emptyList()) }) } }

    private fun step(event: AlarmEvent, settings: ReminderSettings? = null) = saved.update { d ->
        val (nag, ways) = (settings?.nagMinutes ?: d.nagMinutes) to (settings?.waysOut ?: d.waysOut)
        d.copy(state = stepAlarms(d.state, event, LocalDateTime.now(), nag, ways).state, nagMinutes = nag, waysOut = ways)
    }

    fun plan(books: List<Notebook>, settings: ReminderSettings) { step(alarmChange(books, flow.value.state, settings), settings) }

    override fun skip(ring: Ring): Boolean {
        if (isLocked(ring)) return false
        step(AlarmEvent.Skip(ring))
        return true
    }
}

/** Builds the parts that only the desktop has, and connects them to the rest. */
class DesktopGraph(val desktop: DesktopDevice) : Graph(desktop) {
    override val alarms = AlarmView(store("alarms.json", AlarmData(newAlarmState(LocalDateTime.now()))))
    private var retry: Job? = null

    /** The phone rings and has the codes, so this computer says nothing about itself. */
    override fun about(): Phone? = null
    override fun contacts(): List<PhoneContact>? = null
    override fun onNews() { hasNews.trySend(Unit) }

    private val hasNews = Channel<Unit>(Channel.CONFLATED)

    /** Shows each chat that raised its hand, unless the user looks at it now. */
    private fun tell() {
        val news = thoughty.news(LocalDateTime.now()) ?: return
        val bus = desktop.bus
        news.over.forEach(bus::hide)
        if (settings.value.notifies) news.chats.filter { it.need.isNotEmpty() && it.id != thoughty.watching }.forEach { c ->
            val words = when {
                c.failed -> device.text(if (c.kind == ChatKind.TASK) R.string.task_failed else R.string.chat_failed)
                c.waiting > 0 -> device.count(if (c.kind == ChatKind.REVIEW) R.plurals.review_ready else R.plurals.chat_ready, c.waiting, c.waiting)
                else -> c.words.ifEmpty { device.text(R.string.needs_you) }
            }
            bus.show(c.id, "$HAND ${c.title}", words, device.text(R.string.open), c.id in news.quiet)
        }
    }

    /** Plans alarms with the phone's own settings, so that both show the same. */
    private suspend fun learnFromPhone() {
        val phone = try { thoughty.aboutPhone() } catch (_: LinkFailure) { return }
        // Without a time zone, no phone has said anything yet.
        if (phone.zone.isEmpty()) return
        settings.update { it.copy(reminders = phone.reminders) }
        alarms.know(phone)
    }

    @OptIn(FlowPreview::class)
    fun start() {
        desktop.onRetry = { at ->
            retry?.cancel()
            if (at != null) retry = scope.launch { delay((at - System.currentTimeMillis()).coerceAtLeast(1_000)); syncer.run(Trigger.TIMER) }
        }
        scope.launch {
            notes.reload()
            combine(notes.notebooks, settings.flow.map { it.reminders }.distinctUntilChanged(), notes.loaded, ::Triple).collect { (books, reminders, isLoaded) ->
                if (isLoaded) alarms.plan(books, reminders)
            }
        }
        scope.launch { notes.edits.debounce(8_000).collect { syncer.run(Trigger.EDIT) } }
        scope.launch {
            settings.flow.map { it.syncMinutes }.distinctUntilChanged().collectLatest { minutes ->
                while (minutes > 0) { syncer.run(Trigger.TIMER); delay(minutes * 60_000L) }
            }
        }
        scope.launch { for (news in hasNews) { tell(); if (thoughty.isOn) learnFromPhone(); delay(500) } }
        followFolder()
    }

    /** Listens to the server while the window is open. */
    suspend fun listen() = settings.flow.map { it.server }.distinctUntilChanged().collectLatest {
        thoughty.isOpen.value = true
        try { thoughty.follow(); awaitCancellation() } finally { thoughty.isOpen.value = false }
    }

    /** Sends everything before the app ends, but never makes the user wait long. */
    suspend fun finish() {
        withTimeoutOrNull(10_000) {
            thoughty.finish()
            if (syncer.anyOn) syncer.run(Trigger.EDIT)
        }
    }
}
