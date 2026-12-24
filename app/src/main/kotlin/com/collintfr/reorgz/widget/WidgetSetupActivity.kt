package com.collintfr.reorgz.widget

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.appwidget.AppWidgetManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.app
import com.collintfr.reorgz.data.SavedSearch
import com.collintfr.reorgz.data.WidgetLook
import com.collintfr.reorgz.ui.Heading
import com.collintfr.reorgz.ui.Hint
import com.collintfr.reorgz.ui.ReOrgzTheme
import com.collintfr.reorgz.ui.Stepper
import com.collintfr.reorgz.ui.Toggle

/** Sets how one agenda or calendar widget looks. */
class WidgetSetupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val number = intent.widgetNumber()
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, number)
        // Android adds the widget only after this screen finishes well.
        setResult(Activity.RESULT_CANCELED, result)
        if (number == AppWidgetManager.INVALID_APPWIDGET_ID) return finish()
        val settings = app.graph.settings
        val isCalendar = AppWidgetManager.getInstance(this).getAppWidgetInfo(number)?.provider?.className == CalendarWidgetReceiver::class.java.name
        setContent {
            ReOrgzTheme(settings.value) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    WidgetSetup(settings.value.widgets[number] ?: WidgetLook(), settings.value.searches, isCalendar) { look ->
                        settings.update { it.copy(widgets = it.widgets + (number to look)) }
                        Widgets.update(this)
                        setResult(Activity.RESULT_OK, result)
                        finish()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WidgetSetup(start: WidgetLook, searches: List<SavedSearch>, isCalendar: Boolean = false, onSave: (WidgetLook) -> Unit) {
    var look by remember { mutableStateOf(start) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Text(stringResource(if (isCalendar) R.string.calendar_widget else R.string.agenda_widget), style = MaterialTheme.typography.headlineSmall)
        Hint(R.string.widget_resize_hint)
        Toggle(R.string.show_done_tasks, look.showDone) { look = look.copy(showDone = it) }
        if (!isCalendar) {
            Heading(R.string.days_to_show)
            Stepper(look.days, 1..60, pluralStringResource(R.plurals.days, look.days, look.days)) { look = look.copy(days = it) }
            Heading(R.string.rows_to_show)
            Stepper(look.rows, 0..50, if (look.rows == 0) stringResource(R.string.all_rows) else pluralStringResource(R.plurals.rows, look.rows, look.rows)) { look = look.copy(rows = it) }
            Heading(R.string.text_size)
            Stepper(look.textSize, 10..24, look.textSize.toString()) { look = look.copy(textSize = it) }
            Toggle(R.string.show_background, look.showBackground) { look = look.copy(showBackground = it) }
            if (searches.isNotEmpty()) {
                Heading(R.string.show_only)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(look.search.isEmpty(), { look = look.copy(search = "") }, { Text(stringResource(R.string.all)) })
                    searches.forEach { s -> FilterChip(look.search == s.query, { look = look.copy(search = s.query) }, { Text(s.name) }) }
                }
            }
        }
        Button({ onSave(look) }, Modifier.fillMaxWidth().padding(top = 20.dp)) { Text(stringResource(R.string.save_widget)) }
    }
}
