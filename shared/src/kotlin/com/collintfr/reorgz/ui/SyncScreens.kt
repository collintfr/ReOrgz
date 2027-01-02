package com.collintfr.reorgz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.R
import com.collintfr.reorgz.data.Secrets
import com.collintfr.reorgz.sync.Git
import com.collintfr.reorgz.sync.Service
import com.collintfr.reorgz.sync.Syncer
import com.collintfr.reorgz.sync.Version
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private fun moment(millis: Long): String = shortTime(LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneId.systemDefault()))

@Composable
fun healthText(h: Health?): String = when {
    h == null -> stringResource(R.string.not_synced_yet)
    h.failures == 0 -> h.lastSuccess?.let { stringResource(R.string.synced_at, moment(it)) } ?: stringResource(R.string.not_synced_yet)
    else -> stringResource(when (h.lastFailure) { Failure.UNREACHABLE -> R.string.fail_reach; Failure.SERVER -> R.string.fail_server; Failure.SIGN_IN -> R.string.fail_sign_in; else -> R.string.fail_setup }) +
        (if (h.lastFailure == Failure.SIGN_IN || h.lastFailure == Failure.SETUP) "" else " " + stringResource(R.string.next_try, moment(h.nextTry))) + (if (h.detail.isBlank()) "" else "\n" + h.detail)
}

@Composable
fun SyncScreen() {
    val ui = LocalUi.current
    val data by ui.graph.syncData.flow.collectAsState()
    val settings by ui.graph.settings.flow.collectAsState()
    val running by ui.graph.syncer.running.collectAsState()
    ColumnPage(stringResource(R.string.sync)) {
        if (!settings.syncs) Text(stringResource(R.string.sync_off)) else WideButton(if (running == null) R.string.sync_now else R.string.syncing, running == null) { ui.sync() }
        if (running != null) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
        if (data.deletesWaiting > 0) Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                Text(pluralStringResource(R.plurals.deletes_waiting, data.deletesWaiting, data.deletesWaiting))
                Hint(R.string.deletes_hint)
                OutlinedButton({ ui.graph.syncData.update { it.copy(deletesAllowed = true) }; ui.sync() }) { Text(stringResource(R.string.allow_deletes)) }
            }
        }
        if (data.conflicts.isNotEmpty()) {
            Heading(R.string.conflicts)
            Hint(R.string.conflicts_hint)
            data.conflicts.forEach { c -> OutlinedCard({ ui.go(Place.Conflict(c.key)) }, Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Text(stringResource(R.string.conflict_in, c.notebook, stringResource(c.service.label)), Modifier.padding(14.dp)) } }
        }
        Heading(R.string.sync_ways)
        SyncWays()
        Heading(R.string.sync_often)
        Chips {
            listOf(0, 15, 30, 60, 240).forEach { m ->
                Choice(settings.syncMinutes == m, if (m == 0) stringResource(R.string.only_me) else if (m < 60) stringResource(R.string.minutes, m) else pluralStringResource(R.plurals.hours, m / 60, m / 60)) { ui.graph.settings.update { it.copy(syncMinutes = m) } }
            }
        }
        Hint(R.string.sync_wait_hint)
    }
}

/** The ways to sync, and how each one is doing. */
@Composable
fun SyncWays() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val data by ui.graph.syncData.flow.collectAsState()
    listOf(Triple(Service.SYNCTHING, settings.syncthing.on, Place.SyncthingSetup), Triple(Service.WEBDAV, settings.webDav.on, Place.WebDavSetup), Triple(Service.GIT, settings.git.on, Place.GitSetup)).filter { it.first in ui.graph.device.services }.forEach { (s, on, place) ->
        ListItem(
            { Text(stringResource(s.label)) }, Modifier.clickable { ui.go(place) },
            supportingContent = {
                Column {
                    Text(if (on) healthText(data.health[s]) else stringResource(R.string.off))
                    val st = data.syncthing
                    if (s == Service.SYNCTHING && on && st != null) Text(if (!st.folderFound) stringResource(R.string.syncthing_no_folder) else stringResource(R.string.syncthing_status, st.percent, pluralStringResource(R.plurals.devices, st.devices, st.devices)))
                }
            },
        )
    }
}

