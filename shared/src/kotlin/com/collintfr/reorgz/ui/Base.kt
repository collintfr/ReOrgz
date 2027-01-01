package com.collintfr.reorgz.ui

import androidx.compose.ui.platform.LocalLocale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.collintfr.reorgz.sync.Service
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.format.TextStyle as NameStyle
import java.util.Locale
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.Device
import com.collintfr.reorgz.Graph
import com.collintfr.reorgz.R
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.agent.LinkFailure
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.logging.Level
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

sealed interface Place {
    data object Agenda : Place
    data class Calendar(val day: LocalDate? = null) : Place
    data object Notebooks : Place
    data object Thoughty : Place
    data class Outline(val notebook: String) : Place
    data class Note(val ref: EntryRef) : Place
    data class Editor(val notebook: String, val ref: EntryRef? = null) : Place
    data class Search(val query: String = "") : Place
    data object Sync : Place
    data object WebDavSetup : Place
    data object GitSetup : Place
    data object SyncthingSetup : Place
    data class Conflict(val key: String) : Place
    data class History(val notebook: String) : Place
    data object Settings : Place
    data object ReminderSetup : Place
    data object ThoughtySetup : Place
    data object ThoughtyWork : Place
    data object Services : Place
    data class SignIn(val program: MailProgram) : Place
    data object ScanServer : Place
    data class Calendars(val link: String = "") : Place
    data object StopWays : Place
    data class Learn(val code: Boolean) : Place
    data object PickFolder : Place
    data object Setup : Place
    data object Alarms : Place
    data object Tasks : Place
    data object Contacts : Place
    data class Person(val contact: Contact) : Place { override fun toString() = "Person ${contact.id}" }
    data object Updates : Place
    data class Encoding(val notebook: String) : Place
}

/** What every screen can reach: the app's parts, the way between screens, and short messages. */
class Ui(val graph: Graph, val scope: CoroutineScope) {
    val places = mutableStateListOf(if (graph.settings.value.ready && graph.folder != null) Place.Agenda else Place.Setup)
    val snack = SnackbarHostState()
    val here: Place get() = places.last()
    /** True when the chat must open with the keyboard ready. */
    var typeNow by mutableStateOf(false)
    /** What the next message to Thoughty is about. */
    var about by mutableStateOf(emptyList<About>())

    /** Takes a place that the desktop app opens in another tab or panel. Returns false if this page goes there itself. */
    var onGo: ((Place) -> Boolean)? = null
    /** Hides the panel that this page is in, or null if it isn't in one. */
    var onHide: (() -> Unit)? = null
    /** Approves the card on top, or rejects it. It is null if there is no card that the user can decide now. */
    var decide: ((Boolean) -> Unit)? = null
    /** Opens a place in a new tab, on a device that has tabs. */
    var onNewTab: ((Place) -> Unit)? = null
    /** Saves what the user types on this page. Returns false if that isn't possible. It is null if nothing changed. */
    var save by mutableStateOf<(suspend () -> Boolean)?>(null)

    fun go(place: Place) { if (place != here && onGo?.invoke(place) != true) places += place }
    /** Leaves a page that saves itself. If [save] went well, the page is over. */
    fun saved(then: Place) { if (places.size > 1) back() else replace(then) }
    fun back() { if (places.size > 1) places.removeAt(places.size - 1) }
    fun root(place: Place) { places.clear(); places += place }
    fun replace(place: Place) { places[places.size - 1] = place }
    /** Finishes the work even if the screen closes, and tells the user if a file can't be saved. */
    fun run(block: suspend () -> Unit): Job = scope.launch { withContext(NonCancellable) { try { block() } catch (_: LockedNotebook) { say(R.string.calendar_locked) } catch (e: IOException) { LOG.log(Level.WARNING, "Can't save", e); say(R.string.file_problem) } } }

