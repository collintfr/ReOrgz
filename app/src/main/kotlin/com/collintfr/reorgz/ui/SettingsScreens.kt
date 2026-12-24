package com.collintfr.reorgz.ui

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.res.pluralStringResource
import com.collintfr.reorgz.core.WaysOut
import com.collintfr.reorgz.data.PickedFolder
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.orgzly.TimeUnit
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.Notifications
import com.collintfr.reorgz.core.NotifyRule
import com.collintfr.reorgz.core.NotifyStyle
import com.collintfr.reorgz.core.ReminderSettings
import com.collintfr.reorgz.core.thoughty.ThoughtySettings
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.Secrets
import com.collintfr.reorgz.data.ThemeMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** Lets the user pick the one folder that ReOrgz can use. */
@Composable
fun FolderChoice() {
    val ui = LocalUi.current
    val settings by ui.graph.settings.flow.collectAsState()
    val books by ui.graph.notes.notebooks.collectAsState()
    val missing by ui.graph.notes.missing.collectAsState()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) ui.run { PickedFolder.keepAccess(ui.context, tree); ui.graph.useFolder(tree.toString()) }
    }
    Hint(R.string.choose_folder_hint)
    val folder = remember(settings.folder) { ui.graph.folder }
    if (folder != null) {
        Text(folder.path?.path ?: Uri.decode(settings.folder.substringAfterLast('/')), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
        if (missing) Text(stringResource(R.string.check_files), color = MaterialTheme.colorScheme.error)
        else Hint(pluralStringResource(R.plurals.org_files_here, books.size, books.size))
    }
    val label = stringResource(if (folder == null) R.string.choose_folder else R.string.change_folder)
    if (folder == null || missing) Button({ pick.launch(null) }, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(label) }
    else OutlinedButton({ pick.launch(null) }, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(label) }
    Hint(R.string.folder_limits)
}

@Composable
fun FolderScreen() = ColumnPage(stringResource(R.string.notebooks_folder)) { FolderChoice() }

@Composable
private fun Link(title: Int, about: String, onClick: () -> Unit) = ListItem({ Text(stringResource(title)) }, Modifier.clickable(onClick = onClick), supportingContent = { Text(about) })

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen() {
    val ui = LocalUi.current
    val s by ui.graph.settings.flow.collectAsState()
    fun change(block: (AppSettings) -> AppSettings) { ui.graph.settings.update(block) }
    ColumnPage(stringResource(R.string.settings)) {
        PhoneChecks()
        Link(R.string.sync, stringResource(R.string.sync_about)) { ui.go(Place.Sync) }
        Link(R.string.reminders_and_alarms, stringResource(R.string.reminders_about)) { ui.go(Place.ReminderSetup) }
        Link(R.string.stop_ways, stringResource(R.string.stop_ways_about)) { ui.go(Place.StopWays) }
        Link(R.string.thoughty, stringResource(R.string.thoughty_about)) { ui.go(Place.ThoughtySetup) }
        Link(R.string.notebooks_folder, ui.graph.folder?.path?.path ?: stringResource(R.string.folder_about)) { ui.go(Place.PickFolder) }
        val updates by ui.graph.updater.state.collectAsState()
        Link(R.string.updates, ui.graph.updater.newer(updates)?.let { stringResource(R.string.update_ready, it.version) } ?: stringResource(R.string.version_now, ui.graph.updater.current)) { ui.go(Place.Updates) }
        Link(R.string.setup_again, stringResource(R.string.setup_about)) { ui.go(Place.Setup) }

        Heading(R.string.look)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ThemeMode.SYSTEM to R.string.theme_system, ThemeMode.LIGHT to R.string.theme_light, ThemeMode.DARK to R.string.theme_dark).forEach { (t, name) -> FilterChip(s.theme == t, { change { it.copy(theme = t) } }, { Text(stringResource(name)) }) }
        }
        Toggle(R.string.phone_colors, s.phoneColors, R.string.phone_colors_hint) { v -> change { it.copy(phoneColors = v) } }
        Toggle(R.string.pure_black, s.pureBlack, R.string.pure_black_hint) { v -> change { it.copy(pureBlack = v) } }

        Heading(R.string.agenda)
        Stepper(s.agendaDays, 1..60, pluralStringResource(R.plurals.days, s.agendaDays, s.agendaDays)) { v -> change { it.copy(agendaDays = v) } }
        Text(stringResource(R.string.coming_up), style = MaterialTheme.typography.titleSmall)
        Hint(R.string.coming_hint)
        Stepper(s.comingDays, 0..90, if (s.comingDays == 0) stringResource(R.string.off) else pluralStringResource(R.plurals.days, s.comingDays, s.comingDays)) { v -> change { it.copy(comingDays = v) } }
        Toggle(R.string.show_text, s.showText, R.string.show_text_hint) { v -> change { it.copy(showText = v) } }
        Toggle(R.string.week_monday, s.weekStartsMonday) { v -> change { it.copy(weekStartsMonday = v) } }

        Heading(R.string.new_notes)
        var inbox by remember { mutableStateOf(s.inbox) }
        Field(R.string.inbox, inbox, R.string.inbox_hint) { v -> inbox = v; com.collintfr.reorgz.data.NoteActions.fileName(v)?.let { n -> change { it.copy(inbox = n) } } }
        Hint(stringResource(R.string.about_app, ui.context.packageManager.getPackageInfo(ui.context.packageName, 0).versionName.orEmpty()), Modifier.padding(top = 24.dp))
    }
}

