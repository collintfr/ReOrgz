package com.collintfr.reorgz.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.Button
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*

@Composable
fun Link(title: Int, about: String, onClick: () -> Unit) = ListItem({ Text(stringResource(title)) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(about) })

/** Light or dark, and the colors. */
@Composable
fun LookSettings() {
    val ui = LocalUi.current
    val s by ui.graph.settings.flow.collectAsState()
    fun change(block: (AppSettings) -> AppSettings) { ui.graph.settings.update(block) }
    Heading(R.string.look)
    Chips {
        listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark).forEach { (t, name) -> Choice(s.theme == t, name) { change { it.copy(theme = t) } } }
    }
    if (isPhone()) Toggle(R.string.phone_colors, s.phoneColors, R.string.phone_colors_hint) { v -> change { it.copy(phoneColors = v) } }
    Toggle(R.string.pure_black, s.pureBlack, R.string.pure_black_hint) { v -> change { it.copy(pureBlack = v) } }
}

/** What the pages show. */
@Composable
fun PageSettings() {
    val ui = LocalUi.current
    val s by ui.graph.settings.flow.collectAsState()
    fun change(block: (AppSettings) -> AppSettings) { ui.graph.settings.update(block) }
    Heading(R.string.agenda)
    Stepper(s.agendaDays, 1..60, pluralStringResource(R.plurals.days, s.agendaDays, s.agendaDays)) { v -> change { it.copy(agendaDays = v) } }
    Label(R.string.upcoming)
    Hint(R.string.upcoming_hint)
    Stepper(s.upcomingDays, 1..90, pluralStringResource(R.plurals.days, s.upcomingDays, s.upcomingDays)) { v -> change { it.copy(comingDays = v) } }
    Toggle(R.string.show_text, s.showText, R.string.show_text_hint) { v -> change { it.copy(showText = v) } }
    Toggle(R.string.week_monday, s.weekStartsMonday) { v -> change { it.copy(weekStartsMonday = v) } }

    Heading(R.string.new_notes)
    var inbox by remember { mutableStateOf(s.inbox) }
    Field(R.string.inbox, inbox, R.string.inbox_hint) { v -> inbox = v; newFileName(v)?.let { n -> change { it.copy(inbox = n) } } }
}

@Composable
fun ThoughtySetupScreen() = ColumnPage(stringResource(R.string.thoughty_settings)) { ThoughtyParts(all = true) }

/** A key that many services at home don't need. */
@Composable
private fun OptionalKey(name: String) {
    val ui = LocalUi.current
    var key by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(ui.graph.secrets.has(name)) }
    Field(R.string.optional_key, key, if (saved) R.string.keep_secret else R.string.key_optional, secret = true) { key = it }
    if (key.isNotBlank()) OutlinedButton({ ui.graph.secrets[name] = key.trim(); key = ""; saved = true; ui.say(R.string.key_saved) }) { Text(stringResource(R.string.save_key)) }
    else if (saved) OutlinedButton({ ui.graph.secrets[name] = ""; saved = false }) { Text(stringResource(R.string.remove_key)) }
}

/** The link to the user's own server, which runs Thoughty. */
@Composable
fun ColumnScope.ThoughtyParts(all: Boolean) {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val problem by ui.graph.thoughty.problem.collectAsState()
    val link by ui.graph.thoughty.data.collectAsState()
    var address by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var trouble by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    if (leaving) Ask(stringResource(R.string.disconnect_title), stringResource(R.string.disconnect_text), R.string.disconnect, { leaving = false }) { ui.graph.thoughty.disconnect() }
    if (all) Hint(R.string.thoughty_setup_about)
    Heading(R.string.your_server)
    if (settings.server.isNotBlank()) {
        Text(settings.server, style = MaterialTheme.typography.titleMedium)
        val words = problem?.let { ui.graph.explain(it) }
        if (words == null) Hint(R.string.server_connected) else Trouble(words)
        OutlinedButton({ leaving = true }) { Text(stringResource(R.string.disconnect)) }
        if (isPhone()) Toggle(R.string.stay_connected, settings.staysConnected, R.string.stay_connected_hint) { v -> ui.graph.settings.update { it.copy(staysConnected = v) } }
        if (link.state.settings != null) {
            Heading(R.string.behavior)
            Hint(R.string.behavior_hint)
            OutlinedButton({ ui.go(Place.ThoughtyWork) }) { Text(stringResource(R.string.change_behavior)) }
        }
    } else {
        val isPhone = isPhone()
        fun connect(to: Pairing) {
            working = true; trouble = ""
            ui.run {
                try { ui.ask({ trouble = it }) { ui.graph.thoughty.connect(to); if (isPhone) ui.say(R.string.server_connected) } } finally { working = false }
            }
        }
        if (isPhone()) {
            Hint(R.string.server_scan_hint)
            Button({ ui.go(Place.ScanServer) }) { Text(stringResource(R.string.scan_server)) }
        } else {
            // A computer has no camera to scan with, so the server also shows the code as text.
            var line by remember { mutableStateOf("") }
            Hint(R.string.server_paste_hint)
            Field(R.string.server_line, line) { line = it }
            val pairing = remember(line) { readPairing(line.trim()) }
            if (line.isNotBlank() && pairing == null) Trouble(R.string.server_line_problem)
            Button({ connect(pairing!!) }, enabled = !working && pairing != null) { Text(stringResource(R.string.connect)) }
        }
        Hint(R.string.server_type_hint)
        Field(R.string.address, address, R.string.server_address_hint) { address = it.trim() }
        Field(R.string.token, token, secret = true) { token = it.trim() }
        OutlinedButton({ connect(Pairing(address, token)) }, enabled = !working && address.isNotBlank() && token.isNotBlank()) { Text(stringResource(R.string.connect)) }
        if (trouble.isNotEmpty()) Trouble(trouble)
    }
    if (!settings.git.on) {
        Heading(R.string.server_needs_git)
        Hint(R.string.server_needs_git_hint)
        OutlinedButton({
            working = true
            ui.run {
                val isDone = settings.server.isNotBlank() && ui.ask { ui.graph.thoughty.setUpGit() } == true
                working = false
                if (!isDone) ui.go(Place.GitSetup)
            }
        }, enabled = !working) { Text(stringResource(R.string.set_up_git)) }
    }
    val old = remember(settings.thoughty) { oldSettings(settings.thoughty) }
    if (old.isNotEmpty()) {
        Heading(R.string.old_settings)
        Hint(R.string.old_settings_hint)
        Text(old, style = MaterialTheme.typography.bodySmall.mono())
        Row2 {
            OutlinedButton({ ui.graph.device.copy(old) }) { Text(stringResource(R.string.copy)) }
            TextButton({ ui.graph.settings.update { it.copy(thoughty = defaultThoughty().copy(voiceUrl = it.thoughty.voiceUrl, voiceModel = it.thoughty.voiceModel)) } }) { Text(stringResource(R.string.old_settings_forget)) }
        }
    }
    if (all && isPhone()) {
        val s = settings.thoughty
        fun change(next: ThoughtySettings) { ui.graph.settings.update { it.copy(thoughty = next) } }
        Heading(R.string.voice_notes)
        Hint(R.string.voice_hint)
        Field(R.string.voice_address, s.voiceUrl) { change(s.copy(voiceUrl = it.trim())) }
        if (s.voiceUrl.isNotBlank()) {
            Field(R.string.model, s.voiceModel) { change(s.copy(voiceModel = it.trim())) }
            OptionalKey(Secrets.VOICE)
        }
    }
}