    /** Opens an org link from the notebook [from]. */
    fun open(link: String, from: String) {
        when (val t = resolveLink(link, from, graph.notes.notebooks.value)) {
            is LinkTarget.Note -> go(Place.Note(t.v1))
            is LinkTarget.Book -> go(Place.Outline(t.v1))
            is LinkTarget.Web -> if (isCalendarLink(t.v1)) go(Place.Calendars(t.v1)) else view(t.v1)
            is LinkTarget.File -> graph.folder?.share(t.v1)?.let(::view) ?: say(R.string.link_gone)
            null -> say(R.string.link_gone)
        }
    }

    private fun view(address: String) { if (!graph.device.open(address)) say(R.string.link_no_app) }

    /** Returns what [work] gets from the server. If that fails, it gives [onFail] the reason and returns null. */
    suspend fun <T> ask(onFail: (String) -> Unit = ::tell, work: suspend () -> T): T? =
        try { work() } catch (e: LinkFailure) { onFail(graph.explain(e)); null }

    /** Asks the server to do something. If that fails, it says why and doesn't call [onDone]. */
    fun act(act: Act, onDone: () -> Unit = {}) = run { ask { graph.thoughty.act(act); onDone() } }

    /** True if Thoughty may see this notebook. Hiding a notebook also hides its archive. */
    fun canAsk(notebook: String): Boolean {
        fun base(name: String) = name.removeSuffix("_archive").removeSuffix(".org").lowercase()
        return graph.settings.value.server.isNotBlank() && graph.thoughty.state.settings?.hiddenNotebooks.orEmpty().none { base(it) == base(notebook) }
    }

    /** Opens a new chat about these notes, ready for the user's words. The open chat stays in the list. */
    fun askAbout(notes: List<EntryRef>) = askAboutThese(notes.map { About.Note(it) })

    fun askAboutThese(all: List<About>) {
        if (graph.thoughty.state.chat.messages.isNotEmpty()) act(Act.NewChat)
        about = all
        typeNow = true
        go(Place.Thoughty)
    }

    fun sync(only: Service? = null) = run { graph.syncer.run(Trigger.YOU, only) }

    fun delete(ref: EntryRef, inside: Int = 0) = run { graph.actions.delete(ref); offerUndo(R.string.deleted, inside) }

    /** Archives a note, or brings it back from an archive. */
    fun archive(ref: EntryRef, inside: Int = 0) = run {
        if (ref.isArchived) graph.actions.restore(ref) else graph.actions.archive(ref)
        offerUndo(if (ref.isArchived) R.string.restored else R.string.archived, inside)
    }

    private fun offerUndo(done: Int, inside: Int) =
        offerUndo(text(done) + if (inside == 0) "" else ", " + count(R.plurals.with_notes_inside, inside, inside))

    fun text(id: Int, vararg values: Any): String = graph.device.text(id, *values)
    fun count(id: Int, count: Int, vararg values: Any): String = graph.device.count(id, count, *values)
    fun tell(words: String) { scope.launch { show(words, null) } }
    fun say(id: Int, vararg values: Any) { scope.launch { show(text(id, *values), null) } }

    /** Shows a message for three seconds. A new one takes its place at once. Returns true if the user pressed the button. */
    private suspend fun show(message: String, button: String?): Boolean {
        snack.currentSnackbarData?.dismiss()
        return withTimeoutOrNull(SHOW_MILLIS) { snack.showSnackbar(message, button, duration = SnackbarDuration.Indefinite) } == SnackbarResult.ActionPerformed
    }

    /** Tells the user what happened and offers to undo it. */
    fun sayWithUndo(id: Int, vararg values: Any) = offerUndo(text(id, *values))

    fun offerUndo(message: String) {
        scope.launch { if (show(message, text(R.string.undo))) graph.notes.undo() }
    }

    companion object { const val SHOW_MILLIS = 3000L }
}

val LocalUi = compositionLocalOf<Ui> { error("No Ui") }

