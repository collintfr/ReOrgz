package com.collintfr.reorgz.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.Checker
import com.collintfr.orgzly.Completer
import com.collintfr.orgzly.Document
import com.collintfr.orgzly.Highlighter
import com.collintfr.orgzly.Keywords
import com.collintfr.orgzly.Merger
import com.collintfr.orgzly.Problem
import com.collintfr.orgzly.Style
import com.collintfr.orgzly.Vocabulary
import com.collintfr.orgzly.Warning
import com.collintfr.reorgz.R
import com.collintfr.reorgz.core.AppTags
import com.collintfr.reorgz.core.EntryRef
import com.collintfr.reorgz.core.Recent
import com.collintfr.reorgz.core.find
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.LocalDate

fun ColorScheme.style(style: Style): SpanStyle = when (style) {
    Style.STARS -> SpanStyle(outline)
    Style.HEADING -> SpanStyle(onSurface, fontWeight = FontWeight.Bold)
    Style.STATE_OPEN -> SpanStyle(error, fontWeight = FontWeight.Bold)
    Style.STATE_DONE -> SpanStyle(primary, fontWeight = FontWeight.Bold)
    Style.PRIORITY, Style.TAG -> SpanStyle(tertiary)
    Style.DATE, Style.LINK -> SpanStyle(primary)
    Style.KEYWORD, Style.BLOCK, Style.PROPERTY -> SpanStyle(secondary)
    Style.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
    Style.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
    Style.CODE -> SpanStyle(tertiary)
    Style.COMMENT -> SpanStyle(outline)
    Style.CHECKBOX -> SpanStyle(primary, fontWeight = FontWeight.Bold)
}

fun colored(text: String, keywords: Keywords, colors: ColorScheme) = AnnotatedString(text, Highlighter.spans(text, keywords).filter { !it.range.isEmpty() }.map { AnnotatedString.Range(colors.style(it.style), it.range.first, it.range.last + 1) })

/** Edits org text directly, for a whole notebook or for one entry with everything under it. */
@Composable
fun EditorScreen(notebook: String, ref: EntryRef?) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    val loaded by ui.graph.notes.loaded.collectAsState()
    if (!loaded) return Page(notebook) { }
    fun current(): String? = ui.graph.notes.notebooks.value.let { all -> if (ref == null) all.firstOrNull { it.name == notebook }?.doc?.text else all.find(ref)?.let { f -> f.notebook.doc.subtreeEntries(f.index).joinToString("") { it.raw } } }
    val before = remember { current() } ?: return Page(notebook) { Text(stringResource(R.string.note_gone), Modifier.padding(it).padding(16.dp)) }
    var value by remember { mutableStateOf(TextFieldValue(before)) }
    var leaving by remember { mutableStateOf(false) }
    val keywords = books.firstOrNull { it.name == notebook }?.doc?.keywords ?: Keywords()
    val colors = MaterialTheme.colorScheme
    val changed = value.text != before
    BackHandler(changed) { leaving = true }

    fun save() = ui.run {
        val text = value.text.let { if (it.isEmpty() || it.endsWith("\n")) it else it + "\n" }
        val saved = if (ref != null) ui.graph.actions.replaceText(ref, before, text) else ui.graph.notes.edit { all ->
            val now = all.firstOrNull { it.name == notebook }?.doc?.text.orEmpty()
            // Another app may have changed the file while it was open here.
            val merged = if (now == before) text else Merger.merge(before, text, now).takeIf { it.conflicts.isEmpty() }?.text
            if (merged == null) emptyMap() else mapOf(notebook to Document.parse(merged))
        }
        if (saved) { ui.back(); ui.sayWithUndo(R.string.note_saved) } else ui.say(if (ref != null) R.string.editor_entry_problem else R.string.editor_conflict)
    }
    if (leaving) Ask(stringResource(R.string.leave_title), stringResource(R.string.leave_text), R.string.leave, { leaving = false }) { ui.back() }

    val words = remember(books) {
        Vocabulary(
            keywords, Recent.rank(ui.graph.settings.value.recentTags, Recent.countTags(books)) + AppTags.all,
            listOf("REPEAT_UNTIL", AppTags.ALARM_AT, AppTags.ALARM_LEAD, AppTags.ALARM_DISMISS, AppTags.ALARM_SOUND, AppTags.ALARM_SNOOZE, AppTags.ALARM_DAYS),
            books.flatMap { n -> n.doc.entries.map { it.title } }, LocalDate.now(),
        )
    }
    var warnings by remember { mutableStateOf(emptyList<Warning>()) }
    LaunchedEffect(value.text) { delay(400); warnings = withContext(Dispatchers.Default) { Checker.check(value.text, keywords) } }
    val paint = remember(colors, keywords) { VisualTransformation { t -> TransformedText(colored(t.text, keywords, colors), OffsetMapping.Identity) } }

    Page(ref?.title?.let(::plain) ?: notebook, actions = { Press(Icons.Default.Save, R.string.save_note, enabled = changed) { save() } }) { space ->
        Column(Modifier.fillMaxSize().padding(space).imePadding()) {
            BasicTextField(
                value, { value = it }, Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp), visualTransformation = paint, cursorBrush = SolidColor(colors.primary),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = FontFamily.Monospace),
            )
            warnings.firstOrNull()?.let { w ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { Text(stringResource(R.string.line_problem, w.line + 1, stringResource(problemText(w.problem))), Modifier.padding(10.dp), Color.Unspecified, style = MaterialTheme.typography.bodySmall) }
            }
            val cursor = value.selection.start
            val offers = if (value.selection.collapsed) remember(value.text, cursor, words) { Completer.suggest(value.text, cursor, words) } else emptyList()
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp)) {
                fun insert(text: String, from: Int = cursor, to: Int = cursor) { value = TextFieldValue(value.text.replaceRange(from, to, text), TextRange(from + text.length)) }
                offers.forEach { s -> SuggestionChip({ insert(s.text, s.replace.first, s.replace.last + 1) }, { Text(s.label) }) }
                if (offers.isEmpty()) {
                    val atStart = cursor == 0 || value.text[cursor - 1] == '\n'
                    AssistChip({ insert(if (atStart) "* " else "\n* ") }, { Text(stringResource(R.string.insert_heading)) })
                    AssistChip({ insert(if (atStart) "* TODO " else "\n* TODO ") }, { Text(stringResource(R.string.insert_task)) })
                    AssistChip({ insert((if (atStart) "" else "\n") + "DEADLINE: ") }, { Text(stringResource(R.string.due_date)) })
                    AssistChip({ insert(if (atStart) "- [ ] " else "\n- [ ] ") }, { Text(stringResource(R.string.insert_checkbox)) })
                    AssistChip({ insert("<") }, { Text(stringResource(R.string.insert_date)) })
                    AssistChip({ insert("[[") }, { Text(stringResource(R.string.insert_link)) })
                }
            }
        }
    }
}

private fun problemText(p: Problem): Int = when (p) {
    Problem.BAD_DATE -> R.string.problem_date
    Problem.OPEN_DRAWER -> R.string.problem_drawer
    Problem.OPEN_BLOCK -> R.string.problem_block
    Problem.DATES_NOT_UNDER_HEADING -> R.string.problem_dates_place
    Problem.PROPERTIES_NOT_UNDER_HEADING -> R.string.problem_properties_place
    Problem.LEVEL_SKIPPED -> R.string.problem_level
    Problem.END_WITHOUT_REPEAT -> R.string.problem_end
}
