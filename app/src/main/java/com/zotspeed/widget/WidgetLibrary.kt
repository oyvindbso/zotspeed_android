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

    data class Book(val entry: BookEntry, val bookId: String, val downloaded: Boolean, val progress: Float)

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
        return Sorting.sort(entries, prefs.sortOrder).map { e ->
            val id = repo.bookId(snap.library, e.key)
            Book(e, id, repo.isDownloaded(id), prefs.progress(id))
        }
    }
}