/** Black and green, for phones where the user turns off the phone's own colors. */
private val Green = Color(0xFF4ADE80)
private val DarkGreen = darkColorScheme(
    primary = Green, inversePrimary = Color(0xFF146C37), onPrimary = Color(0xFF00391A), primaryContainer = Color(0xFF0E5A2C), onPrimaryContainer = Color(0xFFB6F5CA),
    secondary = Color(0xFFA7D5B4), onSecondary = Color(0xFF12381F), secondaryContainer = Color(0xFF1E4A2C), onSecondaryContainer = Color(0xFFC6F0D0),
    tertiary = Color(0xFF8FD3D9), background = Color(0xFF0D120E), surface = Color(0xFF0D120E), onSurface = Color(0xFFE1E8E1), onSurfaceVariant = Color(0xFFB0BDB1),
)
private val LightGreen = lightColorScheme(primary = Color(0xFF146C37), inversePrimary = Green, primaryContainer = Color(0xFFB6F5CA), onPrimaryContainer = Color(0xFF00210C), secondary = Color(0xFF4A6552), secondaryContainer = Color(0xFFCDEAD3), background = Color(0xFFF8FBF6), surface = Color(0xFFF8FBF6), surfaceVariant = Color(0xFFDDE5DB),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF1F6EF), surfaceContainer = Color(0xFFEBF1E9), surfaceContainerHigh = Color(0xFFE5EBE3), surfaceContainerHighest = Color(0xFFDFE6DE))

private fun ColorScheme.black() = copy(
    background = Color.Black, surface = Color.Black, surfaceDim = Color.Black, surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF0B0D0B),
    surfaceContainer = Color(0xFF101310), surfaceContainerHigh = Color(0xFF181B18), surfaceContainerHighest = Color(0xFF212521),
)

@Composable
fun isDark(settings: AppSettings) = when (settings.theme) { ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }

@Composable
fun ReOrgzTheme(device: Device, settings: AppSettings, content: @Composable () -> Unit) {
    val dark = isDark(settings)
    val colors = (if (settings.phoneColors) device.colors(dark) else null) ?: if (dark) DarkGreen else LightGreen
    val shown = if (dark && settings.pureBlack) colors.black() else colors
    CompositionLocalProvider(LocalMarks provides marks(dark, shown.primary)) { MaterialTheme(shown, content = content) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, back: Boolean = true, lead: (@Composable () -> Unit)? = null, onTitle: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, fab: @Composable () -> Unit = {}, bottom: @Composable () -> Unit = {}, content: @Composable (PaddingValues) -> Unit) {
    if (!isPhone()) return DesktopPage(title, lead, onTitle, actions, fab, bottom, content)
    val ui = LocalUi.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(if (onTitle == null) Modifier else Modifier.clickable(onClick = onTitle), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (onTitle != null) Icon(Icons.Default.ArrowDropDown, null)
                    }
                },
                navigationIcon = { if (lead != null) lead() else if (back) Press(Icons.AutoMirrored.Filled.ArrowBack, R.string.back) { ui.back() } }, actions = actions,
            )
        },
        floatingActionButton = fab, bottomBar = bottom, snackbarHost = { SnackbarHost(ui.snack) }, content = content,
    )
}

/** A page with one long column. */
@Composable
fun ColumnPage(title: String, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) = Page(title, actions = actions) { space ->
    // Use up the space first, or the keyboard's space counts twice.
    Column(Modifier.padding(space).consumeWindowInsets(space).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 32.dp), content = content)
}

@Composable
fun Press(icon: ImageVector, label: Int, tint: Color = Color.Unspecified, enabled: Boolean = true, onClick: () -> Unit) = IconButton(onClick, enabled = enabled) {
    if (tint == Color.Unspecified) Icon(icon, stringResource(label)) else Icon(icon, stringResource(label), tint = tint)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(title: String, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) = if (!isPhone()) DesktopSheet(title, onClose, content) else ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
    Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        content()
    }
}

