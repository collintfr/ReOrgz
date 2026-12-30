package com.collintfr.reorgz.sync

import com.collintfr.orgzly.Document
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.NoteActions
import com.collintfr.reorgz.data.Notes
import com.collintfr.reorgz.data.ask
import com.collintfr.reorgz.data.named
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

/** Fills the notebooks that belong to calendar links. A calendar never gets anything back from here. */
class Calendars(private val http: OkHttpClient, private val notes: Notes) : SyncService {
    override val service = Service.CALENDARS
    override val isOn get() = notes.notebooks.value.any { calendarLink(it) != null }
    override val needsNetwork = true
    override fun isDue(trigger: Trigger, last: Long?, now: Long) = trigger == Trigger.YOU || calendarsAreDue(last, now)

    /** The text behind a link. */
    private suspend fun get(link: String): String = withContext(Dispatchers.IO) {
        http.ask(Request.Builder().url(link).build()) { r ->
            if (!r.isSuccessful) throw SyncFailure(if (r.code in listOf(401, 403, 404, 410)) Failure.SETUP else Failure.SERVER, "HTTP ${r.code}")
            // A larger answer is surely not a calendar.
            val source = r.body.source()
            if (source.request(MOST_BYTES + 1)) throw SyncFailure(Failure.SETUP, "The file is too large.")
            source.readUtf8()
        }
    }

    /** The notebook [old] with the events in [text]. */
    private fun filled(old: Document, text: String): Document =
        try { refreshCalendar(old, text, LocalDate.now(), ZoneId.systemDefault().id) } catch (_: BadCalendar) { throw SyncFailure(Failure.SETUP, "This link doesn't lead to a calendar.") }

    /** Makes a notebook for a new calendar. Returns its name, or null if the name is taken. Throws if the link doesn't work. */
    suspend fun add(title: String, link: String): String? {
        val name = NoteActions.fileName(title) ?: return null
        val doc = filled(newCalendar(title, link), get(link))
        return name.takeIf { notes.edit { all -> if (all.any { it.name.equals(name, true) }) emptyMap() else mapOf(name to doc) } }
    }

    /** Refreshes every calendar, even if one of them fails. */
    override suspend fun sync() {
        var failure: IOException? = null
        for (book in notes.notebooks.value) {
            val link = calendarLink(book) ?: continue
            try {
                val text = get(link)
                notes.access {
                    isOwn = true
                    val now = notebooks.named(book.name)
                    // The user may have changed the name or the color in the meantime.
                    if (now != null && calendarLink(now) == link) write(book.name, filled(now.doc, text).text())
                }
            } catch (e: IOException) {
                val known = Syncer.explain(e)
                failure = SyncFailure(known.kind, "${book.label()}: ${known.detail}")
            }
        }
        failure?.let { throw it }
    }

    private companion object { const val MOST_BYTES = 32L shl 20 }
}
