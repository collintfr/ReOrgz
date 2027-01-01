package com.collintfr.reorgz.agent

import java.util.logging.Level
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.sync.Git
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.sync.SyncData
import com.collintfr.reorgz.sync.Syncer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

enum class LinkProblem { ADDRESS, TOKEN, OFFLINE, OTHER }

/** Why the server didn't do something. [detail] is the server's own words, if it gave any. */
class LinkFailure(val problem: LinkProblem, val detail: String) : IOException(detail)

/** What the phone keeps, so that it can show the chat without a network. */
@Serializable
data class LinkData(
    val state: SavedServerState = newServerState(),
    /** The chats that the phone knows, or null right after the user connects. */
    val told: List<String>? = null,
    /** The commit on the server that this phone got last. */
    val commit: String = "",
    /** What the server last heard about this phone. */
    val phone: String = "",
    /** What the server last heard about the phone's contacts, in short. */
    val contacts: String = "",
)

/** What the model has written so far, and the chat that it comes after. When the finished message is there, this is over. */
data class Typing(val chat: String = "", val after: Int = 0, val text: String = "")

private fun ServerState.typed() = Typing(chat.id, chat.messages.size, typing)

/** What the user decided about some cards. It waits a moment before the server hears about it, so they can take it back. */
data class Decision(val approve: List<Approval>, val reject: List<Int>, val name: String, val isFinal: Boolean = false) {
    val cards: List<Int> get() = approve.map { it.card } + reject
}

