package com.zotspeed

import com.zotspeed.data.BookEntry
import com.zotspeed.widget.WidgetLibrary
import com.zotspeed.widget.WidgetLibrary.Book
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetOrderTest {
    private fun book(key: String, downloaded: Boolean, progress: Float = -1f, opened: Long = 0L) = Book(
        BookEntry(key = key, parentKey = null, title = key, authors = "", year = "", filename = "", md5 = null),
        bookId = "user_1_$key", downloaded = downloaded, progress = progress, lastOpened = opened,
    )

    @Test
    fun currentFirstThenRecentThenDownloadedThenTheRest() {
        // Input is in the app's sort order (A..H).
        val books = listOf(
            book("A", downloaded = false),
            book("B", downloaded = true),                      // downloaded, never opened
            book("C", downloaded = true, opened = 1_000),      // opened long ago
            book("D", downloaded = false),
            book("E", downloaded = true, progress = 0.3f),     // opened before open times existed
            book("F", downloaded = true, opened = 5_000),      // opened recently
            book("G", downloaded = true, opened = 2_000),      // the current book (older timestamp)
            book("H", downloaded = true),
        )
        assertEquals(
            listOf("G", "F", "C", "E", "B", "H", "A", "D"),
            WidgetLibrary.order(books, currentBookId = "user_1_G").map { it.entry.key },
        )
    }

    @Test
    fun currentBookFirstEvenWithoutATimestamp() {
        val books = listOf(book("A", downloaded = true, opened = 9_000), book("B", downloaded = true, progress = 0.5f))
        assertEquals(listOf("B", "A"), WidgetLibrary.order(books, currentBookId = "user_1_B").map { it.entry.key })
    }
}