/** Runs a check and shows the result in words. */
@Composable
private fun TestButton(test: suspend () -> Unit) {
    val ui = LocalUi.current
    var result by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val good = stringResource(R.string.connection_works)
    OutlinedButton({ busy = true; ui.run { result = runCatching { test() }.fold({ good }, { Syncer.explain(it).detail }); busy = false } }, enabled = !busy) { Text(stringResource(if (busy) R.string.testing else R.string.test_connection)) }
    if (result.isNotEmpty()) Text(result, color = if (result == good) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
}

@Composable
fun WebDavScreen() {
    val ui = LocalUi.current
    var s by remember { mutableStateOf(ui.graph.settings.value.webDav) }
    var password by remember { mutableStateOf("") }
    val old = remember { ui.graph.secrets.has(Secrets.WEBDAV) }
    ColumnPage(stringResource(R.string.webdav)) {
        Hint(R.string.webdav_about)
        Toggle(R.string.use_webdav, s.on) { s = s.copy(on = it) }
        Field(R.string.address, s.url, R.string.webdav_address_hint) { s = s.copy(url = it.trim()) }
        Field(R.string.user_name, s.user) { s = s.copy(user = it) }
        Field(R.string.password, password, if (old) R.string.keep_secret else null, secret = true) { password = it }
        Field(R.string.certificate, s.certificate, R.string.certificate_hint, lines = 3, mono = true) { s = s.copy(certificate = it) }
        TestButton { ui.graph.webDav.test(s, password.ifEmpty { ui.graph.secrets[Secrets.WEBDAV] }) }
        WideButton(R.string.save_settings, !s.on || s.url.isNotBlank(), modifier = Modifier.padding(top = 12.dp)) {
            if (password.isNotEmpty()) ui.graph.secrets[Secrets.WEBDAV] = password
            // A new address starts with no shared history, so nothing gets deleted by mistake.
            if (s.url != ui.graph.settings.value.webDav.url) ui.graph.syncData.update { it.copy(shared = emptyMap()) }
            ui.graph.syncData.update { it.copy(health = it.health - Service.WEBDAV) }
            ui.graph.settings.update { it.copy(webDav = s) }
            ui.back(); ui.sync(Service.WEBDAV)
        }
    }
}

@Composable
fun GitScreen() {
    val ui = LocalUi.current
    var s by remember { mutableStateOf(ui.graph.settings.value.git) }
    var token by remember { mutableStateOf("") }
    var key by remember { mutableStateOf(ui.graph.secrets[Secrets.GIT_KEY]) }
    var branches by remember { mutableStateOf(emptyList<String>()) }
    val oldToken = remember { ui.graph.secrets.has(Secrets.GIT_TOKEN) }
    fun save() {
        if (token.isNotEmpty()) ui.graph.secrets[Secrets.GIT_TOKEN] = token
        if (s.url != ui.graph.settings.value.git.url) ui.graph.git.forget()
        ui.graph.syncData.update { it.copy(health = it.health - Service.GIT) }
        ui.graph.settings.update { it.copy(git = s.copy(knownHosts = if (s.knownHosts.isEmpty()) emptyMap() else it.git.knownHosts)) }
    }
    ColumnPage(stringResource(R.string.git)) {
        Hint(R.string.git_about)
        Toggle(R.string.use_git, s.on) { s = s.copy(on = it) }
        Field(R.string.address, s.url, R.string.git_address_hint) { s = s.copy(url = it.trim()) }
        if (s.usesSsh) {
            Heading(R.string.ssh_key)
            val line = Git.publicLine(key)
            if (line == null) OutlinedButton({ key = Git.newKey(); ui.graph.secrets[Secrets.GIT_KEY] = key }) { Text(stringResource(R.string.create_key)) }
            else {
                Hint(R.string.ssh_key_hint)
                SelectionContainer { Text(line, style = MaterialTheme.typography.bodySmall.mono()) }
                TextButton({ ui.graph.device.copy(line); ui.say(R.string.copied) }) { Text(stringResource(R.string.copy_key)) }
            }
            if (s.knownHosts.isNotEmpty()) TextButton({ s = s.copy(knownHosts = emptyMap()) }) { Text(stringResource(R.string.forget_server)) }
        } else {
            Field(R.string.user_name, s.user, R.string.git_user_hint) { s = s.copy(user = it) }
            Field(R.string.token, token, if (oldToken) R.string.keep_secret else R.string.token_hint, secret = true) { token = it }
        }
        Field(R.string.branch, s.branch, R.string.branch_hint) { s = s.copy(branch = it.trim()) }
        Chips { branches.forEach { b -> Choice(s.branch == b, b) { s = s.copy(branch = b) } } }
        TestButton { save(); branches = ui.graph.git.branches() }
        Heading(R.string.author)
        Hint(R.string.author_hint)
        Field(R.string.name, s.authorName) { s = s.copy(authorName = it) }
        Field(R.string.email, s.authorEmail) { s = s.copy(authorEmail = it) }
        WideButton(R.string.save_settings, !s.on || s.url.isNotBlank() && s.branch.isNotBlank(), modifier = Modifier.padding(top = 12.dp)) { save(); ui.back(); ui.sync(Service.GIT) }
    }
}

@Composable
fun SyncthingScreen() {
    val ui = LocalUi.current
    var s by remember { mutableStateOf(ui.graph.settings.value.syncthing) }
    var key by remember { mutableStateOf("") }
    val old = remember { ui.graph.secrets.has(Secrets.SYNCTHING) }
    fun save() {
        if (key.isNotEmpty()) ui.graph.secrets[Secrets.SYNCTHING] = key.trim()
        ui.graph.syncData.update { it.copy(health = it.health - Service.SYNCTHING, syncthing = null) }
        ui.graph.settings.update { it.copy(syncthing = s) }
    }
    ColumnPage(stringResource(R.string.syncthing)) {
        Hint(R.string.syncthing_about)
        Toggle(R.string.use_syncthing, s.on) { s = s.copy(on = it) }
        Heading(R.string.optional_status)
        Hint(R.string.syncthing_key_hint)
        Field(R.string.api_key, key, if (old) R.string.keep_secret else null, secret = true) { key = it }
        Field(R.string.address, s.url) { s = s.copy(url = it.trim()) }
        Field(R.string.syncthing_certificate, s.certificate, R.string.syncthing_certificate_hint, lines = 3, mono = true) { s = s.copy(certificate = it) }
        TestButton { save(); withContext(Dispatchers.IO) { ui.graph.syncthing.status(rescan = false) } }
        WideButton(R.string.save_settings, modifier = Modifier.padding(top = 12.dp)) { save(); ui.back(); ui.sync(Service.SYNCTHING) }
    }
}

/** Shows both versions of each part that changed twice. */
@Composable
fun ConflictScreen(key: String) {
    val ui = LocalUi.current
    val data by ui.graph.syncData.flow.collectAsState()
    val books by ui.graph.notes.notebooks.collectAsState()
    val pending = data.conflicts.firstOrNull { it.key == key }
    var choices by remember { mutableStateOf(emptyMap<String, Keep>()) }
    ColumnPage(stringResource(R.string.choose_version)) {
        if (pending == null) return@ColumnPage Text(stringResource(R.string.conflict_gone))
        val mine = books.named(pending.notebook)?.doc?.text().orEmpty()
        val parts = remember(pending, mine) { merge(pending.base, mine, pending.theirs).conflicts }
        Text(stringResource(R.string.conflict_about, pending.notebook))
        parts.forEach { c ->
            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(14.dp), Arrangement.spacedBy(8.dp)) {
                    Text(c.path.joinToString(" › ") { plain(it) }.ifEmpty { pending.notebook }, style = MaterialTheme.typography.titleMedium)
                    Hint(when (c.part) { Part.HEADING -> R.string.part_heading; Part.DATES -> R.string.part_dates; Part.PROPERTIES -> R.string.part_properties; Part.TEXT -> R.string.part_text; Part.REMOVED_HERE -> R.string.part_removed_here; Part.REMOVED_THERE -> R.string.part_removed_there; Part.FILE_START -> R.string.part_start })
                    @Composable
                    fun Version(label: Int, text: String, keep: Keep) = OutlinedCard({ choices = choices + (c.id to keep) }, Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Choice(choices[c.id] == keep, label) { choices = choices + (c.id to keep) }
                            if (text.isNotEmpty()) Text(text.trimEnd(), style = MaterialTheme.typography.bodySmall.mono())
                        }
                    }
                    val gone = stringResource(R.string.deleted_text)
                    Version(R.string.keep_mine, c.mine.ifBlank { gone }, Keep.MINE)
                    Version(R.string.keep_theirs, c.theirs.ifBlank { gone }, Keep.THEIRS)
                    if (c.part != Part.REMOVED_HERE && c.part != Part.REMOVED_THERE) Version(R.string.keep_both, "", Keep.BOTH)
                }
            }
        }
        WideButton(R.string.save_choices, parts.all { it.id in choices }) {
            ui.run {
                if (ui.graph.merging.settle(ui.graph.notes, pending, choices)) { ui.back(); ui.say(R.string.conflict_settled); ui.graph.syncer.run(Trigger.YOU, pending.service) }
                else ui.say(R.string.conflict_changed)
            }
        }
    }
}

