package com.collintfr.reorgz.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material.icons.filled.Alarm
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.app
import kotlinx.coroutines.awaitCancellation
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
        const val ALARMS = "alarms"
        const val THOUGHTY = "thoughty"
        const val CHAT = "chat"
        const val SYNC = "sync"
        const val UPDATES = "updates"
        const val CAPTURE = "capture"
        const val VOICE = "voice"

        /** Opens the app from outside, in the window that it has already. */
        fun intent(context: Context): Intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}

data class Capture(val text: String = "", val notebook: String? = null, val day: LocalDate? = null, val alarm: Boolean = false)

/** The whole app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReOrgz(graph: Graph, incoming: MutableStateFlow<Intent?> = MutableStateFlow(null), ui: Ui = rememberUi(graph)) {
    val settings by graph.settings.flow.collectAsState()
    val intent by incoming.collectAsState()
    var capture by remember { mutableStateOf<Capture?>(null) }
    val keep = rememberSaveableStateHolder()

    // Thoughty's answers arrive while the app is open. A new address starts a new connection.
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(settings.server) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { graph.thoughty.isOpen.value = true; try { graph.thoughty.follow(); awaitCancellation() } finally { graph.thoughty.isOpen.value = false } } }
    LaunchedEffect(Unit) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { try { awaitCancellation() } finally { graph.thoughty.finishSoon() } } }
    LaunchedEffect(Unit) { for (why in graph.thoughty.refused) ui.tell(graph.explain(why)) }
    LaunchedEffect(intent) {
        val i = intent ?: return@LaunchedEffect
        incoming.update { null }
        if (!settings.ready) return@LaunchedEffect
        i.getStringExtra(MainActivity.OPEN)?.let { handle ->
            graph.notes.loaded.first { it }
            graph.notes.notebooks.value.let { findHandle(it, handle) }?.let { ui.root(Place.Agenda); ui.go(Place.Note(it)) } ?: ui.say(R.string.note_gone)
        }
        i.getStringExtra(MainActivity.DAY)?.let { ui.root(Place.Calendar(LocalDate.parse(it))) }
        when (i.getStringExtra(MainActivity.SCREEN)) {
            MainActivity.AGENDA -> ui.root(Place.Agenda)
            MainActivity.ALARMS -> ui.root(Place.Alarms)
            MainActivity.THOUGHTY -> { i.getStringExtra(MainActivity.CHAT)?.let { ui.act(Act.OpenChat(it)) }; ui.root(Place.Thoughty) }
            MainActivity.SYNC -> { ui.root(Place.Notebooks); ui.go(Place.Sync) }
            MainActivity.UPDATES -> { ui.root(Place.Agenda); ui.go(Place.Updates) }
            MainActivity.CAPTURE -> capture = Capture()
            // The phone's own voice typing does the listening.
            MainActivity.VOICE -> if (settings.server.isBlank()) capture = Capture() else { ui.act(Act.NewChat); ui.root(Place.Thoughty); ui.typeNow = true }
        }
        if (i.action == Intent.ACTION_SEND) capture = Capture(listOfNotNull(i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT)).joinToString("\n"))
    }

    ReOrgzTheme(settings) {
        CompositionLocalProvider(LocalUi provides ui) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                BackHandler(ui.places.size > 1) { ui.back() }
                Column(Modifier.fillMaxSize()) {
                    val place = ui.here
                    val isMain = place is Place.Agenda || place is Place.Calendar || place is Place.Alarms || place is Place.Notebooks || place is Place.Thoughty
                    // The keyboard covers the bar's place, so hide the bar while the user types.
                    val showBar = isMain && !WindowInsets.isImeVisible
                    Box(Modifier.weight(1f).then(if (showBar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                        keep.SaveableStateProvider(place.toString()) { Show(place) { capture = it } }
                    }
                    if (showBar) Bar(place)
                }
                capture?.let { c -> CaptureSheet(c) { capture = null } }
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
    val link by ui.graph.thoughty.data.collectAsState()
    val needsYou = link.state.chats.any { it.need.isNotEmpty() }
    // Five names must fit on a narrow phone, so they keep one size. Long names would lose their end with large text.
    val (size, gap) = with(LocalDensity.current) { 12.dp.toSp() to 0.4.dp.toSp() }
    NavigationBar {
        listOf(
            Triple(Place.Agenda, Icons.Default.Checklist, R.string.agenda), Triple(Place.Calendar(), Icons.Default.CalendarMonth, R.string.calendar),
            Triple(Place.Alarms, Icons.Default.Alarm, R.string.alarms), Triple(Place.Notebooks, Icons.AutoMirrored.Filled.MenuBook, R.string.notebooks), Triple(Place.Thoughty, Icons.Default.AutoAwesome, R.string.thoughty),
        ).forEach { (to, icon, name) ->
            NavigationBarItem(
                place::class == to::class, { ui.root(to) },
                { BadgedBox({ if (to == Place.Thoughty && needsYou) Hand(size = 14.dp) }) { Icon(icon, null, tint = if (to == Place.Thoughty) LocalMarks.current.thoughty else LocalContentColor.current) } },
                label = { Text(stringResource(name), maxLines = 1, softWrap = false, fontSize = size, letterSpacing = gap) },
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
        Place.Thoughty -> ThoughtyScreen()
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
        Place.ThoughtyWork -> ThoughtyWorkScreen()
        Place.Services -> ServicesScreen()
        is Place.SignIn -> SignInScreen(place.program)
        is Place.Calendars -> CalendarsScreen(place.link)
        Place.ScanServer -> ScanServerScreen()
        Place.StopWays -> StopWaysScreen()
        is Place.Learn -> LearnScreen(place.code)
        Place.PickFolder -> FolderScreen()
        Place.Setup -> SetupScreen()
        Place.Alarms -> AlarmsScreen(capture)
        Place.Tasks -> TasksScreen()
        Place.Contacts -> ContactsScreen()
        is Place.Person -> PersonScreen(place.contact)
        Place.Updates -> UpdateScreen()
        is Place.Encoding -> EncodingScreen(place.notebook)
    }
}
