package com.collintfr.reorgz

import android.appwidget.AppWidgetHostView
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ListView
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import com.collintfr.reorgz.widget.AgendaWidget
import com.collintfr.reorgz.widget.CalendarWidget
import com.collintfr.reorgz.widget.CaptureWidget
import kotlinx.coroutines.runBlocking
import com.collintfr.reorgz.core.AgendaView
import com.collintfr.reorgz.data.WidgetLook
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.File
import kotlin.test.assertTrue

/** Builds the widgets at several sizes, as the home screen does. */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class WidgetTest : Scenario() {
    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ListView -> (0 until (v.adapter?.count ?: 0)).flatMap { texts(v.adapter.getView(it, null, v)) }
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    /** Without this, each widget in a test gets a random number. */
    private fun number(n: Int) = Class.forName("androidx.glance.appwidget.AppWidgetId").constructors.first { it.parameterCount == 1 }.newInstance(n) as GlanceId

    /** The picture of the newest widget. */
    private var last: Bitmap? = null

    /** The part that differs from the corner is in the middle, to within 1% of the side. */
    private fun assertCentered(image: Bitmap, name: String) {
        val back = image.getPixel(image.width / 2, 1)
        val marks = (0 until image.height).flatMap { y -> (0 until image.width).filter { x -> image.getPixel(x, y) != back && image.getPixel(x, y) ushr 24 > 128 }.map { it to y } }
        val x = (marks.minOf { it.first } + marks.maxOf { it.first } + 1) / 2.0 - image.width / 2.0
        val y = (marks.minOf { it.second } + marks.maxOf { it.second } + 1) / 2.0 - image.height / 2.0
        assertTrue(kotlin.math.abs(x) <= image.width * 0.01 + 0.5 && kotlin.math.abs(y) <= image.height * 0.01 + 0.5, "$name is off by $x, $y")
    }

    private fun build(widget: GlanceAppWidget, width: Int, height: Int, name: String): List<String> {
        val views = runBlocking { widget.compose(context, id = number(5), size = DpSize(width.dp, height.dp)) }
        // Lists work only inside the view that a home screen uses.
        val frame = AppWidgetHostView(context)
        val view = views.apply(context, frame).also { frame.addView(it) }
        val scale = context.resources.displayMetrics.density
        fun side(dp: Int) = (dp * scale).toInt()
        frame.measure(View.MeasureSpec.makeMeasureSpec(side(width), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(side(height), View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, side(width), side(height))
        // A list gets its rows a moment later.
        shadowOf(Looper.getMainLooper()).idle()
        frame.measure(View.MeasureSpec.makeMeasureSpec(side(width), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(side(height), View.MeasureSpec.EXACTLY))
        frame.layout(0, 0, side(width), side(height))
        val image = Bitmap.createBitmap(side(width), side(height), Bitmap.Config.ARGB_8888)
        frame.draw(Canvas(image))
        last = image
        System.getProperty("screenshots").orEmpty().ifEmpty { null }?.let { folder ->
            File(folder, "widget-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return texts(view)
    }

    @Test
    fun `widgets show your tasks at any size`() {
        File(temp.root, "home.org").writeText("* TODO Pay rent :alarm:\nDEADLINE: ${stamp(today.minusDays(1))}\n* TODO Water plants\nSCHEDULED: ${stamp(today, " 08:00")}\n* TODO See Ana\nSCHEDULED: ${stamp(today.plusDays(1))}\n* TODO Renew passport\nDEADLINE: ${stamp(today.plusDays(12))}\n* DONE Mow lawn\nSCHEDULED: ${stamp(today)}\n")
        runBlocking { graph.notes.reload() }
        for ((w, h) in listOf(110 to 40, 160 to 160, 320 to 260, 400 to 600)) {
            val shown = build(AgendaWidget(), w, h, "agenda-${w}x$h")
            assertTrue("Pay rent" in shown && "Water plants" in shown, "$w x $h: $shown")
        }
        val small = build(CalendarWidget(), 180, 180, "calendar-small")
        assertTrue(today.dayOfMonth.toString() in small, small.toString())
        assertTrue(build(CalendarWidget(), 360, 420, "calendar-large").let { "Water plants" in it && "Mow lawn" !in it })
        assertTrue("Mow lawn" !in build(AgendaWidget(), 400, 600, "agenda-400x600"))
        graph.settings.update { it.copy(widgets = mapOf(5 to WidgetLook(showDone = true))) }
        assertTrue("Mow lawn" in build(CalendarWidget(), 360, 420, "calendar-done") && "Mow lawn" in build(AgendaWidget(), 400, 600, "agenda-done"))
        graph.settings.update { it.copy(widgets = mapOf(5 to WidgetLook(view = AgendaView.UPCOMING))) }
        assertTrue(build(AgendaWidget(), 400, 600, "agenda-upcoming").let { "See Ana" !in it && "Renew passport" in it && "Water plants" !in it })
        // Every icon sits in the middle of its drawing, and the small new-note widget holds its button in the middle.
        for (icon in listOf(R.drawable.ic_add, R.drawable.ic_alarm, R.drawable.ic_back, R.drawable.ic_done, R.drawable.ic_forward, R.drawable.ic_launcher_front, R.drawable.ic_mark, R.drawable.ic_mic, R.drawable.ic_open)) {
            val image = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888)
            context.getDrawable(icon)!!.apply { setBounds(0, 0, 480, 480) }.draw(Canvas(image))
            assertCentered(image, context.resources.getResourceEntryName(icon))
        }
        for ((w, h) in listOf(57 to 57, 72 to 90, 120 to 60)) {
            build(CaptureWidget(), w, h, "capture-${w}x$h")
            assertCentered(last!!, "capture $w x $h")
        }
        build(CaptureWidget(), 220, 60, "capture-wide")
    }
}