/** Phone settings that can stop alarms. */
@Composable
fun PhoneChecks(always: Boolean = false) {
    val ui = LocalUi.current
    val c = ui.context
    var version by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { version++; onPauseOrDispose { } }
    val app = Uri.parse("package:${c.packageName}")
    val checks = remember(version) {
        buildList {
            if (!c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) add(R.string.check_notices to Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName))
            if (!c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()) add(R.string.check_exact to Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, app))
            if (Build.VERSION.SDK_INT >= 34 && !c.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) add(R.string.check_full to Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, app))
            c.getSystemService(AudioManager::class.java).let { if (it.getStreamVolume(AudioManager.STREAM_ALARM) * 4 < it.getStreamMaxVolume(AudioManager.STREAM_ALARM)) add(R.string.check_volume to Intent(Settings.ACTION_SOUND_SETTINGS)) }
            @android.annotation.SuppressLint("BatteryLife")
            if (!c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) add(R.string.check_battery to Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app))
        }
    }
    if (checks.isNotEmpty()) Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(stringResource(R.string.checks_title), style = MaterialTheme.typography.titleMedium)
            checks.forEach { (text, intent) -> Text(stringResource(text), Modifier.padding(top = 8.dp)); TextButton({ runCatching { c.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text(stringResource(R.string.open_phone_setting)) } }
        }
    } else if (always) Hint(R.string.checks_good)
}

