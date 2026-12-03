package com.zotspeed.data

import android.content.Context
import androidx.core.content.edit

enum class ReadMode { RSVP, PAGED, SCROLL }

enum class ThemeMode { SYSTEM, LIGHT, SEPIA, DARK, BLACK }

data class ReaderSettings(
    val wpm: Int = 300,
    val rsvpFontSp: Int = 40,
    val textFontSp: Int = 18,
    val serif: Boolean = true,
    val lineSpacing: Float = 1.45f,
    val theme: ThemeMode = ThemeMode.BLACK,
    val volumeKeys: Boolean = true,
    val keepScreenOn: Boolean = true,
    val showOverLockScreen: Boolean = false,
    val rsvpContext: Boolean = true,
)

data class Position(val chapter: Int, val offset: Int)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("zotspeed", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("apiKey", "").orEmpty()
        set(v) = sp.edit { putString("apiKey", v) }

    /** "oauth" when the key came from Zotero sign-in (so it can be revoked on sign-out). */
    var authMethod: String
        get() = sp.getString("authMethod", "key").orEmpty()
        set(v) = sp.edit { putString("authMethod", v) }

    /** Temporary OAuth request token, kept across process death while the browser is open. */
    var oauthPending: Pair<String, String>?
        get() {
            val t = sp.getString("oauthToken", null) ?: return null
            return t to sp.getString("oauthTokenSecret", "").orEmpty()
        }
        set(v) = sp.edit {
            if (v == null) {
                remove("oauthToken"); remove("oauthTokenSecret")
            } else {
                putString("oauthToken", v.first); putString("oauthTokenSecret", v.second)
            }
        }

    /** OAuth client credentials entered in the app (override the ones built into the APK). */
    var oauthClientKey: String
        get() = sp.getString("oauthClientKey", "").orEmpty()
        set(v) = sp.edit { putString("oauthClientKey", v) }

    var oauthClientSecret: String
        get() = sp.getString("oauthClientSecret", "").orEmpty()
        set(v) = sp.edit { putString("oauthClientSecret", v) }

    var userId: Long
        get() = sp.getLong("userId", 0L)
        set(v) = sp.edit { putLong("userId", v) }

    var username: String
        get() = sp.getString("username", "").orEmpty()
        set(v) = sp.edit { putString("username", v) }

    /** Selected library as "user_123" / "group_456". */
    var libraryId: String
        get() = sp.getString("libraryId", "").orEmpty()
        set(v) = sp.edit { putString("libraryId", v) }

    var libraryName: String
        get() = sp.getString("libraryName", "My Library").orEmpty()
        set(v) = sp.edit { putString("libraryName", v) }

    var readMode: ReadMode
        get() = runCatching { ReadMode.valueOf(sp.getString("readMode", null)!!) }.getOrDefault(ReadMode.RSVP)
        set(v) = sp.edit { putString("readMode", v.name) }

    /** Look up covers on Open Library (by ISBN) for books that aren't downloaded. */
    var onlineCovers: Boolean
        get() = sp.getBoolean("onlineCovers", true)
        set(v) = sp.edit { putBoolean("onlineCovers", v) }

    var sortOrder: SortOrder
        get() = SortOrder(
            key = runCatching { SortKey.valueOf(sp.getString("sortKey", null)!!) }.getOrDefault(SortKey.TITLE),
            descending = sp.getBoolean("sortDescending", false),
        )
        set(v) = sp.edit { putString("sortKey", v.key.name); putBoolean("sortDescending", v.descending) }

    var gridView: Boolean
        get() = sp.getBoolean("gridView", true)
        set(v) = sp.edit { putBoolean("gridView", v) }

    /** Open collection tabs per library (collection keys, or "*" for all books) and the active one. */
    fun tabs(libraryId: String): List<String> =
        sp.getString("tabs_$libraryId", null)?.split(',')?.filter { it.isNotEmpty() }
            ?: listOfNotNull(collection(libraryId)) // migrate the single-collection filter from 0.3

    fun setTabs(libraryId: String, tabs: List<String>, active: Int) = sp.edit {
        putString("tabs_$libraryId", tabs.joinToString(","))
        putInt("activeTab_$libraryId", active)
    }

    /** The tab a library widget shows (each widget can show a different one). */
    fun widgetTab(widgetId: Int): String? = sp.getString("widgetTab_$widgetId", null)

    fun setWidgetTab(widgetId: Int, tab: String?) = sp.edit {
        if (tab == null) remove("widgetTab_$widgetId") else putString("widgetTab_$widgetId", tab)
    }

    /** When the library was last synced (ms), to avoid re-syncing on every app start. */
    fun lastSync(libraryId: String): Long = sp.getLong("lastSync_$libraryId", 0L)

    fun setLastSync(libraryId: String, time: Long) = sp.edit { putLong("lastSync_$libraryId", time) }

    fun activeTab(libraryId: String): Int = sp.getInt("activeTab_$libraryId", 0)

    /** Selected collection key per library (0.3; superseded by tabs). */
    fun collection(libraryId: String): String? = sp.getString("collection_$libraryId", null)

    var lastBook: String
        get() = sp.getString("lastBook", "").orEmpty()
        set(v) = sp.edit { putString("lastBook", v) }

    var lastBookTitle: String
        get() = sp.getString("lastBookTitle", "").orEmpty()
        set(v) = sp.edit { putString("lastBookTitle", v) }

    var reader: ReaderSettings
        get() {
            val d = ReaderSettings()
            return ReaderSettings(
                wpm = sp.getInt("wpm", d.wpm),
                rsvpFontSp = sp.getInt("rsvpFontSp", d.rsvpFontSp),
                textFontSp = sp.getInt("textFontSp", d.textFontSp),
                serif = sp.getBoolean("serif", d.serif),
                lineSpacing = sp.getFloat("lineSpacing", d.lineSpacing),
                theme = runCatching { ThemeMode.valueOf(sp.getString("theme", null)!!) }.getOrDefault(d.theme),
                volumeKeys = sp.getBoolean("volumeKeys", d.volumeKeys),
                keepScreenOn = sp.getBoolean("keepScreenOn", d.keepScreenOn),
                showOverLockScreen = sp.getBoolean("showOverLockScreen", d.showOverLockScreen),
                rsvpContext = sp.getBoolean("rsvpContext", d.rsvpContext),
            )
        }
        set(v) = sp.edit {
            putInt("wpm", v.wpm)
            putInt("rsvpFontSp", v.rsvpFontSp)
            putInt("textFontSp", v.textFontSp)
            putBoolean("serif", v.serif)
            putFloat("lineSpacing", v.lineSpacing)
            putString("theme", v.theme.name)
            putBoolean("volumeKeys", v.volumeKeys)
            putBoolean("keepScreenOn", v.keepScreenOn)
            putBoolean("showOverLockScreen", v.showOverLockScreen)
            putBoolean("rsvpContext", v.rsvpContext)
        }

    fun position(bookId: String): Position {
        val s = sp.getString("pos_$bookId", null) ?: return Position(0, 0)
        val parts = s.split(':')
        return Position(parts.getOrNull(0)?.toIntOrNull() ?: 0, parts.getOrNull(1)?.toIntOrNull() ?: 0)
    }

    fun setPosition(bookId: String, p: Position) = sp.edit { putString("pos_$bookId", "${p.chapter}:${p.offset}") }

    /** When the book was last opened (ms since epoch), or 0 if never (or before this was recorded). */
    fun lastOpened(bookId: String): Long = sp.getLong("opened_$bookId", 0L)

    fun setLastOpened(bookId: String, time: Long) = sp.edit { putLong("opened_$bookId", time) }

    fun progress(bookId: String): Float = sp.getFloat("progress_$bookId", -1f)

    fun setProgress(bookId: String, value: Float) = sp.edit { putFloat("progress_$bookId", value) }

    fun clearAccount() = sp.edit {
        remove("apiKey"); remove("authMethod"); remove("oauthToken"); remove("oauthTokenSecret"); remove("userId"); remove("username"); remove("libraryId"); remove("libraryName")
    }
}
