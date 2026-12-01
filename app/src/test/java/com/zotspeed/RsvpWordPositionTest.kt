package com.zotspeed

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.zotspeed.data.Position
import com.zotspeed.data.Prefs
import com.zotspeed.data.ReadMode
import com.zotspeed.data.ThemeMode
import com.zotspeed.data.ZoteroClient
import com.zotspeed.ui.AppViewModel
import com.zotspeed.ui.ReaderScreen
import com.zotspeed.ui.theme.ZotSpeedTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** In one-word mode the word must not move when playback starts or stops. Needs SAMPLE_EPUB. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w340dp-h380dp-xxhdpi")
class RsvpWordPositionTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle() = repeat(6) { Thread.sleep(30); rule.mainClock.advanceTimeBy(50); rule.waitForIdle() }

    private fun capture(name: String) {
        val dir = System.getenv("SCREENSHOT_DIR") ?: return
        @Suppress("UNCHECKED_CAST")
        val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
            c.getDeclaredField("mViews").apply { isAccessible = true }.get(c.getMethod("getInstance").invoke(null)) as List<View>
        }
        val v = views.first()
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(bmp)) }
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun wordStaysInPlace() {
        val sample = System.getenv("SAMPLE_EPUB")?.let(::File)
        assumeTrue(sample != null && sample.exists())
        ZoteroClient.testBaseUrl = "http://127.0.0.1:9"
        File(app.filesDir, "books").mkdirs()
        sample!!.copyTo(File(app.filesDir, "books/test.epub"), overwrite = true)
        Prefs(app).apiKey = "dummy"
        val vm = AppViewModel(app)
        vm.updateSettings { it.copy(theme = ThemeMode.BLACK, wpm = 300) }
        vm.setMode(ReadMode.RSVP)
        runBlocking { vm.openBook("test", "The War of the Worlds") }
        vm.setPosition(Position(3, 0))
        rule.mainClock.autoAdvance = false
        rule.setContent { ZotSpeedTheme(ThemeMode.BLACK) { ReaderScreen(vm) } }
        settle()

        // Paused: top bar, sentence and controls are visible.
        rule.onNodeWithContentDescription("Play").assertExists()
        val paused = rule.onNodeWithTag("rsvpWord").getBoundsInRoot()
        capture("09_rsvp_paused")

        // Playing: bar and controls disappear, words advance — the word box must not move.
        rule.onNodeWithContentDescription("Play").performClick()
        settle()
        rule.mainClock.advanceTimeBy(1500)
        settle()
        assertEquals(0, rule.onAllNodesWithContentDescriptionCount("Play"))
        val playing = rule.onNodeWithTag("rsvpWord").getBoundsInRoot()
        capture("09_rsvp_playing")
        assertNotEquals("words advanced", Position(3, 0), vm.position.value)
        assertEquals("word moved when playback started", paused, playing)

        // Pausing again (tap) keeps it in place too.
        rule.onNodeWithTag("rsvpWord").performClick()
        settle()
        assertEquals(paused, rule.onNodeWithTag("rsvpWord").getBoundsInRoot())
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithContentDescriptionCount(d: String) =
        onAllNodes(androidx.compose.ui.test.hasContentDescription(d)).fetchSemanticsNodes().size
}