@Composable
fun Heading(text: Int) = Text(stringResource(text), Modifier.padding(top = 20.dp, bottom = 6.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier, MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)

@Composable
fun Hint(text: Int, modifier: Modifier = Modifier) = Hint(stringResource(text), modifier)

@Composable
fun Toggle(label: Int, on: Boolean, hint: Int? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
        Text(stringResource(label))
        hint?.let { Hint(it) }
    }
    Spacer(Modifier.width(12.dp))
    Switch(on, onChange, enabled = enabled)
}

@Composable
fun Field(label: Int, value: String, hint: Int? = null, secret: Boolean = false, lines: Int = 1, mono: Boolean = false, number: Boolean = false, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth().padding(vertical = 4.dp), label = { Text(stringResource(label)) }, singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 12,
    supportingText = hint?.let { { Text(stringResource(it)) } }, visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
    textStyle = if (mono) MaterialTheme.typography.bodyMedium.mono() else MaterialTheme.typography.bodyLarge,
    keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
)

/** A text field without a box of its own. Something round around it gives it a shape. */
@Composable
fun bareField() = Color.Transparent.let { TextFieldDefaults.colors(focusedContainerColor = it, unfocusedContainerColor = it, disabledContainerColor = it, focusedIndicatorColor = it, unfocusedIndicatorColor = it, disabledIndicatorColor = it) }

/** A round, soft text box for cards. Its edge shows while you type in it. [label] stays above the text, and [hint] goes away once you type. */
@Composable
fun SoftField(value: String, modifier: Modifier = Modifier, label: Int? = null, hint: Int? = null, lines: Int = 1, mono: Boolean = false, start: (@Composable () -> Unit)? = null, end: (@Composable () -> Unit)? = null, onChange: (String) -> Unit) {
    val touches = remember { MutableInteractionSource() }
    val isFocused by touches.collectIsFocusedAsState()
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainerHigh, border = if (isFocused) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null) {
        TextField(
            value, onChange, label = label?.let { { Text(stringResource(it)) } }, placeholder = hint?.let { { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) } }, leadingIcon = start, trailingIcon = end, minLines = lines, maxLines = 12,
            textStyle = MaterialTheme.typography.bodyMedium.let { if (mono) it.mono() else it }, interactionSource = touches, colors = bareField(),
        )
    }
}

/** The name of one part of a page. */
@Composable
fun Label(text: Int, modifier: Modifier = Modifier) = Text(stringResource(text), modifier, style = MaterialTheme.typography.titleSmall)

@Composable
fun Trouble(text: String, modifier: Modifier = Modifier) = Text(text, modifier, MaterialTheme.colorScheme.error)

@Composable
fun Trouble(text: Int, modifier: Modifier = Modifier) = Trouble(stringResource(text), modifier)

/** Small buttons side by side. They go on in a new line when the first one is full. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) = FlowRow(modifier, Arrangement.spacedBy(8.dp), content = content)

/** A small button that is on or off. */
@Composable
fun Choice(on: Boolean, label: String, onClick: () -> Unit) = FilterChip(on, onClick, { Text(label) })

@Composable
fun Choice(on: Boolean, label: Int, onClick: () -> Unit) = Choice(on, stringResource(label), onClick)

/** A small button that does something. */
@Composable
fun Offer(label: String, icon: ImageVector? = null, tint: Color = Color.Unspecified, onClick: () -> Unit) =
    AssistChip(onClick, { Text(label) }, leadingIcon = icon?.let { { Icon(it, null, Modifier.size(18.dp), if (tint == Color.Unspecified) LocalContentColor.current else tint) } })

@Composable
fun Offer(label: Int, onClick: () -> Unit) = Offer(stringResource(label), onClick = onClick)

/** The main button of a page. It is as wide as the page. */
@Composable
fun WideButton(label: Int, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) =
    Button(onClick, modifier.fillMaxWidth(), enabled = enabled) { Text(stringResource(label)) }

