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
import com.collintfr.orgzly.*
import com.collintfr.reorgz.core.*
import com.collintfr.reorgz.data.*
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
        val result = find(bytes, plane.rowStride, frame.width, frame.height) ?: return
        // A blurry barcode can read wrong, so a new code must read the same three times.
        count = if (result.first == last) count + 1 else 1
        last = result.first
        if (!careful || result.second || count >= 3) onCode(result.first)
    }

    /** Looks in the middle square of a gray picture: as it is, turned by a quarter, and with dark and light swapped. */
    internal fun find(gray: ByteArray, rowStride: Int, width: Int, height: Int): Pair<String, Boolean>? {
        val side = (minOf(width, height) * GUIDE_SHARE).roundToInt()
        val left = (width - side) / 2
        val top = (height - side) / 2
        val source = PlanarYUVLuminanceSource(gray, rowStride, height, left, top, side, side, false)
        // ZXing can't turn this kind of picture itself.
        val turned = ByteArray(side * side)
        for (y in 0 until side) for (x in 0 until side) turned[(side - 1 - x) * side + y] = gray[(top + y) * rowStride + left + x]
        return decode(source) ?: decode(PlanarYUVLuminanceSource(turned, side, side, 0, 0, side, side, false)) ?: decode(source.invert())
    }

    private fun decode(source: LuminanceSource): Pair<String, Boolean>? = try {
        reader.reset()
        reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).let { it.text to (it.barcodeFormat in SELF_CHECKING) }
        // A strange picture must not stop the app, and the next one comes soon.
    } catch (_: Exception) { null }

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

/** Looks for things in each picture, until one of them can't be read. */
abstract class SightReader(private val onSight: (Sighting) -> Unit, private val onProblem: () -> Unit) : FrameReader {
    private var failed = false

    /** Returns null if the frame holds no picture. */
    protected abstract fun look(frame: ImageProxy): Sighting?

    override fun analyze(image: ImageProxy): Unit = image.use { frame ->
        if (failed) return
        try { look(frame)?.let(onSight) } catch (_: Exception) { failed = true; onProblem() }
    }
}

/** Finds a common object, such as a toothbrush. */
class ObjectReader(private val context: Context, private val category: String, onSight: (Sighting) -> Unit, onProblem: () -> Unit) : SightReader(onSight, onProblem) {
    private var detector: ObjectDetector? = null
    private val confirmation = Confirmation.ofThing()

    override fun look(frame: ImageProxy): Sighting? {
        val engine = detector ?: ObjectDetector.createFromOptions(
            context,
            ObjectDetector.ObjectDetectorOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("efficientdet-lite0.tflite").setDelegate(Delegate.CPU).build())
                .setRunningMode(RunningMode.IMAGE).setCategoryAllowlist(listOf(category)).setScoreThreshold(leastConfidence()).build(),
        ).also { detector = it }
        val picture = frame.upright()
        val input = BitmapImageBuilder(picture).build()
        val best = engine.detect(input).detections().mapNotNull { d -> d.categories().filter { it.categoryName() == category }.maxOfOrNull { it.score() }?.let { d to it } }.maxByOrNull { it.second }
        val box = best?.first?.boundingBox()?.let { RectF(it.left / picture.width, it.top / picture.height, it.right / picture.width, it.bottom / picture.height) }
        val done = confirmation.observe(best?.second, frame.millis)
        input.close()
        picture.recycle()
        return Sighting(box, confirmation.progress(), if (done) setOf(category) else emptySet(), done)
    }

    override fun close() { detector?.close(); detector = null }
}

private class Words : AutoCloseable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    fun read(image: InputImage) = Tasks.await(recognizer.process(image)).textBlocks.flatMap { it.lines }
    override fun close() = recognizer.close()
}

/** Finds the user's own items by the words on their labels, in any order. */
class ItemReader(private val items: Map<String, List<String>>, onSight: (Sighting) -> Unit, onProblem: () -> Unit) : SightReader(onSight, onProblem) {
    private var words: Words? = null
    private val confirmations = items.mapValues { Confirmation.ofLabel() }
    private val found = mutableSetOf<String>()

    @OptIn(ExperimentalGetImage::class)
    override fun look(frame: ImageProxy): Sighting? {
        val media = frame.image ?: return null
        val rotation = frame.imageInfo.rotationDegrees
        val lines = (words ?: Words().also { words = it }).read(InputImage.fromMediaImage(media, rotation))
        val seen = labelWords(lines.map { it.text })
        val (width, height) = if (rotation % 180 == 0) frame.width to frame.height else frame.height to frame.width
        var box: RectF? = null
        var best = 0f
        items.filterKeys { it !in found }.forEach { (name, keywords) ->
            val verdict = checkLabel(keywords, seen)
            if (box == null && verdict.matched.isNotEmpty()) {
                val hits = lines.filter { l -> labelWords(listOf(l.text)).any { t -> verdict.matched.any { labelMatches(it, listOf(t)) } } }.mapNotNull { it.boundingBox }
                if (hits.isNotEmpty()) box = RectF(hits.minOf { it.left } / width.toFloat(), hits.minOf { it.top } / height.toFloat(), hits.maxOf { it.right } / width.toFloat(), hits.maxOf { it.bottom } / height.toFloat())
            }
            val confirmation = confirmations.getValue(name)
            if (confirmation.observe(if (verdict.verified) 1f else null, frame.millis)) found += name else best = maxOf(best, confirmation.progress())
        }
        return Sighting(box, (found.size + best) / items.size.coerceAtLeast(1), found.toSet(), found.size == items.size)
    }

    override fun close() { words?.close(); words = null }
}

/** Learns an item: reads the words on its label for five seconds while the user turns it. */
class LabelLearner(private val onProgress: (Float) -> Unit, private val onDone: (List<String>?) -> Unit) : FrameReader {
    private var words: Words? = null
    private var started = 0L
    private val slices = HashMap<Int, List<String>>()
    @Volatile private var wanted = false

    fun begin() { wanted = true }

    override fun analyze(image: ImageProxy): Unit = image.use { frame ->
        if (!wanted) { started = 0; return }
        if (started == 0L) { started = frame.millis; slices.clear() }
        val passed = frame.millis - started
        if (passed >= LENGTH) {
            wanted = false
            onDone(itemWords(slices.values.toList()))
            return
        }
        onProgress(passed / LENGTH.toFloat())
        runCatching {
            val picture = frame.upright()
            // Read only the guide square, so other text in the room never becomes part of the item.
            val side = (minOf(picture.width, picture.height) * GUIDE_SHARE).roundToInt()
            val crop = Bitmap.createBitmap(picture, (picture.width - side) / 2, (picture.height - side) / 2, side, side)
            val seen = labelWords((words ?: Words().also { words = it }).read(InputImage.fromBitmap(crop, 0)).map { it.text })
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
