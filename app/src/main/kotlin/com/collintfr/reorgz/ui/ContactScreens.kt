package com.collintfr.reorgz.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.UUID

/** The first letter of the name, in a circle. */
@Composable
private fun Initial(name: String) = Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), Alignment.Center) {
    Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.titleMedium)
}

/** The people on the user's server. The ones that they wrote to last come first. */
@Composable
fun ContactsScreen() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val link by ui.graph.thoughty.data.collectAsState()
    var words by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Contact>?>(null) }
    var trouble by remember { mutableStateOf("") }
    fun share(on: Boolean) {
        ui.graph.settings.update { it.copy(sendsContacts = on) }
        ui.run { ui.ask { ui.graph.thoughty.refresh() } }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) share(true) else ui.say(R.string.contacts_permission) }
    // Search after a short rest, so that each letter doesn't make a request.
    LaunchedEffect(words, link.contacts) {
        if (found != null) delay(250)
        ui.ask({ trouble = it }) { found = ui.graph.thoughty.findContacts(words); trouble = "" }
    }
    Page(stringResource(R.string.contacts)) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                    SoftField(words, hint = R.string.search_contacts, start = { Icon(Icons.Default.Search, null) }) { words = it }
                    Toggle(R.string.phone_contacts, settings.sendsContacts, R.string.phone_contacts_hint) { on ->
                        if (!on || ui.context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) share(on) else ask.launch(Manifest.permission.READ_CONTACTS)
                    }
                    if (trouble.isNotEmpty()) Trouble(trouble)
                    if (found?.isEmpty() == true) Hint(if (words.isBlank()) R.string.no_contacts else R.string.no_contact_fits)
                }
            }
            val all = found.orEmpty()
            items(all.size, { all[it].id }) { i ->
                val c = all[i]
                val name = contactTitle(c)
                ListItem(
                    { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, Modifier.clickable { ui.go(Place.Person(c)) }, leadingContent = { Initial(name) },
                    supportingContent = (c.addresses + c.phones).filter { it != name }.takeIf { it.isNotEmpty() }?.let { { Text(it.joinToString(", "), maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                    trailingContent = if (c.tells) ({ Icon(Icons.Default.NotificationsActive, stringResource(R.string.always_tell), Modifier.size(20.dp), LocalMarks.current.thoughty) }) else null,
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
    }
}

/** One person: how to reach them, the note about them and their newest email. */
@Composable
fun PersonScreen(contact: Contact) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var mail by remember { mutableStateOf<List<ContactMail>?>(null) }
    var trouble by remember { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    val name = contactTitle(contact)
    val note = remember(contact, books) { contactNote(contact, books) }
    LaunchedEffect(contact.id) { ui.ask({ trouble = it }) { mail = ui.graph.thoughty.mailWith(contact) } }
    // The user can leave while the server works, so change only this person's own screen.
    suspend fun change(change: ContactChange) = ui.ask {
        val new = ui.graph.thoughty.changeContact(contact, change)
        val at = ui.places.indexOfLast { it is Place.Person && it.contact.id == new.id }
        if (at >= 0) ui.places[at] = Place.Person(new)
    }
    fun makeNote() = ui.run {
        val id = UUID.randomUUID().toString()
        val home = contactsNotebook()
        if (ui.graph.notes.notebooks.value.named(home) == null) ui.graph.actions.createNotebook(home.removeSuffix(".org"))
        val ref = ui.graph.actions.add(home, null) { Document.parse(newContactNote(contact, id)).entry(0) }
        if (ref == null) ui.say(R.string.not_saved) else { change(ContactChange(null, id)); if ((ui.here as? Place.Person)?.contact?.id == contact.id) ui.go(Place.Note(ref)) }
    }
    fun use(ref: EntryRef) = ui.run {
        val id = ui.graph.notes.notebooks.value.let { all -> findEntry(all, ref) }?.entry?.property("ID") ?: UUID.randomUUID().toString().also { new -> ui.graph.actions.change(ref) { it.withProperty("ID", new) } }
        change(ContactChange(null, id))
    }
    if (picking) PickNote(name, { picking = false }) { picking = false; use(it) }
    Page(name, actions = { Press(Icons.Default.AutoAwesome, R.string.ask_thoughty, LocalMarks.current.thoughty) { ui.askAboutThese(listOf(About.Contact(name, contact.addresses, contact.phones))) } }) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space).padding(horizontal = 16.dp)) {
            item {
                Column(Modifier.fillMaxWidth()) {
                    (contact.addresses + contact.phones).forEach { Text(it, Modifier.padding(vertical = 2.dp)) }
                    contact.last?.let { Hint(pluralStringResource(R.plurals.wrote_to, contact.sent.toInt(), contact.sent.toInt(), shortDay(it.toLocalDate()))) }
                    Toggle(R.string.always_tell, contact.tells, R.string.always_tell_hint) { on -> ui.run { change(ContactChange(on, null)) } }
                    Heading(R.string.contact_note)
                    if (note == null) Hint(R.string.contact_note_hint) else Text(plain(note.title) + " · " + note.notebook.removeSuffix(".org"))
                    Chips(Modifier.padding(top = 8.dp)) {
                        if (note == null) Button(::makeNote) { Text(stringResource(R.string.make_note)) } else Button({ ui.go(Place.Note(note)) }) { Text(stringResource(R.string.open_note)) }
                        OutlinedButton({ picking = true }) { Text(stringResource(R.string.pick_note)) }
                    }
                    Heading(R.string.recent_email)
                    if (trouble.isNotEmpty()) Trouble(trouble) else if (mail == null) Hint(R.string.loading_email) else if (mail!!.isEmpty()) Hint(R.string.no_recent_email)
                }
            }
            val all = mail.orEmpty()
            items(all.size) { i ->
                val m = all[i]
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text(m.subject.ifBlank { stringResource(R.string.no_subject) }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Hint(listOfNotNull(stringResource(if (m.isOwn) R.string.you_wrote else R.string.they_wrote), m.date?.let { shortTime(it) }, m.account).joinToString(" · "))
                }
            }
        }
    }
}

/** Finds a note by its words. */
@Composable
private fun PickNote(start: String, onClose: () -> Unit, onPick: (EntryRef) -> Unit) = Sheet(stringResource(R.string.pick_note), onClose) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var words by remember { mutableStateOf(start) }
    val hits = remember(books, words) { if (words.isBlank()) emptyList() else searchNotes(books, words, LocalDate.now()).take(20) }
    SoftField(words, hint = R.string.search_label, start = { Icon(Icons.Default.Search, null) }) { words = it }
    if (hits.isEmpty()) Hint(R.string.no_note_fits)
    hits.forEach { (book, ref, e) ->
        Column(Modifier.fillMaxWidth().clickable { onPick(ref) }.padding(vertical = 10.dp)) { Text(plain(e.title)); Hint(book.label()) }
    }
}
