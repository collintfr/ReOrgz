package com.collintfr.reorgz.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.update.UpdateStep
import com.collintfr.reorgz.update.UpdateWorker
import com.collintfr.reorgz.update.Updater

@Composable
fun UpdateScreen() {
    val ui = LocalUi.current
    val updater = ui.graph.updater
    val settings by ui.graph.settings.flow.collectAsState()
    val data by updater.state.collectAsState()
    val step by updater.step.collectAsState()
    val progress by updater.progress.collectAsState()
    val new = remember(data) { updater.newer(data) }
    val busy = step in Updater.BUSY
    ColumnPage(stringResource(R.string.updates)) {
        Text(stringResource(R.string.version_now, updater.current))
        if (new != null) Card(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Column(Modifier.padding(14.dp), Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.update_ready, new.version), style = MaterialTheme.typography.titleMedium)
                if (new.notes.isNotEmpty()) Text(new.notes)
                Button({ ui.run { updater.download(new)?.let { updater.install(ui.context, it) } } }, Modifier.fillMaxWidth(), enabled = !busy) {
                    Text(stringResource(R.string.download_install, (new.size / 1_000_000).toInt()))
                }
                if (step == UpdateStep.DOWNLOADING) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
                Hint(R.string.update_hint)
            }
        }
        val message = when (step) {
            UpdateStep.CHECKING -> R.string.update_checking
            UpdateStep.CURRENT -> R.string.update_current
            UpdateStep.DOWNLOADING -> R.string.update_downloading
            UpdateStep.INSTALLING -> R.string.update_installing
            UpdateStep.NO_ANSWER -> R.string.update_no_answer
            UpdateStep.BAD_FILE -> R.string.update_bad_file
            UpdateStep.NOT_INSTALLED -> R.string.update_not_installed
            UpdateStep.IDLE -> null
        }
        val isProblem = step == UpdateStep.NO_ANSWER || step == UpdateStep.BAD_FILE || step == UpdateStep.NOT_INSTALLED
        if (message != null) Text(stringResource(message), Modifier.padding(vertical = 8.dp), if (isProblem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ ui.run { updater.check() } }, Modifier.fillMaxWidth().padding(vertical = 8.dp), enabled = !busy) { Text(stringResource(R.string.check_updates)) }
        Toggle(R.string.update_daily, settings.checkUpdates, R.string.update_daily_hint) { v ->
            ui.graph.settings.update { it.copy(checkUpdates = v) }
            UpdateWorker.schedule(ui.context, v)
        }
    }
}
