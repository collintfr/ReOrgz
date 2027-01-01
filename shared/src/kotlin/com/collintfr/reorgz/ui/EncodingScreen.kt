package com.collintfr.reorgz.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import java.nio.charset.Charset

/** Reads an old notebook with the encoding that the user picks, and saves it as UTF-8. */
@Composable
fun EncodingScreen(notebook: String) {
    val ui = LocalUi.current
    var pick by rememberSaveable { mutableStateOf("windows-1252") }
    var text by remember { mutableStateOf<String?>("") }
    LaunchedEffect(pick) { text = ui.graph.notes.preview(notebook, Charset.forName(pick)) }
    ColumnPage(stringResource(R.string.convert_utf8)) {
        Text(stringResource(R.string.convert_about))
        Heading(R.string.text_language)
        Chips {
            listOf(
                "windows-1252" to R.string.enc_western, "windows-1250" to R.string.enc_central, "windows-1251" to R.string.enc_cyrillic, "windows-1253" to R.string.enc_greek,
                "windows-1254" to R.string.enc_turkish, "Shift_JIS" to R.string.enc_japanese, "EUC-KR" to R.string.enc_korean, "GB18030" to R.string.enc_chinese,
            ).forEach { (id, name) -> Choice(pick == id, name) { pick = id } }
        }
        Heading(R.string.preview)
        Hint(R.string.convert_check)
        // Only these lines can look different.
        val lines = text?.lines()?.filter { l -> l.any { it.code > 127 } }?.take(12)
        Text(lines?.joinToString("\n") ?: stringResource(R.string.file_problem), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
        WideButton(R.string.convert_utf8, lines != null) { ui.back(); ui.run { if (ui.graph.actions.convert(notebook, Charset.forName(pick))) ui.sayWithUndo(R.string.converted) } }
    }
}
