package com.collintfr.reorgz.alarm

import android.app.KeyguardManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.collintfr.reorgz.R
import com.collintfr.reorgz.app
import com.collintfr.reorgz.camera.CodeReader
import com.collintfr.reorgz.camera.ItemReader
import com.collintfr.reorgz.camera.ObjectReader
import com.collintfr.reorgz.camera.Sighting
import com.collintfr.reorgz.core.AlarmEvent
import com.collintfr.reorgz.core.Proof
import com.collintfr.reorgz.core.Ring
import com.collintfr.reorgz.core.StopMethod
import com.collintfr.reorgz.core.isOnPhone
import com.collintfr.reorgz.core.usesCamera
import com.collintfr.reorgz.core.NumbersTask
import com.collintfr.reorgz.core.SliderTask
import com.collintfr.reorgz.core.WaysOut
import com.collintfr.reorgz.core.recognition.ObjectCategories
import com.collintfr.reorgz.core.recognition.WrittenReason
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.ui.CameraView
import com.collintfr.reorgz.ui.Hint
import com.collintfr.reorgz.ui.ReOrgzTheme
import com.collintfr.reorgz.ui.plain
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import java.time.LocalDateTime
import kotlin.math.roundToInt
import java.util.Locale

/** The screen that shows over the lock screen while an alarm rings. */
class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // The alarm keeps ringing, so going back has no use.
        onBackPressedDispatcher.addCallback(this) { }
        val settings = app.whenUnlocked { it.settings.value } ?: AppSettings(phoneColors = false)
        setContent {
            val data by app.alarms.flow.collectAsState()
            val ring = data.state.ringing
            if (ring == null) LaunchedEffect(Unit) { finish() } else ReOrgzTheme(settings) { RingScreen(ring, data, ::stop) { app.alarms.send(AlarmEvent.Snooze) } }
        }
    }

    private fun stop(proof: Proof, markDone: Boolean) {
        val ring = app.alarms.data.state.ringing ?: return
        app.alarms.send(AlarmEvent.Stop(proof))
        if (app.alarms.data.state.ringing != ring && markDone) {
            app.alarms.finishLater(ring.ref)
            // The app marks the task done now, or after the first unlock.
            app.whenUnlocked { g -> g.scope.launch { g.applyFinished() } }
        }
    }
}

@Composable
fun RingScreen(ring: Ring, data: AlarmData, onStop: (Proof, Boolean) -> Unit, onSnooze: () -> Unit) {
    var time by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); time = LocalDateTime.now() } }
    var checking by remember(ring.key) { mutableStateOf(false) }
    var choosing by remember(ring.key) { mutableStateOf(false) }
    var way by remember(ring.key) { mutableStateOf(ring.stop.takeIf { it != StopMethod.Button && !it.usesCamera }) }
    var proof by remember(ring.key) { mutableStateOf<Proof?>(null) }
    val context = LocalContext.current
    val method = ring.stop
    val isHere = remember(ring, data.codes, data.items) { method.isOnPhone(data.codes.map { it.name }, data.items.map { it.name }) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
            Text(Notifications.clock(time), style = MaterialTheme.typography.displayLarge)
            Text(plain(ring.ref.title), textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineMedium)
            Text(Notifications.whenText(context, ring), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val done = proof
            val chosen = way
            when {
                done != null -> Finish(ring) { onStop(done, it) }
                chosen != null -> {
                    WayOut(chosen, data.waysOut) { proof = it }
                    if (method.usesCamera) TextButton({ way = null }) { Text(stringResource(R.string.back)) }
                }
                method == StopMethod.Button -> Finish(ring) { onStop(Proof.Pressed, it) }
                choosing || !isHere -> {
                    Text(stringResource(if (isHere) R.string.choose_way_out else R.string.missing_stop_way), textAlign = TextAlign.Center)
                    data.waysOut.offered.forEach { w -> OutlinedButton({ way = w }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(wayName(w)) } }
                    if (isHere) TextButton({ choosing = false }) { Text(stringResource(R.string.back)) }
                }
                checking -> {
                    // Scanning is easier with a soft sound, but only once and for a short time.
                    LaunchedEffect(Unit) { context.app.alarms.send(AlarmEvent.AskQuiet) }
                    Check(method, data) { proof = it }
                    TextButton({ checking = false; choosing = true }) { Text(stringResource(R.string.cant_scan)) }
                }
                else -> {
                    Text(stringResource(R.string.show_to_stop, target(method)), textAlign = TextAlign.Center)
                    Button({ checking = true }, Modifier.fillMaxWidth().heightIn(min = 64.dp)) { Text(stringResource(R.string.open_camera)) }
                }
            }
            if (ring.snoozeMinutes > 0 && done == null) OutlinedButton(onSnooze, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.snooze_minutes, ring.snoozeMinutes)) }
        }
    }
}

@Composable
fun wayName(way: StopMethod): String = stringResource(when (way) { StopMethod.Slider -> R.string.stop_slider; StopMethod.Numbers -> R.string.stop_numbers; else -> R.string.stop_reason })

@Composable
private fun WayOut(way: StopMethod, settings: WaysOut, onProof: (Proof) -> Unit) = when (way) {
    StopMethod.Slider -> SliderWay(settings.sliderMatches) { onProof(Proof.SliderMatched) }
    StopMethod.Numbers -> NumbersWay { onProof(Proof.NumbersTapped) }
    else -> Reason(settings.reasonWords) { onProof(Proof.ReasonWritten) }
}

