package com.collintfr.reorgz.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.collintfr.reorgz.R
import com.collintfr.reorgz.alarm.SavedCode
import com.collintfr.reorgz.alarm.SavedItem
import com.collintfr.reorgz.camera.CodeReader
import com.collintfr.reorgz.camera.FrameReader
import com.collintfr.reorgz.camera.GUIDE_SHARE
import com.collintfr.reorgz.camera.ItemReader
import com.collintfr.reorgz.camera.LabelLearner
import java.util.concurrent.Executors

/** Shows the camera and passes each frame to [reader]. */
@Composable
fun CameraView(reader: FrameReader, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    if (!allowed) {
        LaunchedEffect(Unit) { ask.launch(Manifest.permission.CAMERA) }
        return Column(modifier.padding(16.dp)) { Text(stringResource(R.string.camera_permission)); Button({ ask.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.allow_camera)) } }
    }
    var request by remember { mutableStateOf<SurfaceRequest?>(null) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var light by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val thread = remember { Executors.newSingleThreadExecutor() }
    val analysis = remember { ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build() }
    LaunchedEffect(owner) {
        runCatching {
            val provider = ProcessCameraProvider.awaitInstance(context)
            val preview = Preview.Builder().build().apply { setSurfaceProvider { request = it } }
            provider.unbindAll()
            camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }.onFailure { failed = true }
    }
    DisposableEffect(reader) {
        analysis.setAnalyzer(thread, reader)
        onDispose { analysis.clearAnalyzer(); runCatching { thread.execute { reader.close() } } }
    }
    DisposableEffect(Unit) { onDispose { runCatching { ProcessCameraProvider.getInstance(context).get().unbindAll() }; thread.shutdown() } }
    Box(modifier) {
        if (failed) Text(stringResource(R.string.camera_problem), Modifier.align(Alignment.Center), MaterialTheme.colorScheme.error)
        request?.let { CameraXViewfinder(it, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        val color = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxSize()) {
            val side = size.minDimension * GUIDE_SHARE
            drawRoundRect(color, Offset((size.width - side) / 2, (size.height - side) / 2), Size(side, side), CornerRadius(24f), Stroke(3.dp.toPx()))
        }
        Box(Modifier.align(Alignment.TopEnd)) { Press(if (light) Icons.Default.FlashOff else Icons.Default.FlashOn, if (light) R.string.light_off else R.string.light_on, color) { light = !light; camera?.cameraControl?.enableTorch(light) } }
    }
}

/** Saves a new code or item that can stop alarms. */
@Composable
fun LearnScreen(code: Boolean) {
    val ui = LocalUi.current
    var value by remember { mutableStateOf<String?>(null) }
    var words by remember { mutableStateOf<List<String>?>(null) }
    var progress by remember { mutableStateOf(-1f) }
    var failed by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var tested by remember { mutableStateOf(false) }
    val main = remember { ui.context.mainExecutor }
    Page(stringResource(if (code) R.string.add_code else R.string.add_item)) { space ->
        Column(Modifier.fillMaxSize().padding(space).padding(16.dp)) {
            if (value == null && words == null) {
                Text(stringResource(if (code) R.string.scan_code_hint else R.string.learn_item_hint), Modifier.padding(bottom = 12.dp))
                val reader: FrameReader = remember {
                    if (code) CodeReader(careful = true) { v -> main.execute { value = v } }
                    else LabelLearner({ p -> main.execute { progress = p } }) { w -> main.execute { progress = -1f; words = w; failed = w == null } }
                }
                CameraView(reader, Modifier.weight(1f).fillMaxWidth())
                if (failed) Text(stringResource(R.string.learn_failed), color = MaterialTheme.colorScheme.error)
                if (progress >= 0) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth().padding(vertical = 12.dp))
                else if (reader is LabelLearner) Button({ failed = false; progress = 0f; reader.begin() }, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.start_learning)) }
            } else {
                Text(stringResource(if (code) R.string.code_found else R.string.item_found), style = MaterialTheme.typography.titleMedium)
                Hint(value ?: words!!.joinToString(" "))
                Field(R.string.name, name, R.string.stop_name_hint) { name = it.replace(",", "") }
                val w = words
                if (w != null && !tested) {
                    Text(stringResource(R.string.test_item))
                    val reader = remember(w) { ItemReader(mapOf("x" to w), { s -> if (s.done) main.execute { tested = true } }, { }) }
                    CameraView(reader, Modifier.weight(1f).fillMaxWidth())
                }
                if (tested) Text(stringResource(R.string.item_works), color = MaterialTheme.colorScheme.primary)
                Button({ value?.let { ui.graph.alarms.saveCode(SavedCode(name.trim(), it)) } ?: ui.graph.alarms.saveItem(SavedItem(name.trim(), w!!)); ui.back() }, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = name.isNotBlank()) { Text(stringResource(if (code) R.string.save_code else R.string.save_item)) }
                OutlinedButton({ value = null; words = null; tested = false }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan_again)) }
            }
        }
    }
}
