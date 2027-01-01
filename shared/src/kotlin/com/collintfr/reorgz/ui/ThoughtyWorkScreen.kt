package com.collintfr.reorgz.ui

import androidx.compose.ui.res.pluralStringResource
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import java.time.LocalDate

/** How Thoughty works. The server keeps this. What sets up the model is only in the server's own settings. */
@Composable
fun ThoughtyWorkScreen() {
    val ui = LocalUi.current
    val link by ui.graph.thoughty.data.collectAsState()
    val books by ui.graph.notes.notebooks.collectAsState()
    val now = link.state.settings
    var draft by remember { mutableStateOf<ThoughtySettings?>(null) }
    var saving by remember { mutableStateOf(false) }
    val usual = remember { defaultThoughty() }
    fun clock(hour: Int) = clock(LocalDate.now().atTime(hour, 0))
    ColumnPage(stringResource(R.string.behavior)) {
        val s = draft ?: now ?: return@ColumnPage
        fun change(next: ThoughtySettings) { draft = next }
        Field(R.string.instructions, s.instructions, R.string.instructions_hint, lines = 4) { change(s.copy(instructions = it)) }
        if (s.instructions != usual.instructions) TextButton({ change(s.copy(instructions = usual.instructions)) }) { Text(stringResource(R.string.use_default_text)) }

        Heading(R.string.hidden_notebooks)
        Hint(R.string.hidden_hint)
        // A hidden notebook that isn't on this phone shows too, so that you can see and change it.
        val names = books.filterNot { it.isArchive() }.map { it.name }
        Chips {
            (names + (s.hiddenNotebooks - names.toSet())).forEach { n ->
                val isHidden = n in s.hiddenNotebooks
                Choice(isHidden, n.removeSuffix(".org")) { change(s.copy(hiddenNotebooks = if (isHidden) s.hiddenNotebooks - n else s.hiddenNotebooks + n)) }
            }
        }

        Heading(R.string.reviews)
        Hint(R.string.reviews_hint)
        Stepper(s.reviewEveryDays, 0..30, if (s.reviewEveryDays == 0) stringResource(R.string.reviews_off) else stringResource(R.string.every_n, unitName(TimeUnit.DAY, s.reviewEveryDays))) { change(s.copy(reviewEveryDays = it)) }
        if (s.reviewEveryDays > 0) {
            Stepper(s.reviewHour, 0..23, stringResource(R.string.at_time, clock(s.reviewHour))) { change(s.copy(reviewHour = it)) }
            Field(R.string.review_text, s.reviewPrompt, lines = 4) { change(s.copy(reviewPrompt = it)) }
            if (s.reviewPrompt != usual.reviewPrompt) TextButton({ change(s.copy(reviewPrompt = usual.reviewPrompt)) }) { Text(stringResource(R.string.use_default_text)) }
        }

        Heading(R.string.thoughty_reminders)
        Hint(R.string.thoughty_reminders_hint)
        Stepper(s.remindersPerDay, 0..20, stringResource(R.string.per_day, s.remindersPerDay)) { change(s.copy(remindersPerDay = it)) }
        Label(R.string.quiet_hours)
        Stepper(s.quietFromHour, 0..23, stringResource(R.string.from_time, clock(s.quietFromHour))) { change(s.copy(quietFromHour = it)) }
        Stepper(s.quietToHour, 0..23, stringResource(R.string.to_time, clock(s.quietToHour))) { change(s.copy(quietToHour = it)) }

        if (link.state.mail.isNotEmpty()) {
            Heading(R.string.new_email)
            Hint(R.string.new_email_hint)
            Stepper(s.mailEveryMinutes, 0..1440, if (s.mailEveryMinutes == 0) stringResource(R.string.mail_never) else stringResource(R.string.mail_every, stringResource(R.string.minutes, s.mailEveryMinutes)), 15) { change(s.copy(mailEveryMinutes = it)) }
        }

        Heading(R.string.limits)
        Hint(R.string.steps_hint)
        Stepper(s.maxSteps, 1..100, pluralStringResource(R.plurals.steps, s.maxSteps, s.maxSteps)) { change(s.copy(maxSteps = it)) }

        // The room below keeps a message from covering the button.
        Button({
            saving = true
            ui.run {
                try { ui.ask { ui.graph.thoughty.act(Act.ChangeSettings(s)); if (draft == s) draft = null; ui.say(R.string.settings_saved) } } finally { saving = false }
            }
        }, Modifier.padding(top = 20.dp, bottom = 72.dp), enabled = !saving && draft != null && draft != now) { Text(stringResource(R.string.save_settings)) }
    }
}
