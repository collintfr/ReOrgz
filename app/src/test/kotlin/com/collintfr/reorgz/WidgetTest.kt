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
import kotlinx.coroutines.runBlocking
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
        System.getProperty("screenshots").orEmpty().ifEmpty { null }?.let { folder ->
            val image = Bitmap.createBitmap(side(width), side(height), Bitmap.Config.ARGB_8888)
            frame.draw(Canvas(image))
            File(folder, "widget-$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return texts(view)
    }

    @Test
    fun `widgets show your tasks at any size`() {
        File(temp.root, "home.org").writeText("* TODO Pay rent :alarm:\nDEADLINE: ${stamp(today.minusDays(1))}\n* TODO Water plants\nSCHEDULED: ${stamp(today, " 08:00")}\n* TODO See Ana\nSCHEDULED: ${stamp(today.plusDays(1))}\n* DONE Mow lawn\nSCHEDULED: ${stamp(today)}\n")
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
    }
}