/** The idea comes from QRAlarm's emergency task. */
@Composable
private fun SliderWay(matches: Int, onDone: () -> Unit) {
    val range = SliderTask.RANGE
    fun target(not: Int) = (range - not).random()
    var task by remember { mutableStateOf(SliderTask(target(range.first), matches)) }
    var value by remember { mutableStateOf(range.first.toFloat()) }
    Text(stringResource(R.string.slider_hint), textAlign = TextAlign.Center)
    Text(stringResource(R.string.slider_target, task.target), style = MaterialTheme.typography.headlineLarge)
    Text(value.roundToInt().toString(), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.displayMedium)
    val label = stringResource(R.string.stop_slider)
    Slider(value, { value = it }, Modifier.fillMaxWidth().semantics { contentDescription = label }, valueRange = range.first.toFloat()..range.last.toFloat(), onValueChangeFinished = {
        task = task.release(value.roundToInt(), target(value.roundToInt()))
        if (task.isDone) onDone()
    })
    Text(pluralStringResource(R.plurals.matches_left, task.left, task.left))
}

@Composable
private fun NumbersWay(onDone: () -> Unit) {
    var task by remember { mutableStateOf(NumbersTask(NumbersTask.NUMBERS.shuffled())) }
    Text(stringResource(R.string.numbers_hint, task.order.size), textAlign = TextAlign.Center)
    Text(stringResource(R.string.next_number, task.next), style = MaterialTheme.typography.headlineSmall)
    Column(Modifier.widthIn(max = 400.dp), Arrangement.spacedBy(8.dp)) {
        task.order.chunked(NumbersTask.SIDE).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                row.forEach { n ->
                    val tapped = n < task.next
                    Surface(
                        { task = task.tap(n); if (task.isDone) onDone() }, Modifier.weight(1f).aspectRatio(1f), enabled = !tapped, shape = CircleShape,
                        color = if (tapped) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.primaryContainer,
                        contentColor = if (tapped) MaterialTheme.colorScheme.outlineVariant else MaterialTheme.colorScheme.onPrimaryContainer,
                    ) { Box(contentAlignment = Alignment.Center) { Text(n.toString(), style = MaterialTheme.typography.titleLarge) } }
                }
            }
        }
    }
}

private fun target(m: StopMethod): String = when (m) { is StopMethod.Code -> m.name; is StopMethod.Thing -> ObjectCategories.displayName(m.category); is StopMethod.Items -> m.names.joinToString(", "); else -> "" }

@Composable
private fun Finish(ring: Ring, onStop: (Boolean) -> Unit) {
    if (ring.hasTask) {
        Button({ onStop(true) }, Modifier.fillMaxWidth().heightIn(min = 64.dp)) { Text(stringResource(R.string.stop_and_done)) }
        OutlinedButton({ onStop(false) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.stop_alarm)) }
    } else Button({ onStop(false) }, Modifier.fillMaxWidth().heightIn(min = 64.dp)) { Text(stringResource(R.string.stop_alarm)) }
}

@Composable
private fun Check(method: StopMethod, data: AlarmData, onProof: (Proof) -> Unit) {
    val context = LocalContext.current
    val main = remember { context.mainExecutor }
    var progress by remember { mutableStateOf(0f) }
    var hint by remember { mutableStateOf<Int?>(null) }
    fun saw(s: Sighting, proof: Proof) = main.execute { progress = s.progress; if (s.done) onProof(proof) }
    val reader = remember(method) {
        val problem = { main.execute { hint = R.string.recognition_problem } }
        when (method) {
            is StopMethod.Code -> {
                val wanted = data.codes.first { it.name.equals(method.name, true) }
                CodeReader(careful = false) { v -> main.execute { if (v == wanted.value) onProof(Proof.Scanned(wanted.name)) else hint = R.string.wrong_code } }
            }
            is StopMethod.Thing -> ObjectReader(context, method.category, { saw(it, Proof.Seen(method.category)) }, problem)
            is StopMethod.Items -> ItemReader(method.names.associateWith { n -> data.items.first { it.name.equals(n, true) }.words }, { saw(it, Proof.SeenItems(it.found)) }, problem)
            else -> error("No camera needed")
        }
    }
    Text(stringResource(R.string.show_to_stop, target(method)))
    CameraView(reader, Modifier.fillMaxWidth().height(340.dp))
    if (method !is StopMethod.Code) LinearProgressIndicator({ progress }, Modifier.fillMaxWidth())
    hint?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}

/** This takes real effort on purpose. */
@Composable
private fun Reason(words: Int, onDone: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val result = remember(text) { WrittenReason.validate(text, Locale.getDefault(), words) }
    Text(stringResource(R.string.reason_text, words, words + WrittenReason.EXTRA_WORDS), textAlign = TextAlign.Center)
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 6, label = { Text(stringResource(R.string.your_reason)) })
    Hint(pluralStringResource(R.plurals.words, result.wordCount, result.wordCount))
    if (!result.isValid && result.wordCount >= words) Text(stringResource(R.string.reason_problem), color = MaterialTheme.colorScheme.error)
    Button(onDone, Modifier.fillMaxWidth(), enabled = result.isValid) { Text(stringResource(R.string.use_reason)) }
}
