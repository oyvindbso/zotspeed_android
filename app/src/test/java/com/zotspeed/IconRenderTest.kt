package com.zotspeed

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.content.ContextCompat
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Draws the launcher icon (large and launcher-sized) to $SCREENSHOT_DIR/icon_<name>.png. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "xxhdpi")
class IconRenderTest {
    @Test
    fun renderIcon() {
        val dir = System.getenv("SCREENSHOT_DIR")?.let(::File)
        assumeTrue(dir != null)
        val app = RuntimeEnvironment.getApplication()
        val name = System.getenv("ICON_NAME") ?: "icon"
        for (px in listOf(432, 144)) {
            val d = ContextCompat.getDrawable(app, R.mipmap.ic_launcher)!!
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, px, px)
            d.draw(Canvas(bmp))
            dir!!.mkdirs()
            File(dir, "${name}_$px.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
