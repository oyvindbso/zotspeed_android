package com.zotspeed.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.scale
import com.zotspeed.data.CoverRepository
import com.zotspeed.data.LibraryRepository
import com.zotspeed.data.Prefs

/** Cover thumbnails for widgets: the real cover when available, else a generated one like in the app. */
class WidgetCovers(private val context: Context) {
    private val covers = CoverRepository(context, LibraryRepository(context))
    private val online = Prefs(context).onlineCovers

    suspend fun bitmap(book: WidgetLibrary.Book, width: Int, height: Int): Bitmap {
        val img = runCatching { covers.cover(book.bookId, book.entry, online) }.getOrNull()
        if (img != null) {
            val src = img.asAndroidBitmap()
            // Scale to fill (the ImageView crops the rest); small bitmaps keep widget updates light.
            val s = maxOf(width.toFloat() / src.width, height.toFloat() / src.height)
            return src.scale((src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1))
        }
        return placeholder(book.entry.title, book.entry.authors, width, height)
    }

    companion object {
        /** A coloured cover with the title, using the same colour-from-title rule as the app. */
        fun placeholder(title: String, authors: String, width: Int, height: Int): Bitmap {
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val hue = ((title.hashCode() and 0x7fffffff) % 360).toFloat()
            canvas.drawColor(ColorUtils.HSLToColor(floatArrayOf(hue, 0.35f, 0.32f)))
            val pad = width * 0.08f
            val textWidth = (width - 2 * pad).toInt().coerceAtLeast(1)
            val titlePaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                textSize = width / 8.5f
            }
            val titleLayout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setMaxLines(5).setEllipsize(TextUtils.TruncateAt.END)
                .build()
            val authorPaint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(205, 255, 255, 255)
                textSize = width / 11f
            }
            val authorLayout = authors.takeIf { it.isNotEmpty() }?.let {
                StaticLayout.Builder.obtain(it, 0, it.length, authorPaint, textWidth)
                    .setAlignment(Layout.Alignment.ALIGN_CENTER)
                    .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END)
                    .build()
            }
            val gap = if (authorLayout != null) width / 14f else 0f
            val total = titleLayout.height + gap + (authorLayout?.height ?: 0)
            var y = (height - total) / 2f
            canvas.save(); canvas.translate(pad, y); titleLayout.draw(canvas); canvas.restore()
            y += titleLayout.height + gap
            authorLayout?.let { canvas.save(); canvas.translate(pad, y); it.draw(canvas); canvas.restore() }
            return bmp
        }
    }
}
