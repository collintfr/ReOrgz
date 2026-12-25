package com.collintfr.reorgz.ui

import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.Trigger
import com.collintfr.reorgz.core.calendarLink
import com.collintfr.reorgz.core.readCalendarLink
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.sync.Syncer
import java.io.IOException

/** The user's calendar links. [start] fills in the link that the user pressed in a note. */
@Composable
fun CalendarsScreen(start: String) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val data by ui.graph.syncData.flow.collectAsState()
    val running by ui.graph.syncer.running.collectAsState()
    var title by remember { mutableStateOf("") }
    var link by remember { mutableStateOf(start) }
    var trouble by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    ColumnPage(stringResource(R.string.calendars)) {
        Hint(R.string.calendars_hint)
        val mine = books.mapNotNull { b -> calendarLink(b)?.let { b to it } }
        mine.forEach { (book, address) ->
            // The whole link opens the calendar for anyone, so show only the place it comes from.
            ListItem(
                { Text(book.label()) }, Modifier.clickable { ui.go(Place.Outline(book.name)) }, supportingContent = { Text(address.toUri().host.orEmpty()) },
                trailingContent = { Press(Icons.Default.Delete, R.string.remove_calendar) { ui.run { ui.graph.actions.deleteNotebook(book.name); ui.sayWithUndo(R.string.calendar_removed, book.label()) } } },
            )
        }
        if (mine.isNotEmpty()) {
            data.health[Service.CALENDARS]?.let { Hint(healthText(it)) }
            OutlinedButton({ ui.run { ui.graph.syncer.run(Trigger.YOU, Service.CALENDARS) } }, enabled = running == null) { Text(stringResource(R.string.refresh_calendars)) }
        }
        Heading(R.string.add_calendar)
        Field(R.string.name, title) { title = it }
        Field(R.string.calendar_link, link, R.string.calendar_link_hint) { link = it.trim() }
        val address = readCalendarLink(link)
        Button({
            busy = true; trouble = ""
            ui.run {
                try {
                    val name = ui.graph.calendars.add(title, address!!)
                    if (name == null) trouble = ui.text(R.string.calendar_name_taken) else { title = ""; link = ""; ui.say(R.string.calendar_added) }
                } catch (e: IOException) { trouble = ui.text(R.string.calendar_problem) + "\n" + Syncer.explain(e).detail } finally { busy = false }
            }
        }, enabled = !busy && title.isNotBlank() && address != null) { Text(stringResource(R.string.add_calendar)) }
        if (trouble.isNotEmpty()) Text(trouble, color = MaterialTheme.colorScheme.error)
    }
}
