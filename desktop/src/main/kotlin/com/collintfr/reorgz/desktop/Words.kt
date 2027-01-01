// Compose for Android reads text with these functions. The desktop has none, so these have the same names.
@file:Suppress("PackageDirectoryMismatch")
package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The app's text, by the numbers in `R`. */
object Texts {
    @Serializable
    private class All(val words: List<String>, val counts: List<Map<String, String>>)

    private val all: All = Json.decodeFromString(Texts::class.java.getResource("/texts.json")!!.readText())

    private fun fill(text: String, values: Array<out Any>) = if (values.isEmpty()) text else String.format(Locale.getDefault(), text, *values)
    fun text(id: Int, values: Array<out Any>): String = fill(all.words[id], values)
    /** The app's text is English, which has two forms. */
    fun count(id: Int, count: Int, values: Array<out Any>): String = all.counts[id].let { fill(it["one"].takeIf { count == 1 } ?: it.getValue("other"), values) }
}

@Composable
fun stringResource(id: Int): String = Texts.text(id, emptyArray())

@Composable
fun stringResource(id: Int, vararg values: Any): String = Texts.text(id, values)

@Composable
fun pluralStringResource(id: Int, count: Int, vararg values: Any): String = Texts.count(id, count, values)
