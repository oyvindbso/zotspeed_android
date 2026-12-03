package com.zotspeed

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.zotspeed.data.Prefs
import com.zotspeed.data.SortKey
import com.zotspeed.data.SortOrder
import com.zotspeed.data.ZoteroClient
import com.zotspeed.ui.AppViewModel
import com.zotspeed.ui.Screen
import com.zotspeed.widget.CoverLibraryWidgetProvider
import com.zotspeed.widget.LibraryWidgetProvider
import com.zotspeed.widget.LibraryWidgetService
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h400dp-xxhdpi")
class LibraryWidgetTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val sample = System.getenv("SAMPLE_EPUB")?.let(::File)

    @Before
    fun setUp() {
        ZoteroClient.testBaseUrl = "http://127.0.0.1:9"
        val prefs = Prefs(app)
        prefs.apiKey = "k"; prefs.userId = 1; prefs.username = "u"
        prefs.libraryId = "user_1"
        prefs.onlineCovers = false
        prefs.sortOrder = SortOrder(SortKey.YEAR)
        fun book(key: String, title: String, author: String, year: String, col: String) =
            JSONObject().put("key", key).put("title", title).put("authors", author).put("year", year)
                .put("filename", "$key.epub").put("md5", JSONObject.NULL).put("collections", JSONArray().put(col))
        File(app.filesDir, "library_user_1.json").writeText(
            JSONObject().put("schema", 2).put("version", 0).put("groups", JSONArray())
                .put("syncedCollections", JSONArray().put("C1").put("C2"))
                .put(
                    "collections", JSONArray()
                        .put(JSONObject().put("key", "C1").put("name", "Fiction").put("parent", JSONObject.NULL))
                        .put(JSONObject().put("key", "C2").put("name", "Non-fiction").put("parent", JSONObject.NULL))
                )
                .put(
                    "entries", JSONArray()
                        .put(book("K0", "The War of the Worlds", "Wells", "1898", "C1"))
                        .put(book("K1", "Solaris", "Lem", "1961", "C1"))
                        .put(book("K2", "Dune", "Herbert", "1965", "C1"))
                        .put(book("K3", "Thinking, Fast and Slow", "Kahneman", "2011", "C2"))
                        .put(book("K4", "Seeing Like a State", "Scott", "1998", "C2")),
                ).toString()
        )
        prefs.setTabs("user_1", listOf("C1", "C2"), 0)
        File(app.filesDir, "books").mkdirs()
        if (sample != null && sample.exists()) sample.copyTo(File(app.filesDir, "books/user_1_K0.epub"), overwrite = true)
        prefs.setProgress("user_1_K0", 0.42f)
    }

    private fun waitFor(cond: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(20)
        }
        error("timed out")
    }

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, app.resources.displayMetrics).toInt()

    private fun factory(widgetId: Int) =
        LibraryWidgetService.Factory(app, widgetId).also { it.onCreate(); it.onDataSetChanged() }

    private fun chips(root: View): List<TextView> {
        val row = root.findViewById<LinearLayout>(R.id.lib_tabs)
        return (0 until row.childCount).map { row.getChildAt(it) as TextView }
    }

    @Test
    fun showsTabsAndCoversAndSwitchesTabs() {
        val manager = AppWidgetManager.getInstance(app)
        val shadow = shadowOf(manager)
        val id = shadow.createWidget(CoverLibraryWidgetProvider::class.java, R.layout.widget_library)
        waitFor { chips(shadow.getViewFor(id)).size == 2 }
        assertEquals(listOf("Fiction", "Non-fiction"), chips(shadow.getViewFor(id)).map { it.text.toString() })

        // Grid: the app's active tab (Fiction), sorted like the app (by year).
        val f = factory(id)
        val titles = (0 until f.count).map { i ->
            f.getViewAt(i).apply(app, FrameLayout(app)).findViewById<TextView>(R.id.item_title).text.toString()
        }
        assertEquals(listOf("The War of the Worlds", "Solaris", "Dune"), titles)
        val first = f.getViewAt(0).apply(app, FrameLayout(app))
        assertNotNull("cover image", first.findViewById<ImageView>(R.id.item_cover).drawable)
        assertEquals("42%", first.findViewById<TextView>(R.id.item_badge).text.toString())
        assertEquals("☁", f.getViewAt(1).apply(app, FrameLayout(app)).findViewById<TextView>(R.id.item_badge).text.toString())

        capture(shadow.getViewFor(id), f, "11_library_widget_cover")

        // Switch the widget to "Non-fiction": its grid changes, the app's tabs don't.
        LibraryWidgetProvider().onReceive(
            app,
            Intent(app, CoverLibraryWidgetProvider::class.java)
                .setAction(LibraryWidgetProvider.ACTION_SELECT_TAB)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(LibraryWidgetProvider.EXTRA_TAB, "C2"),
        )
        val f2 = factory(id)
        repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) }
        val after = chips(shadow.getViewFor(id))
        assertEquals("chips still shown after switching", listOf("Fiction", "Non-fiction"), after.map { it.text.toString() })
        // The selected chip uses the dark-on-accent text colour; the other the theme's.
        assertEquals(0xFF0B1D2E.toInt(), after[1].currentTextColor)
        assertTrue(after[0].currentTextColor != 0xFF0B1D2E.toInt())
        assertEquals(2, f2.count)
        assertEquals(0, Prefs(app).activeTab("user_1"))
        capture(shadow.getViewFor(id), f2, "11_library_widget_tab2")
    }

    @Test
    fun recentlyOpenedBooksComeFirst() {
        val prefs = Prefs(app)
        // Solaris (K1) is downloaded and was just opened; War of the Worlds (K0) has progress from before.
        File(app.filesDir, "books/user_1_K1.epub").writeText("x")
        prefs.setLastOpened("user_1_K1", System.currentTimeMillis())
        prefs.lastBook = "user_1_K1"
        val shadow = shadowOf(AppWidgetManager.getInstance(app))
        val id = shadow.createWidget(CoverLibraryWidgetProvider::class.java, R.layout.widget_library)
        waitFor { chips(shadow.getViewFor(id)).size == 2 }
        val f = factory(id)
        val titles = (0 until f.count).map { i ->
            f.getViewAt(i).apply(app, FrameLayout(app)).findViewById<TextView>(R.id.item_title).text.toString()
        }
        assertEquals(listOf("Solaris", "The War of the Worlds", "Dune"), titles)
        capture(shadow.getViewFor(id), f, "13_widget_recent_first")
    }

    @Test
    fun tappingACoverOpensTheBook() {
        org.junit.Assume.assumeTrue(sample != null && sample.exists())
        val vm = AppViewModel(app)
        vm.openFromWidget("user_1", "K0")
        waitFor { vm.screen.value == Screen.READER && vm.reader.value.book != null }
        assertEquals("user_1_K0", vm.reader.value.bookId)
        assertTrue(vm.reader.value.book!!.chapters.isNotEmpty())
    }

    /** Draws the widget with its grid filled the way a launcher would (from the factory). */
    private fun capture(root: View, f: LibraryWidgetService.Factory, name: String) {
        val dir = System.getenv("SCREENSHOT_DIR")?.let(::File) ?: return
        val grid = root.findViewById<GridView>(R.id.lib_grid)
        grid.adapter = object : BaseAdapter() {
            override fun getCount() = f.count
            override fun getItem(p: Int) = p
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, c: View?, parent: ViewGroup) = f.getViewAt(p).apply(app, parent)
        }
        root.findViewById<View>(R.id.lib_empty).visibility = if (f.count == 0) View.VISIBLE else View.GONE
        val w = dp(352f); val h = dp(339f)
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        dir.mkdirs()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