@Composable
fun styleName(s: NotifyStyle): String = stringResource(when (s) { NotifyStyle.SILENT -> R.string.style_silent; NotifyStyle.STANDARD -> R.string.style_standard; NotifyStyle.PERSISTENT -> R.string.style_persistent; NotifyStyle.NAG -> R.string.style_nag; NotifyStyle.ALARM -> R.string.style_alarm })

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StylePicker(value: NotifyStyle, onChange: (NotifyStyle) -> Unit) = FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { NotifyStyle.entries.forEach { s -> FilterChip(value == s, { onChange(s) }, { Text(styleName(s)) }) } }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderScreen() {
    val ui = LocalUi.current
    val all by ui.graph.settings.flow.collectAsState()
    val s = all.reminders
    fun change(block: (ReminderSettings) -> ReminderSettings) { ui.graph.settings.update { it.copy(reminders = block(it.reminders)) } }
    var picking by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    when (picking) {
        "day" -> TimeDialog(s.allDayTime, { picking = "" }) { t -> change { it.copy(allDayHour = t.hour, allDayMinute = t.minute) } }
        "summary" -> TimeDialog(LocalTime.of(s.summaryHour ?: 8, s.summaryMinute), { picking = "" }) { t -> change { it.copy(summaryHour = t.hour, summaryMinute = t.minute) } }
    }
    if (adding) RuleSheet({ adding = false }) { r -> change { it.copy(rules = it.rules + r) }; adding = false }
    fun time(h: Int, m: Int) = Notifications.clock(LocalDate.now().atTime(h, m))
    ColumnPage(stringResource(R.string.reminders_and_alarms)) {
        Heading(R.string.remind_about)
        Toggle(R.string.remind_start, s.remindScheduled) { v -> change { it.copy(remindScheduled = v) } }
        Toggle(R.string.remind_due, s.remindDeadlines) { v -> change { it.copy(remindDeadlines = v) } }
        Toggle(R.string.remind_event, s.remindEvents) { v -> change { it.copy(remindEvents = v) } }
        Heading(R.string.usual_style)
        StylePicker(s.style) { v -> change { it.copy(style = v) } }
        Heading(R.string.how_early)
        LeadPicker(s.leadMinutes) { v -> change { it.copy(leadMinutes = v) } }
        Heading(R.string.no_time)
        Row2 { Text(stringResource(R.string.no_time_text), Modifier.weight(1f)); AssistChip({ picking = "day" }, { Text(time(s.allDayHour, s.allDayMinute)) }) }

        Heading(R.string.rules)
        Hint(R.string.rules_hint)
        s.rules.forEach { r ->
            ListItem(
                { Text(if (r.tag.isNotEmpty()) stringResource(R.string.rule_tag, r.tag) else stringResource(R.string.rule_notebook, r.notebook)) },
                supportingContent = { Text(styleName(r.style) + " · " + r.leadMinutes.map { leadName(it) }.joinToString(", ")) },
                trailingContent = { Press(Icons.Default.Delete, R.string.delete) { change { it.copy(rules = it.rules - r) } } },
            )
        }
        OutlinedButton({ adding = true }) { Text(stringResource(R.string.add_rule)) }

        Heading(R.string.morning_summary)
        Toggle(R.string.show_summary, s.summaryHour != null, R.string.summary_hint) { v -> change { it.copy(summaryHour = if (v) 8 else null) } }
        s.summaryHour?.let { h -> AssistChip({ picking = "summary" }, { Text(time(h, s.summaryMinute)) }) }

        Heading(R.string.alarms)
        Text(stringResource(R.string.sound), style = MaterialTheme.typography.titleSmall)
        SoundPicker(s.sound) { v -> change { it.copy(sound = v) } }
        Text(stringResource(R.string.snooze), style = MaterialTheme.typography.titleSmall)
        Stepper(s.snoozeMinutes, 1..60, stringResource(R.string.minutes, s.snoozeMinutes)) { v -> change { it.copy(snoozeMinutes = v) } }
        Text(stringResource(R.string.repeat_reminder), style = MaterialTheme.typography.titleSmall)
        Stepper(s.nagMinutes, 1..120, stringResource(R.string.minutes, s.nagMinutes)) { v -> change { it.copy(nagMinutes = v) } }
        TextButton({ ui.context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ui.context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }) { Text(stringResource(R.string.phone_notice_settings)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RuleSheet(onClose: () -> Unit, onSave: (NotifyRule) -> Unit) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var byTag by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var style by remember { mutableStateOf(NotifyStyle.STANDARD) }
    var lead by remember { mutableStateOf(listOf(0)) }
    Sheet(stringResource(R.string.add_rule), onClose) {
        Row2 { FilterChip(byTag, { byTag = true; name = "" }, { Text(stringResource(R.string.by_tag)) }); FilterChip(!byTag, { byTag = false; name = "" }, { Text(stringResource(R.string.by_notebook)) }) }
        if (byTag) Field(R.string.tag, name) { name = it.trim().trim(':') }
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { books.filterNot { it.isArchive }.forEach { n -> FilterChip(name == n.name.removeSuffix(".org"), { name = n.name.removeSuffix(".org") }, { Text(n.label) }) } }
        StylePicker(style) { style = it }
        LeadPicker(lead) { lead = it }
        Button({ onSave(if (byTag) NotifyRule(tag = name, style = style, leadMinutes = lead) else NotifyRule(notebook = name, style = style, leadMinutes = lead)) }, Modifier.fillMaxWidth(), enabled = name.isNotBlank()) { Text(stringResource(R.string.save_rule)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThoughtySetupScreen() = ColumnPage(stringResource(R.string.thoughty_settings)) { ThoughtyParts(all = true) }

/** A key that many services at home don't need. */
@Composable
private fun OptionalKey(name: String) {
    val ui = LocalUi.current
    var key by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(ui.graph.secrets.has(name)) }
    Field(R.string.optional_key, key, if (saved) R.string.keep_secret else R.string.key_optional, secret = true) { key = it }
    if (key.isNotBlank()) OutlinedButton({ ui.graph.secrets[name] = key.trim(); key = ""; saved = true; ui.say(R.string.key_saved) }) { Text(stringResource(R.string.save_key)) }
    else if (saved) OutlinedButton({ ui.graph.secrets[name] = ""; saved = false }) { Text(stringResource(R.string.remove_key)) }
}

/** Thoughty's settings. The first setup shows only the main ones. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.ThoughtyParts(all: Boolean) {
    val ui = LocalUi.current
    val books by ui.graph.notes.notebooks.collectAsState()
    var s by remember { mutableStateOf(ui.graph.settings.value.thoughty) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var find by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf("") }
    var looking by remember { mutableStateOf(false) }
    fun change(next: ThoughtySettings) { s = next; ui.graph.settings.update { it.copy(thoughty = next) } }
    Hint(R.string.thoughty_setup_about)
    Heading(R.string.connection)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("OpenRouter" to "https://openrouter.ai/api/v1", "OpenAI" to "https://api.openai.com/v1", "Ollama" to "http://192.168.1.2:11434/v1", "LM Studio" to "http://192.168.1.2:1234/v1").forEach { (n, u) -> FilterChip(s.url == u, { change(s.copy(url = u)); models = emptyList() }, { Text(n) }) }
    }
    Field(R.string.address, s.url, R.string.model_address_hint) { change(s.copy(url = it.trim())) }
    OptionalKey(Secrets.MODEL)
    Field(R.string.model, s.model, R.string.model_hint) { change(s.copy(model = it.trim())) }
    OutlinedButton({
        problem = ""; models = emptyList(); looking = true
        ui.run {
            val list = ui.graph.client.models(s.url, ui.graph.secrets[Secrets.MODEL])
            models = list.names; problem = list.bad?.let(ui.graph::explain).orEmpty(); looking = false
        }
    }, enabled = !looking) { Text(stringResource(R.string.show_models)) }
    if (looking) Hint(R.string.models_looking)
    if (problem.isNotEmpty()) Text(problem, color = MaterialTheme.colorScheme.error)
    if (models.isNotEmpty()) {
        OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.find_model)) }, singleLine = true)
        models.filter { it.contains(find, true) }.take(12).forEach { m -> TextButton({ change(s.copy(model = m)); models = emptyList() }) { Text(m) } }
    }
    Hint(R.string.privacy_hint)

    if (all) {
        Heading(R.string.behavior)
        Field(R.string.instructions, s.instructions, R.string.instructions_hint, lines = 4) { change(s.copy(instructions = it)) }
        if (s.instructions != ThoughtySettings.DEFAULT_INSTRUCTIONS) TextButton({ change(s.copy(instructions = ThoughtySettings.DEFAULT_INSTRUCTIONS)) }) { Text(stringResource(R.string.use_default_text)) }
        Text(stringResource(R.string.hidden_notebooks), style = MaterialTheme.typography.titleSmall)
        Hint(R.string.hidden_hint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { books.filterNot { it.isArchive }.forEach { n -> FilterChip(n.name in s.hiddenNotebooks, { change(s.copy(hiddenNotebooks = if (n.name in s.hiddenNotebooks) s.hiddenNotebooks - n.name else s.hiddenNotebooks + n.name)) }, { Text(n.label) }) } }
    }

    if (all) {
        Heading(R.string.scheduled_tasks)
        Hint(R.string.scheduled_tasks_hint)
        OutlinedButton({ ui.go(Place.Tasks) }) { Text(stringResource(R.string.open_tasks)) }
    }
    Heading(R.string.reviews)
    Hint(R.string.reviews_hint)
    Stepper(s.reviewEveryDays, 0..30, if (s.reviewEveryDays == 0) stringResource(R.string.reviews_off) else stringResource(R.string.every_n, unitName(TimeUnit.DAY, s.reviewEveryDays))) { change(s.copy(reviewEveryDays = it)) }
    if (s.reviewEveryDays > 0) {
        Stepper(s.reviewHour, 0..23, stringResource(R.string.at_time, Notifications.clock(LocalDate.now().atTime(s.reviewHour, 0)))) { change(s.copy(reviewHour = it)) }
        Field(R.string.review_text, s.reviewPrompt, lines = 4) { change(s.copy(reviewPrompt = it)) }
        if (s.reviewPrompt != ThoughtySettings.DEFAULT_REVIEW) TextButton({ change(s.copy(reviewPrompt = ThoughtySettings.DEFAULT_REVIEW)) }) { Text(stringResource(R.string.use_default_text)) }
    }

    Heading(R.string.thoughty_reminders)
    Hint(R.string.thoughty_reminders_hint)
    Stepper(s.remindersPerDay, 0..20, stringResource(R.string.per_day, s.remindersPerDay)) { change(s.copy(remindersPerDay = it)) }
    Text(stringResource(R.string.quiet_hours), style = MaterialTheme.typography.titleSmall)
    Stepper(s.quietFromHour, 0..23, stringResource(R.string.from_time, Notifications.clock(LocalDate.now().atTime(s.quietFromHour, 0)))) { change(s.copy(quietFromHour = it)) }
    Stepper(s.quietToHour, 0..23, stringResource(R.string.to_time, Notifications.clock(LocalDate.now().atTime(s.quietToHour, 0)))) { change(s.copy(quietToHour = it)) }

    Heading(R.string.limits)
    Hint(R.string.limits_hint)
    Stepper(s.maxSteps, 4..50, pluralStringResource(R.plurals.steps, s.maxSteps, s.maxSteps), 2) { change(s.copy(maxSteps = it)) }
    TokenField(R.string.context_tokens, R.string.context_tokens_hint, s.contextTokens, ThoughtySettings.CONTEXT) { change(s.copy(contextTokens = it)) }
    TokenField(R.string.turn_tokens, R.string.turn_tokens_hint, s.turnTokens, ThoughtySettings.TURN) { change(s.copy(turnTokens = it)) }

    if (all) {
        Heading(R.string.voice_notes)
        Hint(R.string.voice_hint)
        Field(R.string.voice_address, s.voiceUrl) { change(s.copy(voiceUrl = it.trim())) }
        if (s.voiceUrl.isNotBlank()) {
            Field(R.string.model, s.voiceModel) { change(s.copy(voiceModel = it.trim())) }
            OptionalKey(Secrets.VOICE)
        }
    }
}

@Composable
fun StopWaysScreen() {
    val ui = LocalUi.current
    val data by ui.graph.alarms.flow.collectAsState()
    ColumnPage(stringResource(R.string.stop_ways)) {
        Hint(R.string.stop_ways_hint)
        val settings by ui.graph.settings.flow.collectAsState()
        val ways = settings.reminders.waysOut
        fun change(next: WaysOut) { ui.graph.settings.update { it.copy(reminders = it.reminders.copy(waysOut = next)) } }
        Heading(R.string.ways_out)
        Hint(R.string.ways_out_hint)
        Toggle(R.string.stop_slider, ways.slider) { change(ways.copy(slider = it)) }
        if (ways.slider) Stepper(ways.sliderMatches, 1..100, pluralStringResource(R.plurals.matches, ways.sliderMatches, ways.sliderMatches)) { change(ways.copy(sliderMatches = it)) }
        Toggle(R.string.stop_numbers, ways.numbers) { change(ways.copy(numbers = it)) }
        Toggle(R.string.stop_reason, ways.reason) { change(ways.copy(reason = it)) }
        if (ways.reason) Stepper(ways.reasonWords, 30..500, pluralStringResource(R.plurals.words, ways.reasonWords, ways.reasonWords), 10) { change(ways.copy(reasonWords = it)) }
        Heading(R.string.codes)
        data.codes.forEach { c -> ListItem({ Text(c.name) }, supportingContent = { Text(c.value, maxLines = 1) }, trailingContent = { Press(Icons.Default.Delete, R.string.delete) { ui.graph.alarms.deleteCode(c.name) } }) }
        OutlinedButton({ ui.go(Place.Learn(code = true)) }) { Text(stringResource(R.string.add_code)) }
        Heading(R.string.items)
        data.items.forEach { i -> ListItem({ Text(i.name) }, supportingContent = { Text(i.words.joinToString(" "), maxLines = 1) }, trailingContent = { Press(Icons.Default.Delete, R.string.delete) { ui.graph.alarms.deleteItem(i.name) } }) }
        OutlinedButton({ ui.go(Place.Learn(code = false)) }) { Text(stringResource(R.string.add_item)) }
    }
}

/** Saves a number only while it is in [range], so half of a number does no harm. */
@Composable
private fun TokenField(label: Int, hint: Int, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    var typed by remember { mutableStateOf(value.toString()) }
    Field(label, typed, hint, number = true) { text ->
        typed = text.filter { it.isDigit() }
        typed.toIntOrNull()?.takeIf { it in range }?.let(onChange)
    }
}
