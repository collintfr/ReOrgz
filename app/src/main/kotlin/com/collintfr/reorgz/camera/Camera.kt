// Adapted from QRAlarm (GPLv3), https://github.com/sweakpl/qralarm-android, and its fork by collintfr.
package com.collintfr.reorgz.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.collintfr.reorgz.core.recognition.LabelText
import com.collintfr.reorgz.core.recognition.ObjectConfirmation
import com.google.android.gms.tasks.Tasks
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.objectdetector.ObjectDetector
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import kotlin.math.roundToInt

/** The middle square that the user points at an item or code, as a share of the shorter side. */
const val GUIDE_SHARE = 0.7f

/** Looks at camera frames on one background thread. That thread also closes it. */
interface FrameReader : ImageAnalysis.Analyzer, AutoCloseable

class CodeReader(private val careful: Boolean, private val onCode: (String) -> Unit) : FrameReader {
    private val reader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to BarcodeFormat.entries, DecodeHintType.TRY_HARDER to true)) }
    private var last = ""
    private var count = 0

    override fun analyze(image: ImageProxy) = image.use { frame ->
        val plane = frame.planes.firstOrNull() ?: return
        val bytes = plane.buffer.let { b -> b.rewind(); ByteArray(b.remaining()).also { b.get(it) } }
        val side = (minOf(frame.width, frame.height) * GUIDE_SHARE).roundToInt()
        val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, frame.height, (frame.width - side) / 2, (frame.height - side) / 2, side, side, false)
        val result = decode(source) ?: decode(source.rotateCounterClockwise()) ?: decode(source.invert()) ?: return
        // A blurry barcode can read wrong, so a new code must read the same three times.
        count = if (result.first == last) count + 1 else 1
        last = result.first
        if (!careful || result.second || count >= 3) onCode(result.first)
    }

    private fun decode(source: LuminanceSource): Pair<String, Boolean>? = try {
        reader.reset()
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).let { it.text to (it.barcodeFormat in SELF_CHECKING) }
    } catch (_: ReaderException) { null } catch (_: UnsupportedOperationException) { null }

    override fun close() = Unit

    private companion object {
        val SELF_CHECKING = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX, BarcodeFormat.PDF_417, BarcodeFormat.MAXICODE)
    }
}

/** [box] uses shares of the upright image, from 0 to 1. */
data class Sighting(val box: RectF?, val progress: Float, val found: Set<String>, val done: Boolean)

private fun ImageProxy.upright(): Bitmap {
    val source = toBitmap()
    val rotation = imageInfo.rotationDegrees
    if (rotation == 0) return source
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(rotation.toFloat()) }, true).also { source.recycle() }
}

private val ImageProxy.millis get() = imageInfo.timestamp / 1_000_000

/** Finds a common object, such as a toothbrush. */
class ObjectReader(private val context: Context, private val category: String, private val onSight: (Sighting) -> Unit, private val onProblem: () -> Unit) : FrameReader {
    private var detector: ObjectDetector? = null
    private val confirmation = ObjectConfirmation()
    private var failed = false

    override fun analyze(image: ImageProxy) = image.use { frame ->
        if (failed) return
        try {
            val engine = detector ?: ObjectDetector.createFromOptions(
                context,
                ObjectDetector.ObjectDetectorOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet-lite0.tflite").setDelegate(Delegate.CPU).build())
                    .setRunningMode(RunningMode.IMAGE).setCategoryAllowlist(listOf(category)).setScoreThreshold(ObjectConfirmation.MIN_CONFIDENCE).build(),
            ).also { detector = it }
            val picture = frame.upright()
            val input = BitmapImageBuilder(picture).build()
            val best = engine.detect(input).detections().mapNotNull { d -> d.categories().filter { it.categoryName() == category }.maxOfOrNull { it.score() }?.let { d to it } }.maxByOrNull { it.second }
            val box = best?.first?.boundingBox()?.let { RectF(it.left / picture.width, it.top / picture.height, it.right / picture.width, it.bottom / picture.height) }
            val done = confirmation.observe(best?.second, frame.millis)
            input.close()
            picture.recycle()
            onSight(Sighting(box, confirmation.progress, if (done) setOf(category) else emptySet(), done))
        } catch (_: Exception) {
            failed = true
            onProblem()
        }
    }

