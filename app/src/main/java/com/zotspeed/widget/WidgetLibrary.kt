package com.zotspeed.widget

import android.content.Context
import com.zotspeed.data.BookEntry
import com.zotspeed.data.LibraryRepository
import com.zotspeed.data.Prefs
import com.zotspeed.data.Sorting
import com.zotspeed.data.ZoteroLibrary
import com.zotspeed.ui.LibraryUi

/** What a library widget shows, read from the app's cached library (no network). */
object WidgetLibrary {

    class Snapshot(
        val library: ZoteroLibrary,
        val ui: LibraryUi,
        /** The tab this widget shows, or null when no tab is open in the app. */
        val tab: String?,
    ) {
        val loaded: Boolean get() = tab != null && ui.isLoaded(tab)
    }

    data class Book(
        val entry: BookEntry,
        val bookId: String,
        val downloaded: Boolean,
        val progress: Float,
        /** Last opened (ms), or 0 if not known. */
        val lastOpened: Long = 0L,
    )

    /**
     * Widget order: books you've opened, most recent first (the current book always first);
     * then downloaded books you haven't opened; then books that aren't downloaded. Within the
     * last two groups (and for older opens without a time) the app's sort order is kept.
     */
    fun order(books: List<Book>, currentBookId: String): List<Book> {
        fun group(b: Book) = when {
            b.bookId == currentBookId || b.lastOpened > 0 -> 0
            b.downloaded && b.progress > 0f -> 1 // opened before open times were recorded
            b.downloaded -> 2
            else -> 3
        }
        fun recency(b: Book) = if (b.bookId == currentBookId) Long.MAX_VALUE else b.lastOpened
        // sortedWith is stable, so the incoming (app) order breaks ties.
        return books.sortedWith(compareBy<Book> { group(it) }.thenByDescending { if (group(it) == 0) recency(it) else 0L })
    }

    fun currentLibrary(prefs: Prefs): ZoteroLibrary? {
        if (prefs.apiKey.isBlank() || prefs.userId == 0L) return null
        val id = prefs.libraryId
        return if (id.startsWith("group_")) {
            ZoteroLibrary("group", id.removePrefix("group_").toLongOrNull() ?: return null, prefs.libraryName)
        } else ZoteroLibrary("user", prefs.userId, "My Library")
    }

    suspend fun snapshot(context: Context, widgetId: Int): Snapshot? {
        val prefs = Prefs(context)
        val lib = currentLibrary(prefs) ?: return null
        val cached = LibraryRepository(context).load(lib)
        val tabs = prefs.tabs(lib.storageId)
        val active = prefs.activeTab(lib.storageId)
        val ui = LibraryUi(
            current = lib,
            entries = cached?.entries.orEmpty(),
            collections = cached?.collections.orEmpty(),
            tabs = tabs,
            activeTab = active,
            syncedTabs = cached?.syncedCollections.orEmpty(),
            collectionsLoaded = cached != null,
        )
        // The widget's own choice if that tab is still open, else the app's active tab.
        val tab = prefs.widgetTab(widgetId)?.takeIf { it in tabs } ?: tabs.getOrNull(active)
        return Snapshot(lib, ui, tab)
    }

    /** Books of the widget's tab, in the app's sort order. */
    suspend fun books(context: Context, widgetId: Int): List<Book> {
        val snap = snapshot(context, widgetId) ?: return emptyList()
        val tab = snap.tab ?: return emptyList()
        val prefs = Prefs(context)
        val repo = LibraryRepository(context)
        val entries = snap.ui.entriesIn(tab.takeIf { it != LibraryUi.ALL_BOOKS })
        val books = Sorting.sort(entries, prefs.sortOrder).map { e ->
            val id = repo.bookId(snap.library, e.key)
            Book(e, id, repo.isDownloaded(id), prefs.progress(id), prefs.lastOpened(id))
        }
        return order(books, prefs.lastBook)
    }
}
