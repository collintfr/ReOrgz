package com.collintfr.reorgz.ui

import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*

/** ReOrgz's own colors for the screen now. See [Fixed] for what each one means. */
data class Marks(
    val dark: Boolean, val todo: Color, val otherState: Color, val done: Color, val late: Color, val thoughty: Color, val fresh: Color,
    val lateBack: Color, val lateRow: Color, val needsBack: Color, val needsEdge: Color, val cross: Color, val selected: Color, val alongside: Color, val delete: Color, val onDelete: Color, val archive: Color, val onArchive: Color,
)

val LocalMarks = staticCompositionLocalOf<Marks> { error("No colors") }

private val FIXED = shades()
private val SHADES = FIXED.notebooks.associate { it.id to it.shade }

private fun full(color: Int) = Color(0xFF000000L or color.toLong())
fun Shade.color(dark: Boolean) = full(on(dark))

fun marks(dark: Boolean, phone: Color): Marks = with(FIXED) {
    Marks(
        dark, todo.color(dark), otherState.color(dark), done.color(dark), late.color(dark), thoughtyShade(phone.toArgb() and 0xFFFFFF).color(dark), fresh.color(dark),
        lateBack.color(dark), lateRow.color(dark), needsBack.color(dark), needsEdge.color(dark), cross.color(dark), selected.color(dark), alongside.color(dark), full(delete), full(onDelete), full(archive), full(onArchive),
    )
}

@Composable
fun notebookColor(name: String?): Color? = name?.let { SHADES[it] }?.color(LocalMarks.current.dark)

@Composable
fun NotebookIcon(n: Notebook, size: Dp = 24.dp) = Icon(NotebookPictures.of(n.icon()).icon, null, Modifier.size(size), notebookColor(n.color()) ?: MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun colorName(id: String): String = stringResource(when (id) {
    "red" -> R.string.color_red; "orange" -> R.string.color_orange; "yellow" -> R.string.color_yellow; "lime" -> R.string.color_lime; "green" -> R.string.color_green
    "teal" -> R.string.color_teal; "blue" -> R.string.color_blue; "violet" -> R.string.color_violet; "pink" -> R.string.color_pink; else -> R.string.color_gray
})

/** Picks how a notebook looks. The choice goes into the org file, so it syncs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookSheet(n: Notebook, onClose: () -> Unit) {
    val ui = LocalUi.current
    var color by remember { mutableStateOf(n.color()) }
    var icon by remember { mutableStateOf(n.icon()) }
    Sheet(stringResource(R.string.color_and_icon), onClose) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Choice(color == null, R.string.no_color) { color = null }
            SHADES.keys.forEach { id ->
                val name = colorName(id)
                val shade = notebookColor(id)!!
                Box(Modifier.size(44.dp).background(shade, CircleShape).then(if (color == id) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { color = id }.semantics { contentDescription = name }, Alignment.Center) {
                    if (color == id) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.surface)
                }
            }
        }
        var find by remember { mutableStateOf("") }
        Field(R.string.find_icon, find) { find = it }
        val groups = NotebookPictures.groups.mapValues { (_, all) -> all.map { it to stringResource(it.name) }.filter { (_, name) -> name.contains(find.trim(), ignoreCase = true) } }.filterValues { it.isNotEmpty() }
        // The icons scroll on their own, so the button below them stays in view.
        LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.fillMaxWidth().height(300.dp)) {
            if (groups.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { Hint(R.string.no_icon) }
            groups.forEach { (group, all) ->
                item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(group), Modifier.padding(top = 10.dp, bottom = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge) }
                items(all.size, { all[it].first.id }) { i ->
                    val (picture, name) = all[i]
                    val on = NotebookPictures.of(icon).id == picture.id
                    Box(Modifier.size(48.dp).background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp)).clickable { icon = picture.id }.semantics { contentDescription = name; selected = on }.padding(12.dp), Alignment.Center) {
                        Icon(picture.icon, null, tint = notebookColor(color) ?: MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Hint(R.string.look_hint)
        Button({ onClose(); ui.run { ui.graph.actions.setLook(n.name, color, icon.takeIf { it != NotebookPictures.USUAL }) } }) { Text(stringResource(R.string.save_look)) }
    }
}
