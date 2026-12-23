package com.collintfr.reorgz.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import java.nio.charset.Charset

/** The first steps. The user can skip each one except the folder, and come back from Settings. */
@Composable
fun SetupScreen() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val missing by ui.graph.notes.missing.collectAsState()
    var step by rememberSaveable { mutableIntStateOf(0) }
    val titles = listOf(R.string.setup_folder, R.string.reminders_and_alarms, R.string.sync, R.string.thoughty)
    val hasFolder = remember(settings.folder) { ui.graph.folder } != null && !missing
    BackHandler(step > 0) { step-- }
    Page(stringResource(titles[step]), back = settings.ready) { space ->
        Column(Modifier.fillMaxSize().padding(space).imePadding()) {
            LinearProgressIndicator({ (step + 1f) / titles.size }, Modifier.fillMaxWidth())
            // Each step starts at the top.
            val scroll = remember(step) { androidx.compose.foundation.ScrollState(0) }
            Column(Modifier.weight(1f).verticalScroll(scroll).padding(16.dp)) {
                Hint(stringResource(R.string.setup_step, step + 1, titles.size))
                when (step) {
                    0 -> { Text(stringResource(R.string.welcome_text), Modifier.padding(vertical = 8.dp)); FolderChoice() }
                    1 -> ReminderStep()
                    2 -> { Text(stringResource(R.string.setup_sync), Modifier.padding(vertical = 8.dp)); SyncWays() }
                    else -> { Text(stringResource(R.string.setup_thoughty), Modifier.padding(vertical = 8.dp)); ThoughtyParts(all = false) }
                }
            }
            Row2Padded {
                if (step > 0) TextButton({ step-- }) { Text(stringResource(R.string.back)) }
                Spacer(Modifier.weight(1f))
                Button({ if (step < titles.lastIndex) step++ else { ui.graph.settings.update { it.copy(ready = true) }; ui.root(Place.Agenda) } }, enabled = hasFolder) {
                    Text(stringResource(if (step < titles.lastIndex) R.string.next else R.string.finish_setup))
                }
            }
        }
    }
}

@Composable
private fun Row2Padded(content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) = Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) { Row2(content) }

@Composable
private fun ReminderStep() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val s = settings.reminders
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
    Text(stringResource(R.string.setup_reminders), Modifier.padding(vertical = 8.dp))
    PhoneChecks(always = true)
    Heading(R.string.usual_style)
    Hint(R.string.setup_style)
    StylePicker(s.style) { v -> ui.graph.settings.update { it.copy(reminders = it.reminders.copy(style = v)) } }
    Heading(R.string.sound)
    SoundPicker(s.sound) { v -> ui.graph.settings.update { it.copy(reminders = it.reminders.copy(sound = v)) } }
    Hint(R.string.setup_stop_ways)
}

/** Reads an old notebook with the encoding that the user picks, and saves it as UTF-8. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EncodingScreen(notebook: String) {
    val ui = LocalUi.current
    var pick by rememberSaveable { mutableStateOf("windows-1252") }
    var text by remember { mutableStateOf<String?>("") }
    LaunchedEffect(pick) { text = ui.graph.notes.preview(notebook, Charset.forName(pick)) }
    ColumnPage(stringResource(R.string.convert_utf8)) {
        Text(stringResource(R.string.convert_about))
        Heading(R.string.text_language)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "windows-1252" to R.string.enc_western, "windows-1250" to R.string.enc_central, "windows-1251" to R.string.enc_cyrillic, "windows-1253" to R.string.enc_greek,
                "windows-1254" to R.string.enc_turkish, "Shift_JIS" to R.string.enc_japanese, "EUC-KR" to R.string.enc_korean, "GB18030" to R.string.enc_chinese,
            ).forEach { (id, name) -> FilterChip(pick == id, { pick = id }, { Text(stringResource(name)) }) }
        }
        Heading(R.string.preview)
        Hint(R.string.convert_check)
        // Only these lines can look different.
        val lines = text?.lines()?.filter { l -> l.any { it.code > 127 } }?.take(12)
        Text(lines?.joinToString("\n") ?: stringResource(R.string.file_problem), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        Button({ ui.back(); ui.run { if (ui.graph.actions.convert(notebook, Charset.forName(pick))) ui.sayWithUndo(R.string.converted) } }, Modifier.fillMaxWidth(), enabled = lines != null) { Text(stringResource(R.string.convert_utf8)) }
    }
}
