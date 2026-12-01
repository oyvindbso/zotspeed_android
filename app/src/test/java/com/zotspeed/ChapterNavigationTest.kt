package com.zotspeed

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The chapter bar works in every reading mode. Needs SAMPLE_EPUB (The War of the Worlds). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w340dp-h380dp-xxhdpi")
class ChapterNavigationTest {
    @get:Rule val rule = createComposeRule()
    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle() = repeat(12) { Thread.sleep(40); rule.mainClock.advanceTimeBy(100); rule.waitForIdle() }

    private fun capture(name: String, dialog: Boolean = false) {
        val dir = System.getenv("SCREENSHOT_DIR") ?: return
        @Suppress("UNCHECKED_CAST")
        val views = Class.forName("android.view.WindowManagerGlobal").let { c ->
            c.getDeclaredField("mViews").apply { isAccessible = true }.get(c.getMethod("getInstance").invoke(null)) as List<View>
        }
        val v = if (dialog) views.last() else views.first()
        val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(Canvas(bmp)) }
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun open(mode: ReadMode): AppViewModel {
        val sample = System.getenv("SAMPLE_EPUB")?.let(::File)
        assumeTrue(sample != null && sample.exists())
        ZoteroClient.testBaseUrl = "http://127.0.0.1:9"
        File(app.filesDir, "books").mkdirs()
        sample!!.copyTo(File(app.filesDir, "books/test.epub"), overwrite = true)
        Prefs(app).apiKey = "dummy"
        val vm = AppViewModel(app)
        vm.updateSettings { it.copy(theme = ThemeMode.BLACK) }
        vm.setMode(mode)
        runBlocking { vm.openBook("test", "The War of the Worlds") }
        vm.setPosition(Position(3, 1500)) // "Chapter 1 - The Eve of the War"
        rule.setContent { ZotSpeedTheme(ThemeMode.BLACK) { ReaderScreen(vm) } }
        settle()
        return vm
    }

    private fun exercise(mode: ReadMode) {
        val vm = open(mode)
        rule.onNodeWithText("Chapter 1 - The Eve of the War").assertExists()

        rule.onNodeWithContentDescription("Next chapter").performClick()
        settle()
        assertEquals(Position(4, 0), vm.position.value)
        rule.onNodeWithText("Chapter 2 - The Falling Star").assertExists()

        rule.onNodeWithContentDescription("Previous chapter").performClick()
        settle()
        assertEquals(3, vm.position.value.chapter)

        // Tap the chapter name: the list opens; pick another chapter.
        rule.onNodeWithContentDescription("Choose chapter").performClick()
        settle()
        rule.onNode(isDialog()).assertExists()
        if (mode == ReadMode.RSVP) capture("10_chapter_list", dialog = true)
        rule.onNodeWithText("Chapter 5 - The Heat Ray").performClick()
        settle()
        assertEquals(Position(7, 0), vm.position.value)
        if (mode == ReadMode.SCROLL) capture("10_chapter_bar_scroll")
    }

    @Test fun oneWordMode() = exercise(ReadMode.RSVP)
    @Test fun pageMode() = exercise(ReadMode.PAGED)
    @Test fun scrollMode() = exercise(ReadMode.SCROLL)

    @Test
    fun pageFooterOpensListEvenWithControlsHidden() {
        val vm = open(ReadMode.PAGED)
        // Hide the controls by tapping the middle of the page.
        rule.onRoot().performTouchInput { click(center) }
        settle()
        rule.onNodeWithContentDescription("Choose chapter").assertDoesNotExist()
        rule.onNodeWithText("Ch 4/32 ▾").performClick()
        settle()
        rule.onNode(isDialog()).assertExists()
        rule.onNodeWithText("Chapter 3 - On Horsell Common").performClick()
        settle()
        assertEquals(Position(5, 0), vm.position.value)
    }
}
