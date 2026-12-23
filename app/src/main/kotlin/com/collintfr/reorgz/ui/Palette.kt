package com.collintfr.reorgz.ui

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
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FitnessCenter
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalFlorist
import androidx.compose.material.icons.filled.LocalHospital
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.Notebook
import com.collintfr.reorgz.core.NotebookIcons
import com.collintfr.reorgz.core.Palette as Fixed
import com.collintfr.reorgz.core.Shade

/** ReOrgz's own colors for the screen now. See [Fixed] for what each one means. */
data class Marks(
    val dark: Boolean, val todo: Color, val otherState: Color, val done: Color, val late: Color, val thoughty: Color, val fresh: Color,
    val lateBack: Color, val lateRow: Color,
)

val LocalMarks = staticCompositionLocalOf<Marks> { error("No colors") }

private fun Shade.color(dark: Boolean) = Color(0xFF000000L or on(dark).toLong())

fun marks(dark: Boolean, phone: Color): Marks = with(Fixed) {
    Marks(
        dark, todo.color(dark), otherState.color(dark), done.color(dark), late.color(dark), thoughtyBeside(phone.toArgb() and 0xFFFFFF).color(dark), fresh.color(dark),
        lateBack.color(dark), lateRow.color(dark),
    )
}

@Composable
fun notebookColor(name: String?): Color? = name?.let { Fixed.notebooks[it] }?.color(LocalMarks.current.dark)

fun notebookIcon(name: String?): ImageVector = when (name) {
    "home" -> Icons.Default.Home; "work" -> Icons.Default.Work; "school" -> Icons.Default.School; "health" -> Icons.Default.LocalHospital
    "fitness" -> Icons.Default.FitnessCenter; "food" -> Icons.Default.Restaurant; "shopping" -> Icons.Default.ShoppingCart; "money" -> Icons.Default.AttachMoney
    "travel" -> Icons.Default.Luggage; "car" -> Icons.Default.DirectionsCar; "flight" -> Icons.Default.Flight; "garden" -> Icons.Default.LocalFlorist
    "pet" -> Icons.Default.Pets; "family" -> Icons.Default.FamilyRestroom; "friends" -> Icons.Default.Group; "music" -> Icons.Default.MusicNote
    "movie" -> Icons.Default.Movie; "game" -> Icons.Default.SportsEsports; "art" -> Icons.Default.Palette; "code" -> Icons.Default.Code
    "science" -> Icons.Default.Science; "idea" -> Icons.Default.Lightbulb; "star" -> Icons.Default.Star; "heart" -> Icons.Default.Favorite
    "calendar" -> Icons.Default.CalendarMonth; "mail" -> Icons.Default.Email; "phone" -> Icons.Default.Phone; "tools" -> Icons.Default.Build
    "inbox" -> Icons.Default.Inbox; else -> Icons.AutoMirrored.Filled.MenuBook
}

@Composable
fun NotebookIcon(n: Notebook, size: Dp = 24.dp) = Icon(notebookIcon(n.icon), null, Modifier.size(size), notebookColor(n.color) ?: MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun colorName(id: String): String = stringResource(when (id) {
    "red" -> R.string.color_red; "orange" -> R.string.color_orange; "yellow" -> R.string.color_yellow; "lime" -> R.string.color_lime; "green" -> R.string.color_green
    "teal" -> R.string.color_teal; "blue" -> R.string.color_blue; "violet" -> R.string.color_violet; "pink" -> R.string.color_pink; else -> R.string.color_gray
})

@Composable
private fun iconName(id: String): String = stringResource(when (id) {
    "home" -> R.string.icon_home; "work" -> R.string.icon_work; "school" -> R.string.icon_school; "health" -> R.string.icon_health; "fitness" -> R.string.icon_fitness
    "food" -> R.string.icon_food; "shopping" -> R.string.icon_shopping; "money" -> R.string.icon_money; "travel" -> R.string.icon_travel; "car" -> R.string.icon_car
    "flight" -> R.string.icon_flight; "garden" -> R.string.icon_garden; "pet" -> R.string.icon_pet; "family" -> R.string.icon_family; "friends" -> R.string.icon_friends
    "music" -> R.string.icon_music; "movie" -> R.string.icon_movie; "game" -> R.string.icon_game; "art" -> R.string.icon_art; "code" -> R.string.icon_code
    "science" -> R.string.icon_science; "idea" -> R.string.icon_idea; "star" -> R.string.icon_star; "heart" -> R.string.icon_heart; "calendar" -> R.string.icon_calendar
    "mail" -> R.string.icon_mail; "phone" -> R.string.icon_phone; "tools" -> R.string.icon_tools; "inbox" -> R.string.icon_inbox; else -> R.string.icon_book
})

/** Picks how a notebook looks. The choice goes into the org file, so it syncs. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LookSheet(n: Notebook, onClose: () -> Unit) {
    val ui = LocalUi.current
    var color by remember { mutableStateOf(n.color) }
    var icon by remember { mutableStateOf(n.icon) }
    Sheet(stringResource(R.string.color_and_icon), onClose) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(color == null, { color = null }, { Text(stringResource(R.string.no_color)) })
            Fixed.notebooks.keys.forEach { id ->
                val name = colorName(id)
                val shade = notebookColor(id)!!
                Box(Modifier.size(44.dp).background(shade, CircleShape).then(if (color == id) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier).clickable { color = id }.semantics { contentDescription = name }, Alignment.Center) {
                    if (color == id) Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.surface)
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NotebookIcons.all.forEach { id ->
                val name = iconName(id)
                val on = (icon ?: "book") == id
                Box(Modifier.size(48.dp).background(if (on) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent, RoundedCornerShape(12.dp)).clickable { icon = id }.semantics { contentDescription = name }.padding(12.dp), Alignment.Center) {
                    Icon(notebookIcon(id), null, tint = notebookColor(color) ?: MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Hint(R.string.look_hint)
        Button({ onClose(); ui.run { ui.graph.actions.setLook(n.name, color, icon.takeIf { it != "book" }) } }) { Text(stringResource(R.string.save_look)) }
    }
}
