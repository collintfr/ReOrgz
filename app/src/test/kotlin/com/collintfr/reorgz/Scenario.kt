package com.collintfr.reorgz

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.collintfr.reorgz.data.AppSettings
import com.collintfr.reorgz.data.Box
import com.collintfr.reorgz.data.PlainFolder
import androidx.core.net.toUri
import com.collintfr.reorgz.ui.ReOrgz
import com.collintfr.reorgz.ui.Ui
import com.collintfr.reorgz.ui.rememberUi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** Runs the whole app on a pretend phone. Each test follows one thing that a person does. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
abstract class Scenario {
    @get:Rule val temp = TemporaryFolder()
    @get:Rule val screen = createComposeRule()
    lateinit var ui: Ui
    val context: Context = ApplicationProvider.getApplicationContext()
    val graph get() = context.app.graph
    val today: LocalDate = LocalDate.now()

    @Before
    fun prepare() {
        graph.settings.update { AppSettings(folder = temp.root.path, ready = true, phoneColors = false) }
    }

    @After fun close() { graph.syncData.update { com.collintfr.reorgz.sync.SyncData() } }

    fun stamp(day: LocalDate, rest: String = "") = "<$day ${day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)}$rest>"
    fun file(name: String = "home.org") = File(temp.root, name).takeIf { it.exists() }?.readText().orEmpty()

    fun file(name: String, text: String) = File(temp.root, name).writeText(text)

    fun open(vararg files: Pair<String, String>, wrap: @Composable (@Composable () -> Unit) -> Unit = { it() }) {
        files.forEach { (name, text) -> File(temp.root, name).writeText(text) }
        runBlocking { graph.notes.reload() }
        screen.setContent { wrap { ui = rememberUi(graph); ReOrgz(graph, ui = ui) } }
        screen.waitForIdle()
    }

    fun until(about: String, check: () -> Boolean) = try { screen.waitUntil(10_000) { check() } } catch (e: Throwable) {
        throw AssertionError("$about. Files: ${temp.root.listFiles().orEmpty().filter { it.isFile }.associate { it.name to it.readText() }}", e)
    }

    private fun SemanticsNodeInteraction.tap() { runCatching { performScrollTo() }; performClick(); screen.waitForIdle() }
    fun sees(text: String) = screen.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    fun see(text: String) = until("Can't see \"$text\"") { sees(text) }
    /** Scrolls the first long list on the screen until [text] shows. */
    fun scrollTo(text: String) { runCatching { screen.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text, substring = true)) }; screen.waitForIdle() }
    fun tap(text: String, last: Boolean = false) { until("Can't find \"$text\"") { screen.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }; screen.onAllNodesWithText(text).let { if (last) it.onLast() else it.onFirst() }.tap() }
    fun tapIcon(name: String) { until("Can't find the button \"$name\"") { screen.onAllNodesWithContentDescription(name).fetchSemanticsNodes().isNotEmpty() }; screen.onAllNodesWithContentDescription(name).onFirst().tap() }
    fun type(label: String, text: String) { until("Can't find the field \"$label\"") { screen.onAllNodes(hasSetTextAction() and hasText(label)).fetchSemanticsNodes().isNotEmpty() }; screen.onAllNodes(hasSetTextAction() and hasText(label)).onFirst().performTextInput(text); screen.waitForIdle() }
    fun retype(old: String, text: String) { screen.onAllNodes(hasSetTextAction() and hasText(old, substring = true)).onFirst().performTextReplacement(text); screen.waitForIdle() }

    /** Saves a picture when the "screenshots" setting names a folder. */
    fun picture(name: String, sheet: Boolean = false) {
        val folder = System.getProperty("screenshots").orEmpty().ifEmpty { return }
        screen.waitForIdle()
        // A sheet has its own window, so draw that window's view.
        val nodes = screen.onAllNodes(isRoot()).fetchSemanticsNodes()
        val views = nodes.map { (it.root as ViewRootForTest).view }
        val view = if (sheet) views.last { it.rootView !== views.first().rootView } else views.first()
        val image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        screen.runOnIdle { view.draw(android.graphics.Canvas(image)) }
        File(folder).mkdirs()
        File(folder, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    companion object {
        /** Runs before the app starts, because the app opens its secrets at once. */
        @BeforeClass @JvmStatic
        fun useSimpleBox() {
            ReOrgzApp.openFolder = { _, address -> address.ifEmpty { null }?.let { PlainFolder(File(it.toUri().path ?: it)) } }
            ReOrgzApp.box = object : Box {
                override fun lock(data: ByteArray) = data
                override fun unlock(data: ByteArray) = data
            }
        }
    }
}
