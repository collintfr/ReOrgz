package com.collintfr.reorgz.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.collintfr.reorgz.Graph
import java.time.LocalDate

/** What a new note starts with. */
data class Capture(val text: String = "", val notebook: String? = null, val day: LocalDate? = null, val alarm: Boolean = false)

@Composable
fun rememberUi(graph: Graph): Ui {
    val scope = rememberCoroutineScope()
    return remember { Ui(graph, scope) }
}

/** Shows the screen for a place. */
@Composable
fun Show(place: Place, capture: (Capture) -> Unit) {
    val device = LocalUi.current.graph.device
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
        Place.ThoughtyWork -> ThoughtyWorkScreen()
        Place.Services -> ServicesScreen()
        is Place.Calendars -> CalendarsScreen(place.link)
        Place.Alarms -> AlarmsScreen(capture)
        Place.Tasks -> TasksScreen()
        Place.Contacts -> ContactsScreen()
        is Place.Person -> PersonScreen(place.contact)
        is Place.Encoding -> EncodingScreen(place.notebook)
        else -> device.Screen(place, capture)
    }
}