/** Talks to Thoughty on the user's own server. The server decides everything, and this shows it. */
class Thoughty(
    http: OkHttpClient, private val settings: Store<AppSettings>, private val secrets: Secrets, private val saved: Store<LinkData>,
    private val notes: Notes, private val syncer: Syncer, private val syncData: Store<SyncData>, private val scope: CoroutineScope,
    private val phone: () -> Phone?, private val contacts: () -> List<PhoneContact>?, private val forgetGit: () -> Unit, private val onNews: () -> Unit,
) {
    // Before it answers, the server gets the latest notes from Git. That can take a minute.
    private val http = http.newBuilder().readTimeout(150, TimeUnit.SECONDS).build()
    // The server sends a sign of life every few seconds.
    private val live = http.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()
    // While the app is closed, the signs are two minutes apart.
    private val resting = http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build()
    /** The phone has a network again, so a new try makes sense. */
    private val networkBack = Channel<Unit>(Channel.CONFLATED)
    /** True while the user has the app open. It has a connection of its own then. */
    val isOpen = MutableStateFlow(false)
    private val pulling = Mutex()
    private val partial = MutableStateFlow(Typing())
    private val failure = MutableStateFlow<LinkFailure?>(null)

    val data: StateFlow<LinkData> get() = saved.flow
    val state: ServerState get() = saved.value.state
    /** The reply so far, while the model writes it. */
    val typing: StateFlow<Typing> get() = partial
    /** Why the phone can't reach the server now, or null if it can. */
    val problem: StateFlow<LinkFailure?> get() = failure
    /** The chat on the screen now, so that the phone sends no notification about it. */
    @Volatile var watching: String? = null
    val isOn: Boolean get() = settings.value.server.isNotBlank()

    private fun request(path: String, address: String = settings.value.server, token: String = secrets[Secrets.SERVER]): Request.Builder {
        val url = webAddress(address, "/v1/$path") ?: throw LinkFailure(LinkProblem.ADDRESS, "")
        return Request.Builder().url(url).header("Authorization", "Bearer $token")
    }

    private fun failed(code: Int, body: String): LinkFailure {
        val words = runCatching { Json.parseToJsonElement(body).at("problem").words }.getOrNull()
        return LinkFailure(if (code == 401) LinkProblem.TOKEN else LinkProblem.OTHER, words ?: "HTTP $code")
    }

    private suspend fun words(request: Request.Builder): String = withContext(Dispatchers.IO) {
        try {
            http.ask(request.build()) { r -> r.body.string().also { if (!r.isSuccessful) throw failed(r.code, it) } }
        } catch (e: LinkFailure) {
            throw e
        } catch (e: IOException) {
            throw LinkFailure(LinkProblem.OFFLINE, e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun ask(request: Request.Builder): ServerState {
        val text = words(request)
        // Another program may answer at this address.
        return runCatching { readServerState(text) }.getOrElse { throw LinkFailure(LinkProblem.OTHER, text.take(200)) }
    }

    /** Opens the server's page for an email program. Its address works for a few minutes. */
    suspend fun signIn(program: MailProgram): String = watched {
        val text = words(request("sign-in/${program.name.lowercase()}").post("".toRequestBody()))
        val path = runCatching { Json.parseToJsonElement(text).at("path").words }.getOrNull()
        if (path == null || !path.startsWith("/sign-in/")) throw LinkFailure(LinkProblem.OTHER, text.take(200))
        settings.value.server.address + path
    }

    /** Runs [work], and remembers whether the server can be reached. */
    private suspend fun <T> watched(work: suspend () -> T): T = try {
        work().also { failure.value = null }
    } catch (e: LinkFailure) {
        // Words from the server mean that it can be reached.
        failure.value = e.takeIf { it.problem != LinkProblem.OTHER }
        throw e
    }

    /** Shows what the server says. Returns false if a newer answer came first, or if the user disconnected meanwhile. */
    private fun take(new: ServerState): Boolean {
        var isNew = false
        saved.update { d -> isNew = isOn && replaces(new, d.state); if (isNew) d.copy(state = new) else d }
        if (isNew) { partial.value = new.typed(); onNews() }
        return isNew
    }

    /** Gets the notes that the server changed. */
    private suspend fun pull(trigger: Trigger = Trigger.TIMER) = pulling.withLock {
        val commit = state.commit
        if (commit.isEmpty() || commit == saved.value.commit || !settings.value.git.on) return@withLock
        syncer.run(trigger, Service.GIT)
        if (syncData.value.health[Service.GIT]?.failures == 0) saved.update { it.copy(commit = commit) }
    }

    /** Checks the address and the token, and then keeps them. */
    suspend fun connect(pairing: Pairing) {
        val first = ask(request("state", pairing.url, pairing.token))
        secrets[Secrets.SERVER] = pairing.token
        secrets[Secrets.MODEL] = ""
        failure.value = null
        partial.value = first.typed()
        saved.update { LinkData(first) }
        settings.update { it.copy(server = pairing.url) }
        refresh()
        // The chat works without this, and the settings offer it again.
        if (!settings.value.git.on) try { setUpGit() } catch (e: LinkFailure) { LOG.log(Level.WARNING, "Can't set up Git", e) }
    }

    /**
     * Syncs the notes with the server's repository. The server lets this phone's key in and tells the address.
     * Returns false if the user must add the key to another Git server.
     */
    suspend fun setUpGit(): Boolean {
        val key = secrets[Secrets.GIT_KEY].takeIf { Git.publicLine(it) != null } ?: Git.newKey()
        val text = words(request("git").post(JsonObject(mapOf("key" to JsonPrimitive(Git.publicLine(key)))).toString().toRequestBody(JSON)))
        val place = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrElse { throw LinkFailure(LinkProblem.OTHER, text.take(200)) }
        fun word(name: String) = place.at(name).words.orEmpty()
        val ready = word("ready") == "true"
        if (word("address").isEmpty()) return false
        secrets[Secrets.GIT_KEY] = key
        if (settings.value.git.url != word("address")) forgetGit()
        settings.update { it.copy(git = it.git.copy(on = ready, url = word("address"), branch = word("branch"))) }
        syncData.update { it.copy(health = it.health - Service.GIT) }
        if (ready) scope.launch { syncer.run(Trigger.YOU, Service.GIT) }
        return ready
    }

    fun disconnect() {
        settings.update { it.copy(server = "") }
        secrets[Secrets.SERVER] = ""
        saved.update { LinkData() }
        partial.value = Typing()
        failure.value = null
        onNews()
    }

    /** Asks the server for its state, and tells it what changed on the phone. */
    suspend fun refresh() {
        if (!isOn) return
        watched {
            // Tasks from before Thoughty moved to the server.
            for (task in settings.value.tasks) {
                send(Act.ChangeTask(TaskChange(task, removes = false, replaces = false)))
                settings.update { s -> s.copy(tasks = s.tasks.filter { it.id != task.id }) }
            }
            if (!introduce()) take(ask(request("state")))
            shareContacts()
        }
        pull()
    }

    /** Tells the server which codes, items and reminders this phone has. Returns false if it already knows. */
    private suspend fun introduce(): Boolean {
        val about = writePhone(phone() ?: return false)
        if (about == saved.value.phone) return false
        take(ask(request("phone").put(about.toRequestBody(JSON))))
        saved.update { it.copy(phone = about) }
        return true
    }

    /** Sends the phone's contacts if the user wants that and they changed. If the user stops it, the server forgets them. */
    private suspend fun shareContacts() {
        // Another device must not replace what the phone shares.
        val mine = contacts() ?: return
        val all = if (settings.value.sendsContacts) mine else emptyList()
        val text = writePhoneContacts(all)
        val mark = if (all.isEmpty()) "" else MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
        if (mark == saved.value.contacts) return
        words(request("contacts").put(text.toRequestBody(JSON)))
        saved.update { it.copy(contacts = mark) }
    }

    /** Runs [work], and says so if another program answers at the address. */
    private suspend fun <T> read(request: Request.Builder, work: (String) -> T): T = watched {
        val text = words(request)
        runCatching { work(text) }.getOrElse { throw LinkFailure(LinkProblem.OTHER, text.take(200)) }
    }

    /** The contacts on the server that fit the words. */
    suspend fun findContacts(words: String): List<Contact> = read(request("contacts?query=" + URLEncoder.encode(words, "UTF-8")), ::readContacts)

    /** The newest email from and to a contact. */
    suspend fun mailWith(contact: Contact): List<ContactMail> = read(request("contacts/${contact.id}"), ::readContactMail)

    suspend fun changeContact(contact: Contact, change: ContactChange): Contact =
        read(request("contacts/${contact.id}").post(writeContactChange(change).toRequestBody(JSON)), ::readContact)

    /** Finds the contact for a sender, or makes one. */
    suspend fun contactFor(name: String, address: String): Contact =
        read(request("contacts").post(JsonObject(mapOf("name" to JsonPrimitive(name), "address" to JsonPrimitive(address))).toString().toRequestBody(JSON)), ::readContact)

    /** What the phone told the server about itself, for a device that doesn't ring. */
    suspend fun aboutPhone(): Phone = read(request("phone"), ::readPhone)

    private suspend fun send(act: Act) = take(ask(request("act").post(writeAct(act).toRequestBody(JSON))))

    private val decided = MutableStateFlow<List<Decision>>(emptyList())
    private val deciding = Mutex()
    private var undoTime: Job? = null
    /** Decisions that the server hasn't done yet. Only the last one can still be taken back. */
    val decisions: StateFlow<List<Decision>> get() = decided
    /** Why the server couldn't do a decision. Its cards come back. */
    val refused = Channel<LinkFailure>(Channel.CONFLATED)

    /** Keeps a decision for a moment. The one before it goes to the server now. */
    fun decide(new: Decision) {
        decided.update { all -> all.map { it.copy(isFinal = true) } + new }
        undoTime?.cancel()
        undoTime = scope.launch { delay(UNDO_MILLIS); scope.launch { finish() } }
        if (decided.value.size > 1) scope.launch { sendDecisions() }
    }

    fun takeBack() = decided.update { all -> if (all.lastOrNull()?.isFinal == false) all.dropLast(1) else all }

    /** Sends every decision, also the one that the user could still take back. */
    suspend fun finish() {
        decided.update { all -> all.map { it.copy(isFinal = true) } }
        sendDecisions()
    }

    /** Sends the same when the app goes away, and doesn't wait for it. */
    fun finishSoon() { if (decided.value.isNotEmpty()) scope.launch { finish() } }

    private suspend fun sendDecisions() = deciding.withLock {
        while (true) {
            val ready = decided.value.filter { it.isFinal }.ifEmpty { return@withLock }
            try { perform(Act.Approve(ready.flatMap { it.approve }, ready.flatMap { it.reject })) } catch (e: LinkFailure) { refused.trySend(e) } finally { decided.update { it - ready.toSet() } }
        }
    }

    /** Does what the user pressed. Throws [LinkFailure] if the server can't do it. */
    suspend fun act(act: Act) {
        // A new message cancels the open cards, and another chat hides them. So the server hears about the decisions first.
        if (act !is Act.Stop) finish()
        perform(act)
    }

    private suspend fun perform(act: Act) {
        val needsNotes = act is Act.Say || act is Act.SayAgain || act is Act.Retry || act is Act.Approve || act is Act.Reject
        // Send the user's own edits first, so that Thoughty sees them.
        if (needsNotes && settings.value.git.on) syncer.run(Trigger.YOU, Service.GIT)
        val work = suspend { watched { introduce(); send(act) }; pull(Trigger.YOU) }
        if (act is Act.Approve) notes.undoable(work) else work()
    }

    fun onNetwork() { networkBack.trySend(Unit) }

    /** Follows the server until the caller stops it. While the app is closed, it [rests] between tries to save the battery. */
    suspend fun follow(rests: Boolean = false) {
        if (!isOn) return
        var wait = 1L
        while (true) {
            val began = System.nanoTime()
            runCatching { refresh() }
            if (failure.value == null) failure.value = listen(rests)
            // A wrong token stays wrong until the user changes it.
            if (failure.value?.problem == LinkProblem.TOKEN || failure.value?.problem == LinkProblem.ADDRESS) return
            wait = if (System.nanoTime() - began > 60_000_000_000) 1 else (wait * 2).coerceAtMost(if (rests) 600 else 30)
            withTimeoutOrNull(wait * 1000) { networkBack.receive() }
        }
    }

    /** Returns when the connection ends. */
    private suspend fun listen(rests: Boolean): LinkFailure? {
        val request = try { request(if (rests) "live?rests=true" else "live").build() } catch (e: LinkFailure) { return e }
        return suspendCancellableCoroutine { c ->
            fun end(why: LinkFailure?) { if (c.isActive) c.resume(why) }
            val source = EventSources.createFactory(if (rests) resting else live).newEventSource(request, object : EventSourceListener() {
                override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                    if (!c.isActive) return
                    when (type) {
                        "typing" -> partial.update { it.copy(text = it.text + (Json.parseToJsonElement(data) as JsonPrimitive).content) }
                        "state" -> { failure.value = null; if (take(readServerState(data))) scope.launch { pull() } }
                    }
                }
                override fun onClosed(eventSource: EventSource) = end(null)
                override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) =
                    end(if (response != null && !response.isSuccessful) failed(response.code, "") else LinkFailure(LinkProblem.OFFLINE, t?.message.orEmpty()))
            })
            c.invokeOnCancellation { source.cancel() }
        }
    }

    /** Decides what to tell the user now. It gives each thing once. */
    @Synchronized
    fun news(now: LocalDateTime): News? {
        if (!isOn) return null
        val d = saved.value
        val news = serverNews(d.state, d.told, failure.value == null, now)
        saved.update { it.copy(told = news.told) }
        return news
    }

    /** True if a task or a review on the server may be done by now. */
    fun isDue(now: LocalDateTime): Boolean = isOn && serverNews(state, saved.value.told, failure.value == null, now).look

    private companion object {
        /** As long as the message with Undo elsewhere in the app. */
        const val UNDO_MILLIS = 3000L
        val JSON = "application/json".toMediaType()
    }
}