    override fun close() { detector?.close(); detector = null }
}

private class Words : AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    fun read(image: InputImage) = Tasks.await(recognizer.process(image)).textBlocks.flatMap { it.lines }
    override fun close() = recognizer.close()
}

/** Finds the user's own items by the words on their labels, in any order. */
class ItemReader(private val items: Map<String, List<String>>, private val onSight: (Sighting) -> Unit, private val onProblem: () -> Unit) : FrameReader {
    private var words: Words? = null
    private val confirmations = items.mapValues { ObjectConfirmation(ObjectConfirmation.LABEL_TEXT_POLICY) }
    private val found = mutableSetOf<String>()
    private var failed = false

    @OptIn(ExperimentalGetImage::class)
    override fun analyze(image: ImageProxy) = image.use { frame ->
        if (failed) return
        try {
            val media = frame.image ?: return
            val rotation = frame.imageInfo.rotationDegrees
            val lines = (words ?: Words().also { words = it }).read(InputImage.fromMediaImage(media, rotation))
            val seen = LabelText.tokens(lines.map { it.text })
            val (width, height) = if (rotation % 180 == 0) frame.width to frame.height else frame.height to frame.width
            var box: RectF? = null
            var best = 0f
            items.filterKeys { it !in found }.forEach { (name, keywords) ->
                val verdict = LabelText.verify(keywords, seen)
                if (box == null && verdict.matched.isNotEmpty()) {
                    val hits = lines.filter { l -> LabelText.tokens(listOf(l.text)).any { t -> verdict.matched.any { LabelText.matches(it, setOf(t)) } } }.mapNotNull { it.boundingBox }
                    if (hits.isNotEmpty()) box = RectF(hits.minOf { it.left } / width.toFloat(), hits.minOf { it.top } / height.toFloat(), hits.maxOf { it.right } / width.toFloat(), hits.maxOf { it.bottom } / height.toFloat())
                }
                val confirmation = confirmations.getValue(name)
                if (confirmation.observe(if (verdict.verified) 1f else null, frame.millis)) found += name else best = maxOf(best, confirmation.progress)
            }
            onSight(Sighting(box, (found.size + best) / items.size.coerceAtLeast(1), found.toSet(), found.size == items.size))
        } catch (_: Exception) {
            failed = true
            onProblem()
        }
    }

    override fun close() { words?.close(); words = null }
}

/** Learns an item: reads the words on its label for five seconds while the user turns it. */
class LabelLearner(private val onProgress: (Float) -> Unit, private val onDone: (List<String>?) -> Unit) : FrameReader {
    private var words: Words? = null
    private var started = 0L
    private val slices = HashMap<Int, Set<String>>()
    @Volatile private var wanted = false

    fun begin() { wanted = true }

    override fun analyze(image: ImageProxy): Unit = image.use { frame ->
        if (!wanted) { started = 0; return }
        if (started == 0L) { started = frame.millis; slices.clear() }
        val passed = frame.millis - started
        if (passed >= LENGTH) {
            wanted = false
            val keywords = LabelText.selectKeywords(slices.values.toList())
            onDone(keywords.takeIf { LabelText.isUsable(it) })
            return
        }
        onProgress(passed / LENGTH.toFloat())
        runCatching {
            val picture = frame.upright()
            // Read only the guide square, so other text in the room never becomes part of the item.
            val side = (minOf(picture.width, picture.height) * GUIDE_SHARE).roundToInt()
            val crop = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
            val seen = LabelText.tokens((words ?: Words().also { words = it }).read(InputImage.fromBitmap(crop, 0)).map { it.text })
            val slice = (passed * SLICES / LENGTH).toInt()
            if (seen.size > (slices[slice]?.size ?: 0)) slices[slice] = seen
            crop.recycle(); if (crop !== picture) picture.recycle()
        }
        Unit
    }

    override fun close() { words?.close(); words = null }

    private companion object {
        const val LENGTH = 5_000L
        const val SLICES = 8
    }
}
