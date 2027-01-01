package com.collintfr.reorgz.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import com.collintfr.reorgz.ui.*

private class Found(val name: String, val about: String, val icon: ImageVector, val open: (Boolean) -> Unit)

private const val MOST = 50

/** Finds a note, page or chat by its name. */
@Composable
fun Finder(desk: Desk) {
    val books by desk.graph.notes.notebooks.collectAsState()
    val link by desk.graph.thoughty.data.collectAsState()
    val (page, notebook, chat) = Triple(stringResource(R.string.page), stringResource(R.string.notebook), stringResource(R.string.chat))
    fun goes(to: Place): (Boolean) -> Unit = { fresh -> if (fresh) desk.openTab(to) else desk.open(to) }
    val pages = (PAGES + Place.Tasks + Place.Settings).map { Found(nameOf(desk, it), page, signOf(it), goes(it)) }
    val inNotes = books.associate { it.name to stringResource(R.string.notebook_note, it.label()) }
    val all = remember(books, link.state.chats) {
        pages + books.filterNot { it.isArchive() }.map { Found(it.label(), notebook, Icons.AutoMirrored.Filled.MenuBook, goes(Place.Outline(it.name))) } +
            link.state.chats.map { Found(it.title, chat, Icons.AutoMirrored.Filled.Chat) { _ -> desk.openChat(it.id) } } +
            books.filterNot { it.isArchive() }.flatMap { n -> n.refs().map { Found(plain(it.title), inNotes.getValue(n.name), Icons.Default.Description, goes(Place.Note(it))) } }
    }
    val names = remember(all) { all.map { it.name } }
    var query by remember { mutableStateOf("") }
    var at by remember { mutableIntStateOf(0) }
    val inText = stringResource(R.string.find_text, query.trim())
    val found = remember(query, all) {
        if (query.isBlank()) all.take(pages.size) else findNames(query, names).take(MOST).map { all[it.toInt()] } + Found(inText, "", Icons.Default.Search, goes(Place.Search(query.trim())))
    }
    fun pick(f: Found, fresh: Boolean) { desk.finding = false; f.open(fresh) }
    val focus = remember { FocusRequester() }
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(at) { if (found.isNotEmpty()) list.animateScrollToItem((at - 5).coerceAtLeast(0)) }
    Dialog({ desk.finding = false }, DialogProperties()) {
        Surface(Modifier.width(560.dp).height(480.dp), RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(12.dp)) {
                SoftField(
                    query, Modifier.onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> at = (at + 1).coerceAtMost(found.lastIndex)
                            Key.DirectionUp -> at = (at - 1).coerceAtLeast(0)
                            Key.Enter, Key.NumPadEnter -> found.getOrNull(at)?.let { pick(it, e.isCtrlPressed) }
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    }.focusRequester(focus), hint = R.string.find_hint, start = { Icon(Icons.Default.Search, null) },
                ) { query = it.replace("\n", ""); at = 0 }
                if (query.isNotBlank() && found.size == 1) Hint(R.string.find_nothing, Modifier.padding(start = 12.dp, top = 12.dp))
                LazyColumn(Modifier.padding(top = 8.dp), list) {
                    items(found.size) { i ->
                        val f = found[i]
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (i == at) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .clickable(role = Role.Button) { pick(f, desk.isNewTab()) }.padding(horizontal = 12.dp, vertical = 9.dp),
                            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                        ) {
                            Icon(f.icon, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(f.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            Hint(f.about)
                        }
                    }
                }
            }
        }
    }
}
