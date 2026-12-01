package com.zotspeed

import android.os.Looper
import com.zotspeed.data.Prefs
import com.zotspeed.data.ZoteroClient
import com.zotspeed.ui.AppViewModel
import com.zotspeed.ui.LibraryUi
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/**
 * The app must not sync the whole library up front: it fetches the collection list, asks the
 * user to choose, and then only requests the chosen collection (and its subcollections).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CollectionFirstSyncTest {
    private lateinit var server: MockWebServer
    private val paths: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val app get() = RuntimeEnvironment.getApplication()

    private fun att(key: String, parent: String) =
        """{"key":"$key","data":{"key":"$key","itemType":"attachment","parentItem":"$parent","linkMode":"imported_file",
           "contentType":"application/epub+zip","filename":"$key.epub","title":"$key","md5":"m$key"}}"""

    private fun parent(key: String, title: String, col: String) =
        """{"key":"$key","data":{"key":"$key","title":"$title","date":"2001","collections":["$col"],"creators":[]}}"""

    @Before
    fun start() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path!!
                paths += p
                fun json(body: String, total: Int = 1) =
                    MockResponse().setBody(body).addHeader("Total-Results", total).addHeader("Last-Modified-Version", 7)
                return when {
                    p.startsWith("/users/1/groups") -> json("[]", 0)
                    p.startsWith("/users/1/collections?") -> json(
                        """[{"key":"C1","meta":{"numItems":3},"data":{"key":"C1","name":"Novels","parentCollection":false}},
                            {"key":"C2","meta":{"numItems":2},"data":{"key":"C2","name":"Sci-fi","parentCollection":"C1"}},
                            {"key":"C3","meta":{"numItems":900},"data":{"key":"C3","name":"Huge","parentCollection":false}}]""", 3,
                    )
                    p.startsWith("/users/1/collections/C1/items") -> json("[${att("A1", "P1")}]")
                    p.startsWith("/users/1/collections/C2/items") -> json("[${att("A2", "P2")}]")
                    p.startsWith("/users/1/items?itemKey=") -> json(
                        "[" + listOfNotNull(
                            parent("P1", "Dune", "C1").takeIf { "P1" in p },
                            parent("P2", "Solaris", "C2").takeIf { "P2" in p },
                        ).joinToString(",") + "]",
                    )
                    else -> MockResponse().setResponseCode(500).setBody("unexpected request $p")
                }
            }
        }
        server.start()
        ZoteroClient.testBaseUrl = server.url("/").toString().trimEnd('/')
    }

    @After
    fun stop() {
        ZoteroClient.testBaseUrl = null
        server.shutdown()
    }

    private fun waitUntil(what: String, cond: () -> Boolean) {
        repeat(300) {
            shadowOf(Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(20)
        }
        error("timed out waiting for $what; requests: $paths")
    }

    @Test
    fun asksFirstThenSyncsOnlyTheChosenCollection() {
        Prefs(app).apply { apiKey = "k"; userId = 1; username = "u" }
        val vm = AppViewModel(app)

        // 1. Only the collection list (and groups) is fetched, then the user is asked.
        waitUntil("prompt") { vm.library.value.needsCollectionChoice && !vm.library.value.syncing }
        assertTrue("no item requests before choosing: $paths", paths.none { "/items" in it })
        assertEquals(900, vm.library.value.collections.first { it.key == "C3" }.numItems)

        // 2. Choosing "Novels" fetches Novels and its subcollection Sci-fi — nothing else.
        vm.openTab("C1")
        waitUntil("collection loaded") { "C1" in vm.library.value.syncedTabs && !vm.library.value.syncing }
        val itemRequests = paths.filter { "/items" in it }
        assertTrue("whole-library sync must not happen: $itemRequests", itemRequests.none { it.startsWith("/users/1/items?itemType") })
        assertTrue("huge collection untouched: $itemRequests", itemRequests.none { "C3" in it })
        assertEquals(
            listOf("/collections/C1/items", "/collections/C2/items"),
            itemRequests.filter { "/collections/" in it }.map { it.removePrefix("/users/1").substringBefore('?') },
        )
        assertEquals(listOf("Dune", "Solaris"), vm.library.value.visibleEntries.map { it.title }.sorted())
        assertFalse(vm.library.value.needsCollectionChoice)

        // 3. Restarting the app soon after uses the cache: no requests at all.
        paths.clear()
        val vm2 = AppViewModel(app)
        waitUntil("cache loaded") { vm2.library.value.syncedTabs.contains("C1") }
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals("no requests on a quick restart", emptyList<String>(), paths.toList())
        assertEquals(listOf("C1"), vm2.library.value.tabs)
        assertEquals(2, vm2.library.value.visibleEntries.size)
    }

    @Test
    fun allBooksIsStillAvailable() {
        Prefs(app).apply { apiKey = "k"; userId = 1; username = "u" }
        val vm = AppViewModel(app)
        waitUntil("prompt") { vm.library.value.needsCollectionChoice && !vm.library.value.syncing }
        vm.openTab(LibraryUi.ALL_BOOKS)
        waitUntil("full sync attempted") { paths.any { it.startsWith("/users/1/items?itemType=attachment") } }
    }
}
