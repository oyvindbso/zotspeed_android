package com.zotspeed.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.zotspeed.MainActivity
import com.zotspeed.R
import com.zotspeed.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Library widget: chips for the collection tabs open in the app, and a grid of book covers
 * for the chosen tab. Tapping a cover opens that book in ZotSpeed (downloading it if needed).
 * This class is the home-screen widget; [CoverLibraryWidgetProvider] is the cover-screen one.
 */
open class LibraryWidgetProvider : AppWidgetProvider() {

    /** The cover-screen variant opens the app on the cover display. */
    protected open val onCoverScreen: Boolean = false

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        runAsync { ids.forEach { render(context, manager, it, javaClass, onCoverScreen) } }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val prefs = Prefs(context)
        ids.forEach { prefs.setWidgetTab(it, null) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_SELECT_TAB) return
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        Prefs(context).setWidgetTab(id, intent.getStringExtra(EXTRA_TAB))
        runAsync { render(context, AppWidgetManager.getInstance(context), id, javaClass, onCoverScreen) }
    }

    private fun runAsync(block: suspend () -> Unit) {
        val pending: PendingResult? = goAsync() // null when not called from a broadcast
        scope.launch {
            try {
                block()
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ACTION_SELECT_TAB = "com.zotspeed.widget.SELECT_TAB"
        const val EXTRA_TAB = "com.zotspeed.widget.TAB"
        const val EXTRA_OPEN_LIBRARY = "com.zotspeed.OPEN_LIBRARY"
        const val EXTRA_OPEN_ENTRY = "com.zotspeed.OPEN_ENTRY"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Redraws all library widgets (after a sync, tab change, download or reading). */
        fun refresh(context: Context) {
            for (cls in listOf(LibraryWidgetProvider::class.java, CoverLibraryWidgetProvider::class.java)) {
                val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, cls))
                if (ids.isEmpty()) continue
                context.sendBroadcast(
                    Intent(context, cls)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                )
            }
        }

        internal suspend fun render(
            context: Context,
            manager: AppWidgetManager,
            id: Int,
            provider: Class<out LibraryWidgetProvider>,
            onCoverScreen: Boolean,
        ) {
            val prefs = Prefs(context)
            val colors = WidgetSupport.colors(context, prefs.reader.theme)
            val darkTheme = android.graphics.Color.luminance(colors.background) < 0.5f
            val views = RemoteViews(context.packageName, R.layout.widget_library)
            views.setInt(R.id.lib_root, "setBackgroundColor", colors.background)
            views.setInt(R.id.lib_open_app, "setColorFilter", colors.foreground)
            views.setTextColor(R.id.lib_empty, colors.dim)
            views.setOnClickPendingIntent(R.id.lib_open_app, appIntent(context, onCoverScreen))

            val snap = WidgetLibrary.snapshot(context, id)

            // Tab chips.
            views.removeAllViews(R.id.lib_tabs)
            snap?.ui?.tabs?.forEachIndexed { i, key ->
                val chip = RemoteViews(context.packageName, R.layout.widget_library_tab)
                val selected = key == snap.tab
                chip.setTextViewText(R.id.tab_chip, snap.ui.tabName(key))
                chip.setInt(
                    R.id.tab_chip, "setBackgroundResource",
                    when {
                        selected && darkTheme -> R.drawable.widget_chip_selected_dark
                        selected -> R.drawable.widget_chip_selected_light
                        darkTheme -> R.drawable.widget_chip_dark
                        else -> R.drawable.widget_chip_light
                    },
                )
                chip.setTextColor(
                    R.id.tab_chip,
                    when {
                        selected && darkTheme -> 0xFF0B1D2E.toInt()
                        selected -> 0xFFFFFFFF.toInt()
                        else -> colors.foreground
                    },
                )
                chip.setOnClickPendingIntent(
                    R.id.tab_chip,
                    PendingIntent.getBroadcast(
                        context, id * 100 + i,
                        Intent(context, provider)
                            .setAction(ACTION_SELECT_TAB)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .putExtra(EXTRA_TAB, key),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                views.addView(R.id.lib_tabs, chip)
            }

            // Cover grid, fed by LibraryWidgetService. A unique data URI per widget keeps
            // the system from sharing one adapter between widgets.
            val service = Intent(context, LibraryWidgetService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            service.data = Uri.parse(service.toUri(Intent.URI_INTENT_SCHEME))
            @Suppress("DEPRECATION")
            views.setRemoteAdapter(R.id.lib_grid, service)
            views.setEmptyView(R.id.lib_grid, R.id.lib_empty)
            views.setTextViewText(
                R.id.lib_empty,
                when {
                    snap == null -> "Open ZotSpeed and sign in to Zotero."
                    snap.tab == null -> context.getString(R.string.library_widget_empty)
                    !snap.loaded -> "Open ZotSpeed to load “${snap.ui.tabName(snap.tab)}”."
                    else -> "No EPUBs in “${snap.ui.tabName(snap.tab)}”."
                },
            )
            // Tapping a cover: the item fills in which book (see LibraryWidgetService).
            views.setPendingIntentTemplate(
                R.id.lib_grid,
                PendingIntent.getActivity(
                    context, id,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                    if (onCoverScreen) WidgetSupport.coverLaunchOptions(context) else null,
                ),
            )
            views.setViewVisibility(R.id.lib_tabs, if (snap?.ui?.tabs.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE)

            manager.updateAppWidget(id, views)
            @Suppress("DEPRECATION")
            manager.notifyAppWidgetViewDataChanged(id, R.id.lib_grid)
        }

        private fun appIntent(context: Context, onCoverScreen: Boolean): PendingIntent =
            PendingIntent.getActivity(
                context, if (onCoverScreen) 9001 else 9000,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                if (onCoverScreen) WidgetSupport.coverLaunchOptions(context) else null,
            )
    }
}

/** The library widget on the Galaxy Z Flip cover screen (Flex Window); opens the app there. */
class CoverLibraryWidgetProvider : LibraryWidgetProvider() {
    override val onCoverScreen: Boolean = true
}
