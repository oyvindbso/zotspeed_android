package com.zotspeed

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import com.zotspeed.data.Position
import com.zotspeed.data.Prefs
import com.zotspeed.data.ReadMode
import com.zotspeed.data.ThemeMode
import com.zotspeed.data.ZoteroClient
import com.zotspeed.ui.AppViewModel
import com.zotspeed.ui.MAX_TEXT_SP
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

/** Pinch changes the text size; one-finger swipes still scroll. Needs SAMPLE_EPUB. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w340dp-h380dp-xxhdpi")
class PinchZoomTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle() = repeat(15) { Thread.sleep(50); rule.mainClock.advanceTimeBy(100); rule.waitForIdle() }

    private fun open(mode: ReadMode): AppViewModel {
        val sample = System.getenv("SAMPLE_EPUB")?.let(::File)
        assumeTrue(sample != null && sample.exists())
        ZoteroClient.testBaseUrl = "http://127.0.0.1:9"
        File(app.filesDir, "books").mkdirs()
        sample!!.copyTo(File(app.filesDir, "books/test.epub"), overwrite = true)
        Prefs(app).apiKey = "dummy"
        val vm = AppViewModel(app)
        vm.updateSettings { it.copy(textFontSp = 18, theme = ThemeMode.BLACK) }
        vm.setMode(mode)
        runBlocking { vm.openBook("test", "The War of the Worlds") }
        vm.setPosition(Position(3, 0))
        rule.setContent { ZotSpeedTheme(ThemeMode.BLACK) { ReaderScreen(vm) } }
        settle()
        return vm
    }

    private fun pinch(out: Boolean) = rule.onRoot().performTouchInput {
        val c = center
        val near = 40f
        val far = 260f
        val (from, to) = if (out) near to far else far to near
        pinch(
            Offset(c.x - from, c.y), Offset(c.x - to, c.y),
            Offset(c.x + from, c.y), Offset(c.x + to, c.y),
            durationMillis = 400,
        )
    }

    @Test
    fun pinchResizesTextInScrollMode() {
        val vm = open(ReadMode.SCROLL)
        pinch(out = true)
        settle()
        val bigger = vm.settings.value.textFontSp
        assertTrue("pinch out enlarges text (got $bigger)", bigger > 30)
        assertTrue(bigger <= MAX_TEXT_SP)

        // Large text, as on the cover screen.
        vm.updateSettings { it.copy(textFontSp = 40) }
        settle()
        System.getenv("SCREENSHOT_DIR")?.let { dir ->
            val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
                @Suppress("UNCHECKED_CAST")
                (c.getDeclaredField("mViews").apply { isAccessible = true }.get(c.getMethod("getInstance").invoke(null)) as List<View>)
            }
            val v = views.first()
            val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { v.draw(Canvas(bmp)) }
            File(dir).mkdirs()
            File(dir, "08_scroll_text40.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }

        pinch(out = false)
        settle()
        assertTrue("pinch in shrinks text", vm.settings.value.textFontSp < 40)

        // A one-finger swipe scrolls and leaves the size alone.
        val size = vm.settings.value.textFontSp
        val before = vm.position.value
        fun scrollValue() = rule.onNode(hasScrollAction()).fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange].value()
        val scrollBefore = scrollValue()
        // Position is tracked per paragraph, and the first paragraph is long: swipe a few times.
        repeat(6) {
            rule.onNode(hasScrollAction()).performTouchInput { swipeUp() }
            settle()
        }
        assertTrue("one-finger swipe scrolls the text", scrollValue() > scrollBefore)
        assertEquals(size, vm.settings.value.textFontSp)
        assertTrue("swipe scrolled: $before -> ${vm.position.value}", vm.position.value.offset > before.offset)
    }

    @Test
    fun pinchResizesTextInPageMode() {
        val vm = open(ReadMode.PAGED)
        pinch(out = true)
        settle()
        assertTrue("pinch out enlarges text in page mode", vm.settings.value.textFontSp > 30)
    }
}
