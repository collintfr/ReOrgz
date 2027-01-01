package com.collintfr.reorgz.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.collintfr.reorgz.R
import com.collintfr.reorgz.data.Secrets
import java.io.File

/** Records speech and turns it into text with the user's own speech service. */
@Composable
fun VoiceButton(onWords: (String) -> Unit) {
    val ui = LocalUi.current
    val file = remember { File(ui.context.cacheDir, "voice.m4a") }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var working by remember { mutableStateOf(false) }
    fun begin() {
        runCatching {
            recorder = MediaRecorder(ui.context).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64_000); setAudioSamplingRate(16_000); setOutputFile(file.path); prepare(); start()
            }
        }.onFailure { recorder = null; ui.say(R.string.voice_no_mic) }
    }
    fun end() {
        runCatching { recorder?.stop() }
        recorder?.release()
        recorder = null
        working = true
        val s = ui.graph.settings.value.thoughty
        ui.run {
            runCatching { ui.graph.speech.transcribe(s.voiceUrl, ui.graph.secrets[Secrets.VOICE], s.voiceModel, file) }.onSuccess(onWords).onFailure { ui.say(R.string.voice_server_problem) }
            file.delete()
            working = false
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) begin() else ui.say(R.string.voice_permission) }
    DisposableEffect(Unit) { onDispose { recorder?.release() } }
    if (recorder != null) Press(Icons.Default.Stop, R.string.stop_listening, MaterialTheme.colorScheme.error) { end() }
    else Press(Icons.Default.Mic, if (working) R.string.voice_working else R.string.voice_note, enabled = !working) {
        if (ui.context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin() else ask.launch(Manifest.permission.RECORD_AUDIO)
    }
}
