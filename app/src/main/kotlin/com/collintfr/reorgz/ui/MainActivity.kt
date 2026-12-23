package com.collintfr.reorgz.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import com.collintfr.reorgz.app
import com.collintfr.reorgz.core.find
import com.collintfr.reorgz.core.ref
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val incoming = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming.value = intent
        setContent { ReOrgz(app.graph, incoming) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = intent
    }

    override fun onStart() {
        super.onStart()
        // Files can change while the app is in the background.
        app.graph.let { g -> g.scope.launch { g.notes.reload(); g.applyFinished() } }
    }

    companion object {
        const val OPEN = "open"
        const val SCREEN = "screen"
        const val DAY = "day"
        const val AGENDA = "agenda"
        const val THOUGHTY = "thoughty"
        const val SYNC = "sync"
        const val CAPTURE = "capture"
        const val VOICE = "voice"
    }
}

data class Capture(val text: String = "", val voice: Boolean = false, val notebook: String? = null, val day: LocalDate? = null)

/** The whole app. */
@Composable
fun ReOrgz(graph: Graph, incoming: MutableStateFlow<Intent?> = MutableStateFlow(null), ui: Ui = rememberUi(graph)) {
    val settings by graph.settings.flow.collectAsState()
    val intent by incoming.collectAsState()
    var capture by remember { mutableStateOf<Capture?>(null) }
    val keep = rememberSaveableStateHolder()

    LaunchedEffect(intent) {
        val i = intent ?: return@LaunchedEffect
        incoming.update { null }
        i.getStringExtra(MainActivity.OPEN)?.let { handle ->
            graph.notes.loaded.first { it }
            graph.notes.notebooks.value.find(handle)?.let { ui.root(Place.Agenda); ui.go(Place.Note(it.notebook.ref(it.index))) } ?: ui.say(R.string.note_gone)
        }
        i.getStringExtra(MainActivity.DAY)?.let { ui.root(Place.Calendar(LocalDate.parse(it))) }
        when (i.getStringExtra(MainActivity.SCREEN)) {
            MainActivity.AGENDA -> ui.root(Place.Agenda)
            MainActivity.THOUGHTY -> ui.root(Place.Thoughty)
            MainActivity.SYNC -> { ui.root(Place.Notebooks); ui.go(Place.Sync) }
            MainActivity.CAPTURE -> capture = Capture()
            MainActivity.VOICE -> capture = Capture(voice = true)
        }
        if (i.action == Intent.ACTION_SEND) capture = Capture(listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT)).joinToString("\n"))
    }

    ReOrgzTheme(settings) {
        CompositionLocalProvider(LocalUi provides ui) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                if (!settings.ready) Welcome() else {
                    BackHandler(ui.places.size > 1) { ui.back() }
                    Column(Modifier.fillMaxSize()) {
                        val place = ui.here
                        val isMain = place is Place.Agenda || place is Place.Calendar || place is Place.Notebooks || place is Place.Thoughty
                        Box(Modifier.weight(1f).then(if (isMain) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                            keep.SaveableStateProvider(place.toString()) { Show(place) { capture = it } }
                        }
                        if (isMain) Bar(place)
                    }
                    capture?.let { c -> if (c.voice) VoiceSheet({ capture = null }) else CaptureSheet(c) { capture = null } }
                }
            }
        }
    }
}

@Composable
fun rememberUi(graph: Graph): Ui {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember { Ui(graph, context, scope) }
}

@Composable
private fun Bar(place: Place) {
    val ui = LocalUi.current
    val chat by ui.graph.thoughty.state.collectAsState()
    NavigationBar {
        listOf(
            Triple(Place.Agenda, Icons.Default.Checklist, R.string.agenda), Triple(Place.Calendar(), Icons.Default.CalendarMonth, R.string.calendar),
            Triple(Place.Notebooks, Icons.AutoMirrored.Filled.MenuBook, R.string.notebooks), Triple(Place.Thoughty, Icons.Default.AutoAwesome, R.string.thoughty),
        ).forEach { (to, icon, name) ->
            NavigationBarItem(
                place::class == to::class, { ui.root(to) },
                { BadgedBox({ if (to == Place.Thoughty && chat.openCards.isNotEmpty()) Badge { Text(chat.openCards.size.toString()) } }) { Icon(icon, null) } },
                label = { Text(stringResource(name)) },
            )
        }
    }
}

@Composable
private fun Show(place: Place, capture: (Capture) -> Unit) {
    when (place) {
        Place.Agenda -> AgendaScreen(capture)
        is Place.Calendar -> CalendarScreen(place.day, capture)
        Place.Notebooks -> NotebooksScreen(capture)
        Place.Thoughty -> ThoughtyScreen { capture(Capture(voice = true)) }
        is Place.Outline -> OutlineScreen(place.notebook, capture)
        is Place.Note -> NoteScreen(place.ref)
        is Place.Editor -> EditorScreen(place.notebook, place.ref)
        is Place.Search -> SearchScreen(place.query)
        Place.Sync -> SyncScreen()
        Place.WebDavSetup -> WebDavScreen()
        Place.GitSetup -> GitScreen()
        Place.SyncthingSetup -> SyncthingScreen()
        is Place.Conflict -> ConflictScreen(place.key)
        is Place.History -> HistoryScreen(place.notebook)
        Place.Settings -> SettingsScreen()
        Place.ReminderSetup -> ReminderScreen()
        Place.ThoughtySetup -> ThoughtySetupScreen()
        Place.StopWays -> StopWaysScreen()
        is Place.Learn -> LearnScreen(place.code)
        is Place.PickFolder -> FolderScreen()
    }
}

/** The first steps: access to files, a folder, and notifications. */
@Composable
private fun Welcome() {
    val ui = LocalUi.current
    var allowed by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { allowed = Environment.isExternalStorageManager() }
    val notices = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    if (!allowed) return WelcomePage { files.launch(allFilesIntent(ui.context)) }
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notices.launch(Manifest.permission.POST_NOTIFICATIONS) }
    FolderScreen(first = true)
}
