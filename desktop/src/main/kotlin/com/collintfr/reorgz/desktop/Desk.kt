package com.collintfr.reorgz.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.Capture
import com.collintfr.reorgz.ui.Carry
import com.collintfr.reorgz.ui.Place
import com.collintfr.reorgz.ui.Ui
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

private object TabsJson : KSerializer<Tabs> {
    override val descriptor = PrimitiveSerialDescriptor("Tabs", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Tabs) = encoder.encodeString(writeTabs(value))
    override fun deserialize(decoder: Decoder): Tabs = readTabs(decoder.decodeString())
}

/** A page that the app opens again after a restart. */
@Serializable
data class SavedPlace(val page: String = "agenda", val notebook: String = "", val ref: SavedEntryRef? = null) {
    fun place(): Place = when (page) {
        "calendar" -> Place.Calendar()
        "alarms" -> Place.Alarms
        "contacts" -> Place.Contacts
        "thoughty" -> Place.Thoughty
        "tasks" -> Place.Tasks
        "settings" -> Place.Settings
        "notebook" -> Place.Outline(notebook)
        "note" -> ref?.let { Place.Note(it) } ?: Place.Agenda
        else -> Place.Agenda
    }

    companion object {
        /** Returns null for a page that makes no sense alone. */
        fun of(place: Place): SavedPlace? = when (place) {
            Place.Agenda -> SavedPlace()
            is Place.Calendar -> SavedPlace("calendar")
            Place.Alarms -> SavedPlace("alarms")
            Place.Contacts -> SavedPlace("contacts")
            Place.Thoughty -> SavedPlace("thoughty")
            Place.Tasks -> SavedPlace("tasks")
            Place.Settings -> SavedPlace("settings")
            is Place.Outline -> SavedPlace("notebook", place.notebook)
            is Place.Note -> SavedPlace("note", ref = place.ref)
            is Place.Editor -> place.ref?.let { SavedPlace("note", ref = it) } ?: SavedPlace("notebook", place.notebook)
            else -> null
        }
    }
}

/** How the window looked when the user closed it. */
@Serializable
data class SavedDesk(
    val width: Int = 1400, val height: Int = 900, val isMaximized: Boolean = false, val showsLeftBar: Boolean = true, val showsThoughty: Boolean = true,
    @Serializable(TabsJson::class) val tabs: Tabs = newTabs(), val places: Map<UInt, SavedPlace> = emptyMap(), val openNotebooks: Set<String> = emptySet(),
)

/** What the window shows: the tabs with their pages, and the parts at its sides. */
class Desk(val graph: DesktopGraph, private val scope: CoroutineScope, private val saved: Store<SavedDesk>) {
    var tabs by mutableStateOf(saved.value.tabs)
        private set
    private val uis = mutableStateMapOf<UInt, Ui>()
    var showsLeftBar by mutableStateOf(saved.value.showsLeftBar)
    var showsThoughty by mutableStateOf(saved.value.showsThoughty)
    var openNotebooks by mutableStateOf(saved.value.openNotebooks)
    var finding by mutableStateOf(false)
    var capture by mutableStateOf<Capture?>(null)
    val carry = Carry()
    /** True while the user holds Ctrl, so that a click opens a new tab. */
    var isNewTab: () -> Boolean = { false }

    /** Thoughty at the side. A page that it opens goes to a tab. */
    val side = Ui(graph, scope).apply {
        root(Place.Thoughty)
        onGo = { place -> if (place != Place.Thoughty) open(place); true }
        onNewTab = ::openTab
        onHide = { showsThoughty = false }
    }

    val current: Ui get() = ui(currentTab(tabs))
    /** Thoughty where the user sees it, or null. */
    val thoughty: Ui? get() = shown.firstOrNull { it.here == Place.Thoughty } ?: side.takeIf { showsThoughty }
    val shown: List<Ui> get() = listOfNotNull(tabs.left, tabs.right).map(::ui)

    init {
        tabs = changeTabs(tabs, TabAct.Show(currentTab(tabs)))
        for (tab in tabs.all) make(tab, saved.value.places[tab]?.place() ?: Place.Agenda)
    }

    private fun make(tab: UInt, place: Place) {
        uis[tab] = Ui(graph, scope).apply {
            root(place)
            onGo = { to -> go(this, to) }
            onNewTab = ::openTab
        }
    }

    fun ui(tab: UInt): Ui = uis.getValue(tab)

