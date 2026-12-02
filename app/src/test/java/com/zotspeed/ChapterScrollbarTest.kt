package com.zotspeed

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeUp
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
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/** The chapter scrollbar in scroll mode shows and controls the position in the chapter. Needs SAMPLE_EPUB. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w340dp-h380dp-xxhdpi")
class ChapterScrollbarTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle() = repeat(10) { Thread.sleep(30); rule.mainClock.advanceTimeBy(80); rule.waitForIdle() }

    private fun progress(): Float = rule.onNodeWithTag("chapterScrollbar").fetchSemanticsNode()
        .config[SemanticsProperties.ProgressBarRangeInfo].current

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
    fun showsAndControlsChapterProgress() {
        val sample = System.getenv("SAMPLE_EPUB")?.let(::File)
        assumeTrue(sample != null && sample.exists())
        ZoteroClient.testBaseUrl = "http://127.0.0.1:9"
        File(app.filesDir, "books").mkdirs()
        sample!!.copyTo(File(app.filesDir, "books/test.epub"), overwrite = true)
        Prefs(app).apiKey = "dummy"
        val vm = AppViewModel(app)
        vm.updateSettings { it.copy(theme = ThemeMode.BLACK, textFontSp = 18) }
        vm.setMode(ReadMode.SCROLL)
        runBlocking { vm.openBook("test", "The War of the Worlds") }
        vm.setPosition(Position(3, 0))
        rule.setContent { ZotSpeedTheme(ThemeMode.BLACK) { ReaderScreen(vm) } }
        settle()
        val chapterLength = vm.reader.value.book!!.chapters[3].length

        assertEquals("starts at the top", 0f, progress())

        repeat(3) {
            rule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
            settle()
        }
        val afterSwipes = progress()
        assertTrue("scrolling moves the bar: $afterSwipes", afterSwipes in 0.02f..0.9f)

        // Tap the middle of the track: jump to about half-way through the chapter.
        rule.onNodeWithTag("chapterScrollbar").performTouchInput { click(Offset(centerX, height * 0.5f)) }
        settle()
        val mid = progress()
        assertTrue("tap jumps to the middle: $mid", abs(mid - 0.5f) < 0.06f)
        val posFraction = vm.position.value.offset.toFloat() / chapterLength
        assertTrue("reading position follows: $posFraction", abs(posFraction - 0.5f) < 0.15f)
        capture("12_scrollbar_mid")

        // Drag the thumb to the bottom: end of the chapter.
        rule.onNodeWithTag("chapterScrollbar").performTouchInput {
            swipe(Offset(centerX, height * 0.5f), Offset(centerX, height - 1f), durationMillis = 300)
        }
        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        assertEquals("dragged to the end", 1f, progress())
        capture("12_scrollbar_end")

        // Back to the top with a tap there.
        rule.onNodeWithTag("chapterScrollbar").performTouchInput { click(Offset(centerX, 1f)) }
        settle()
        assertEquals(0f, progress())
    }
}