@Composable
fun Cancel(onClick: () -> Unit) = TextButton(onClick) { Text(stringResource(R.string.cancel)) }

/** A menu that closes when the user picks something. */
@Composable
fun Menu(open: Boolean, onClose: () -> Unit, items: @Composable MenuItems.() -> Unit) = DropdownMenu(open, onClose) { Covers(); MenuItems(onClose).items() }

class MenuItems(private val close: () -> Unit) {
    @Composable
    fun Item(label: Int, onClick: () -> Unit) = Item(stringResource(label), onClick)

    @Composable
    fun Item(label: String, onClick: () -> Unit) = DropdownMenuItem({ Text(label) }, { close(); onClick() })
}

/** Something that the user saved, with a button to delete it. */
@Composable
fun SavedRow(name: String, about: String, lines: Int = Int.MAX_VALUE, onDelete: () -> Unit) =
    ListItem({ Text(name) }, supportingContent = { Text(about, maxLines = lines) }, trailingContent = { Press(Icons.Default.Delete, R.string.delete, onClick = onDelete) })

/** A card that opens with a tap, with a switch at its end. [turn] names the switch for a screen reader. */
@Composable
fun SwitchCard(turn: String, on: Boolean, onTurn: (Boolean) -> Unit, onOpen: () -> Unit, enabled: Boolean = true, content: @Composable ColumnScope.() -> Unit) =
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.clickable(onClick = onOpen).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp), content = content)
            Switch(on, onTurn, Modifier.semantics { contentDescription = turn }, enabled = enabled)
        }
    }

fun TextStyle.mono() = copy(fontFamily = FontFamily.Monospace)

/** Asks before an action that is hard to take back. */
@Composable
fun Ask(title: String, text: String, yes: Int, onNo: () -> Unit, onYes: () -> Unit) {
    Covers()
    AlertDialog(
        onNo, { TextButton({ onNo(); onYes() }) { Text(stringResource(yes)) } }, dismissButton = { Cancel(onNo) },
        title = { Text(title) }, text = { Text(text) },
    )
}

/** Asks for one line of text. */
@Composable
fun AskText(title: Int, label: Int, start: String, yes: Int, onNo: () -> Unit, onYes: (String) -> Unit) {
    Covers()
    val value = remember { mutableStateOf(start) }
    AlertDialog(
        onNo, { TextButton({ onNo(); onYes(value.value.trim()) }, enabled = value.value.isNotBlank()) { Text(stringResource(yes)) } },
        dismissButton = { Cancel(onNo) }, title = { Text(stringResource(title)) },
        text = { OutlinedTextField(value.value, { value.value = it }, label = { Text(stringResource(label)) }, singleLine = true) },
    )
}

@Composable
fun Row2(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, content)

private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE, d MMMM")

@Composable
fun dayName(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
    today -> stringResource(R.string.today_date, day.format(LONG_DAY))
    today.plusDays(1) -> stringResource(R.string.tomorrow_date, day.format(LONG_DAY))
    else -> day.format(if (day.year == today.year) LONG_DAY else DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL))
}

fun shortDay(day: LocalDate, today: LocalDate = LocalDate.now()): String = day.format(DateTimeFormatter.ofPattern(if (day.year == today.year) "EEE d MMM" else "d MMM yyyy"))

fun shortTime(at: LocalDateTime): String = shortDay(at.toLocalDate()) + ", " + clock(at)

/** A day, and its time if it has one. */
fun dayAndTime(t: Timestamp, between: String = ", "): String = listOfNotNull(shortDay(t.date), t.time?.let { clock(t.start) }).joinToString(between)

@Composable
fun locale(): Locale = LocalLocale.current.platformLocale

@Composable
fun shortName(day: DayOfWeek): String = day.getDisplayName(NameStyle.SHORT, locale())