    /** Decides where a page opens that the user asked for in [from]. Returns false if it opens right there. */
    private fun go(from: Ui, to: Place): Boolean {
        if (to == Place.Thoughty) { askThoughty(from); return true }
        if (isNewTab()) { openTab(to); return true }
        val save = from.save ?: return false
        // Keep what the user typed before its page goes away.
        from.run { if (save()) from.go(to) }
        return true
    }

    /** Brings Thoughty into view, with what the user wants to ask about. */
    private fun askThoughty(from: Ui) {
        val to = shown.firstOrNull { it.here == Place.Thoughty } ?: side.also { showsThoughty = true }
        if (to === from) return
        to.about = from.about
        to.typeNow = from.typeNow
        from.about = emptyList()
        from.typeNow = false
        graph.thoughty.watching = null
    }

    /** Adds a note to what the user asks next in the open chat. */
    fun askAbout(ref: EntryRef) {
        val to = thoughty ?: return
        val about = About.Note(ref)
        if (about !in to.about) to.about += about
        to.typeNow = true
    }

    /** Moves a note to a notebook, or under one of its headings. Tabs with the note follow it. */
    fun move(ref: EntryRef, notebook: String, parent: EntryRef?) = current.run {
        val next = graph.actions.move(ref, notebook, parent) ?: return@run
        uis.values.filter { it.here == Place.Note(ref) }.forEach { it.replace(Place.Note(next)) }
        current.sayWithUndo(R.string.moved)
    }

    fun openTab(place: Place) {
        val next = changeTabs(tabs, TabAct.Open)
        make(currentTab(next), place)
        tabs = next
    }

    /** Opens a page from the left bar: in the tab that shows it already, or in the current one. */
    fun open(place: Place) {
        if (isNewTab()) return openTab(place)
        tabs.all.firstOrNull { ui(it).here.let { h -> h == place || h is Place.Calendar && place is Place.Calendar } }?.let { return act(TabAct.Show(it)) }
        val ui = current
        leave(listOf(ui)) { ui.root(place) }
    }

    /** Saves what the user typed on these pages, and then goes on. If a page can't save, it stays. */
    private fun leave(pages: List<Ui>, then: () -> Unit) {
        val unsaved = pages.filter { it.save != null }
        if (unsaved.isEmpty()) return then()
        scope.launch { if (saveAll(unsaved)) then() }
    }

    suspend fun saveAll(pages: Collection<Ui> = uis.values.toList()): Boolean = pages.all { ui ->
        var isSaved = true
        ui.save?.let { save -> isSaved = false; ui.run { isSaved = save() }.join() }
        isSaved
    }

    fun act(act: TabAct) {
        if (act is TabAct.Close) return close(act.tab)
        tabs = changeTabs(tabs, act)
        fill()
    }

    fun close(tab: UInt) = leave(listOf(ui(tab))) {
        tabs = changeTabs(tabs, TabAct.Close(tab))
        fill()
        uis.keys.retainAll(tabs.all.toSet())
    }

    /** Some changes make a tab, because one is always open. */
    private fun fill() = tabs.all.filter { it !in uis }.forEach { make(it, Place.Agenda) }

    fun openChat(id: String) {
        val to = thoughty ?: side.also { showsThoughty = true }
        tabs.all.firstOrNull { ui(it) === to }?.let { act(TabAct.Show(it)) }
        if (graph.thoughty.state.chat.id != id) to.act(Act.OpenChat(id))
    }

    fun newChat() {
        val to = thoughty ?: side.also { showsThoughty = true }
        to.about = emptyList()
        to.act(Act.NewChat)
        to.typeNow = true
    }

    @OptIn(FlowPreview::class)
    suspend fun follow() = snapshotFlow { snapshot() }.debounce(500).collect { keep() }

    private fun snapshot() = saved.value.copy(
        showsLeftBar = showsLeftBar, showsThoughty = showsThoughty, tabs = tabs, openNotebooks = openNotebooks,
        places = tabs.all.associateWith { ui(it).places.asReversed().firstNotNullOfOrNull(SavedPlace::of) ?: SavedPlace() },
    )

    fun keep(width: Int? = null, height: Int? = null, isMaximized: Boolean? = null) {
        val now = snapshot()
        saved.update { now.copy(width = width ?: it.width, height = height ?: it.height, isMaximized = isMaximized ?: it.isMaximized) }
    }
}