@Composable
fun HistoryScreen(notebook: String) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var versions by remember { mutableStateOf<List<Version>?>(null) }
    var open by remember { mutableStateOf<Version?>(null) }
    var text by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    LaunchedEffect(notebook) { versions = runCatching { ui.graph.git.history(notebook) }.getOrDefault(emptyList()) }
    LaunchedEffect(open) { text = null; open?.let { text = runCatching { ui.graph.git.textAt(notebook, it.id) }.getOrNull().orEmpty() } }
    if (asking && text != null) Ask(stringResource(R.string.restore_title), stringResource(R.string.restore_text), R.string.restore_version, { asking = false }) {
        ui.run { ui.graph.notes.edit { mapOf(notebook to Document.parse(text!!)) }; ui.back(); ui.sayWithUndo(R.string.version_restored) }
    }
    Page(stringResource(R.string.history_of, notebook)) { space ->
        LazyColumn(Modifier.fillMaxSize().padding(space)) {
            val list = versions
            if (list == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) } else if (list.isEmpty()) item { Text(stringResource(R.string.no_history), Modifier.padding(16.dp)) }
            items(list?.size ?: 0) { i ->
                val v = list!![i]
                ListItem({ Text(moment(v.time)) }, Modifier.clickable { open = if (open == v) null else v }, supportingContent = { Text("${v.author}: ${v.message}") })
                if (open == v) Column(Modifier.padding(horizontal = 16.dp)) {
                    Hint(R.string.history_diff_hint)
                    text?.let { old -> DiffView(books.named(notebook)?.doc?.text().orEmpty(), old); OutlinedButton({ asking = true }) { Text(stringResource(R.string.restore_version)) } }
                }
            }
        }
    }
}
