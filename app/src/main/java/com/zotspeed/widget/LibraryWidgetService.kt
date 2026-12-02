package com.zotspeed.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.zotspeed.R
import com.zotspeed.data.Prefs
import kotlinx.coroutines.runBlocking

/** Supplies the cover grid of a library widget, one item at a time (keeps memory low). */
class LibraryWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        Factory(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))

    class Factory(private val context: Context, private val widgetId: Int) : RemoteViewsFactory {
        private var books: List<WidgetLibrary.Book> = emptyList()
        private val covers by lazy { WidgetCovers(context) }

        override fun onCreate() {}

        /** Runs on a binder thread, so blocking disk reads are fine here. */
        override fun onDataSetChanged() {
            books = runBlocking { WidgetLibrary.books(context, widgetId) }
        }

        override fun onDestroy() {
            books = emptyList()
        }

        override fun getCount(): Int = books.size

        override fun getViewAt(position: Int): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_library_item)
            val book = books.getOrNull(position) ?: return views
            // Thumbnail at most 200 px wide: plenty for a ~90 dp tile, small enough for widget IPC.
            val h = context.resources.getDimensionPixelSize(R.dimen.lib_cover_height).coerceAtMost(300)
            val w = (h * 2 / 3).coerceAtMost(200)
            views.setImageViewBitmap(R.id.item_cover, runBlocking { covers.bitmap(book, w, h) })
            views.setTextViewText(R.id.item_title, book.entry.title)
            views.setTextColor(R.id.item_title, WidgetSupport.colors(context, Prefs(context).reader.theme).foreground)
            val pct = (book.progress * 100).toInt()
            when {
                pct > 0 -> {
                    views.setTextViewText(R.id.item_badge, "$pct%")
                    views.setViewVisibility(R.id.item_badge, View.VISIBLE)
                }
                !book.downloaded -> {
                    views.setTextViewText(R.id.item_badge, "☁")
                    views.setViewVisibility(R.id.item_badge, View.VISIBLE)
                }
                else -> views.setViewVisibility(R.id.item_badge, View.GONE)
            }
            views.setContentDescription(R.id.item_root, book.entry.title)
            // Filled into the grid's pending-intent template: which book to open.
            views.setOnClickFillInIntent(
                R.id.item_root,
                Intent()
                    .putExtra(LibraryWidgetProvider.EXTRA_OPEN_LIBRARY, book.bookId.substringBeforeLast('_'))
                    .putExtra(LibraryWidgetProvider.EXTRA_OPEN_ENTRY, book.entry.key),
            )
            return views
        }

        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount(): Int = 1
        override fun getItemId(position: Int): Long = books.getOrNull(position)?.entry?.key?.hashCode()?.toLong() ?: position.toLong()
        override fun hasStableIds(): Boolean = true
    }
}
