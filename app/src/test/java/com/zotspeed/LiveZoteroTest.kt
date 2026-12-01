package com.zotspeed

import com.zotspeed.data.ZoteroClient
import com.zotspeed.data.ZoteroLibrary
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Optional check against the real API using a public group: ZOTERO_LIVE_GROUP=<id>. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiveZoteroTest {
    @Test
    fun publicGroupCollections() = runBlocking {
        val id = System.getenv("ZOTERO_LIVE_GROUP")?.toLongOrNull()
        assumeTrue(id != null)
        val client = ZoteroClient("")
        val lib = ZoteroLibrary("group", id!!, "public")
        val cols = client.collections(lib)
        println("LIVE collections: ${cols.size}; first: ${cols.take(5).map { "${it.name} (${it.numItems}) parent=${it.parent}" }}")
        val biggest = cols.maxBy { it.numItems }
        val epubs = client.collectionEpubs(lib, biggest.key) { println("LIVE progress: $it") }
        println("LIVE '${biggest.name}': ${epubs.size} EPUBs ${epubs.take(3).map { "${it.title} / ${it.authors} / ${it.year}" }}")
    }
}
