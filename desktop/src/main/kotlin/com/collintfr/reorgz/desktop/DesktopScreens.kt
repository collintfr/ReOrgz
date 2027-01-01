package com.collintfr.reorgz.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.MailProgram
import com.collintfr.reorgz.ui.*
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.openDirectoryPicker
import io.github.vinceglb.filekit.path
import java.io.File

/** The screens that only the desktop has. */
@Composable
fun DesktopScreen(place: Place) = when (place) {
    Place.ThoughtySetup -> ThoughtySetupScreen()
    is Place.SignIn -> SignInPage(place.program)
    Place.PickFolder -> ColumnPage(stringResource(R.string.notebooks_folder)) { FolderChoice() }
    // The phone has pages for its alarms, camera, updates and setup. Nothing here leads to them.
    else -> SettingsPage()
}

@Composable
private fun SettingsPage() {
    val ui = LocalUi.current
    val s by ui.graph.settings.flow.collectAsState()
    ColumnPage(stringResource(R.string.settings)) {
        Link(R.string.sync, stringResource(R.string.sync_about)) { ui.go(Place.Sync) }
        Link(R.string.calendars, stringResource(R.string.calendars_about)) { ui.go(Place.Calendars()) }
        Link(R.string.thoughty, stringResource(R.string.thoughty_about)) { ui.go(Place.ThoughtySetup) }
        if (s.server.isNotBlank()) Link(R.string.services, stringResource(R.string.services_about)) { ui.go(Place.Services) }
        Link(R.string.notebooks_folder, ui.graph.folder?.path?.path ?: stringResource(R.string.folder_about)) { ui.go(Place.PickFolder) }
        Toggle(R.string.desktop_notices, s.notifies, R.string.desktop_notices_hint) { v -> ui.graph.settings.update { it.copy(notifies = v) } }
        LookSettings()
        PageSettings()
    }
}

/** The folder with the user's notes: typed, or chosen in a window. */
@Composable
fun FolderChoice() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val books by ui.graph.notes.notebooks.collectAsState()
    val missing by ui.graph.notes.missing.collectAsState()
    var address by remember(settings.folder) { mutableStateOf(settings.folder.ifBlank { File(System.getProperty("user.home"), "org").path }) }
    var isBad by remember { mutableStateOf(false) }
    fun use(path: String) = ui.run {
        val home = System.getProperty("user.home")
        val folder = File(if (path == "~" || path.startsWith("~/")) home + path.drop(1) else path.trim())
        isBad = !folder.isAbsolute || !(folder.isDirectory || folder.mkdirs()) || !folder.canWrite()
        if (!isBad) ui.graph.useFolder(folder.path.trimEnd('/'))
    }
    Hint(R.string.choose_folder_hint)
    Field(R.string.folder_address, address, R.string.folder_address_hint) { address = it; isBad = false }
    Row2 {
        Button({ use(address) }, enabled = address.isNotBlank() && address != settings.folder) { Text(stringResource(R.string.use_folder)) }
        OutlinedButton({ ui.run { FileKit.openDirectoryPicker(dialogSettings = FileKitDialogSettings(title = ui.text(R.string.choose_folder)))?.let { address = it.path; use(it.path) } } }) { Text(stringResource(R.string.choose_folder)) }
    }
    if (isBad) Trouble(R.string.folder_bad)
    else if (settings.folder.isNotBlank()) if (missing) Trouble(R.string.check_files) else Hint(pluralStringResource(R.plurals.org_files_here, books.size, books.size))
}

/** Opens the server's page for an email program in the browser. */
@Composable
private fun SignInPage(program: MailProgram) = ColumnPage(stringResource(R.string.services)) {
    val ui = LocalUi.current
    var trouble by remember { mutableStateOf("") }
    LaunchedEffect(program) {
        val address = ui.ask({ trouble = it }) { ui.graph.thoughty.signIn(program) } ?: return@LaunchedEffect
        if (ui.graph.device.open(address)) ui.back() else trouble = ui.text(R.string.link_no_app)
    }
    if (trouble.isEmpty()) Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } else Trouble(trouble)
}

/** The first steps. Only the folder is needed, and the rest can wait. */
@Composable
fun SetupView() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val missing by ui.graph.notes.missing.collectAsState()
    var step by remember { mutableIntStateOf(0) }
    // Some buttons here open a page of their own, such as the one for Git.
    if (ui.places.size > 1) return Show(ui.here) { }
    val titles = listOf(R.string.setup_folder, R.string.thoughty, R.string.sync)
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(Modifier.width(600.dp).fillMaxHeight(0.85f)) {
            LinearProgressIndicator({ (step + 1f) / titles.size }, Modifier.fillMaxWidth())
            Page(stringResource(titles[step]), back = false) { space ->
                val scroll = remember(step) { ScrollState(0) }
                Column(Modifier.fillMaxSize().padding(space)) {
                    Column(Modifier.weight(1f).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 8.dp)) {
                        Hint(stringResource(R.string.setup_step, step + 1, titles.size))
                        when (step) {
                            0 -> { Text(stringResource(R.string.welcome_text), Modifier.padding(vertical = 8.dp)); FolderChoice() }
                            1 -> { Text(stringResource(R.string.setup_thoughty), Modifier.padding(vertical = 8.dp)); ThoughtyParts(all = false) }
                            else -> { Text(stringResource(R.string.setup_sync_desktop), Modifier.padding(vertical = 8.dp)); SyncWays() }
                        }
                    }
                    Row2(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        if (step > 0) TextButton({ step-- }) { Text(stringResource(R.string.back)) }
                        Spacer(Modifier.weight(1f))
                        Button({ if (step < titles.lastIndex) step++ else ui.graph.settings.update { it.copy(ready = true) } }, enabled = settings.folder.isNotBlank() && !missing) {
                            Text(stringResource(if (step < titles.lastIndex) R.string.next else R.string.finish_setup))
                        }
                    }
                }
            }
        }
    }
}
