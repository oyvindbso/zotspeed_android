package com.zotspeed.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.graphics.ImageBitmap
import com.zotspeed.data.BookEntry
import com.zotspeed.data.CoverRepository
import com.zotspeed.data.SortKey
import com.zotspeed.data.SortOrder
import com.zotspeed.data.ZoteroCollection
import com.zotspeed.data.LibraryRepository
import com.zotspeed.data.Position
import com.zotspeed.data.Prefs
import com.zotspeed.data.ReadMode
import com.zotspeed.data.ReaderSettings
import com.zotspeed.data.ZoteroClient
import com.zotspeed.data.ZoteroLibrary
import com.zotspeed.data.ZoteroOAuth
import com.zotspeed.BuildConfig
import com.zotspeed.epub.Book
import com.zotspeed.epub.EpubParser
import com.zotspeed.widget.CoverWidgetProvider
import com.zotspeed.widget.LibraryWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { SETUP, LIBRARY, READER }

enum class ReaderKey { NEXT, PREVIOUS }

data class LibraryUi(
    val libraries: List<ZoteroLibrary> = emptyList(),
    val current: ZoteroLibrary? = null,
    val entries: List<BookEntry> = emptyList(),
    val downloaded: Set<String> = emptySet(),
    val progress: Map<String, Float> = emptyMap(),
    val syncing: Boolean = false,
    val syncMessage: String? = null,
    val error: String? = null,
    /** bookId -> download progress (0..1, or -1 when unknown). */
    val downloading: Map<String, Float> = emptyMap(),
    val lastBook: Pair<String, String>? = null, // bookId to title
    val collections: List<ZoteroCollection> = emptyList(),
    /** Open tabs: collection keys, or [ALL_BOOKS]. Empty means the user still has to choose. */
    val tabs: List<String> = emptyList(),
    val activeTab: Int = 0,
    /** True once the collection list is known (from cache or Zotero), so we can ask for one. */
    val collectionsLoaded: Boolean = false,
    /** Tabs whose books have been fetched at least once. */
    val syncedTabs: Set<String> = emptySet(),
    /** Tabs whose books are being fetched right now. */
    val loadingTabs: Set<String> = emptySet(),
    val gridView: Boolean = true,
    val sort: SortOrder = SortOrder(),
    val onlineCovers: Boolean = true,
    /** Remaining books in a running "download all". */
    val batchRemaining: Int = 0,
) {
    /** Collection key of the active tab; null for all books. */
    val collection: String?
        get() = tabs.getOrNull(activeTab)?.takeIf { it != ALL_BOOKS }

    /** True when the user should be asked which collection to open. */
    val needsCollectionChoice: Boolean
        get() = current != null && tabs.isEmpty() && collectionsLoaded && collections.isNotEmpty()

    /** True when the books of [tab] are known (fetched directly, or as part of a whole-library sync). */
    fun isLoaded(tab: String): Boolean = tab in syncedTabs || ALL_BOOKS in syncedTabs

    /** A collection key plus all its subcollections. */
    fun subtree(key: String): Set<String> {
        val keys = linkedSetOf(key)
        var grew = true
        while (grew) {
            grew = false
            for (c in collections) if (c.parent in keys && keys.add(c.key)) grew = true
        }
        return keys
    }

    fun tabName(key: String): String =
        if (key == ALL_BOOKS) "All books" else collections.firstOrNull { it.key == key }?.name ?: "…"

    /** Books in the active tab's collection, including its subcollections. */
    val visibleEntries: List<BookEntry>
        get() = entriesIn(collection)

    fun entriesIn(collectionKey: String?): List<BookEntry> {
        val root = collectionKey ?: return entries
        val keys = subtree(root)
        return entries.filter { e -> e.collections.any { it in keys } }
    }

    companion object {
        const val ALL_BOOKS = "*"
    }
}

data class ReaderUi(
    val bookId: String = "",
    val title: String = "",
    val book: Book? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private val repo = LibraryRepository(app)
    private val covers = CoverRepository(app, repo)

    private val _screen = MutableStateFlow(if (prefs.apiKey.isBlank()) Screen.SETUP else Screen.LIBRARY)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _setupBusy = MutableStateFlow(false)
    val setupBusy: StateFlow<Boolean> = _setupBusy.asStateFlow()
    private val _setupError = MutableStateFlow<String?>(null)
    val setupError: StateFlow<String?> = _setupError.asStateFlow()

    private val _library = MutableStateFlow(LibraryUi())
    val library: StateFlow<LibraryUi> = _library.asStateFlow()

    private val _reader = MutableStateFlow(ReaderUi())
    val reader: StateFlow<ReaderUi> = _reader.asStateFlow()

    private val _position = MutableStateFlow(Position(0, 0))
    val position: StateFlow<Position> = _position.asStateFlow()

    private val _mode = MutableStateFlow(prefs.readMode)
    val mode: StateFlow<ReadMode> = _mode.asStateFlow()

    private val _settings = MutableStateFlow(prefs.reader)
    val settings: StateFlow<ReaderSettings> = _settings.asStateFlow()

    private val _keys = MutableSharedFlow<ReaderKey>(extraBufferCapacity = 8)
    val keys: SharedFlow<ReaderKey> = _keys

    private val AUTO_SYNC_AFTER_MS = 60 * 60 * 1000L

    private var client: ZoteroClient? = prefs.apiKey.takeIf { it.isNotBlank() }?.let { ZoteroClient(it) }
    private var syncJob: Job? = null
    private var lastSaved = 0L

    val username: String get() = prefs.username

    private fun userLibrary() = ZoteroLibrary("user", prefs.userId, "My Library")

    private fun initLibrary() {
        val selected = prefs.libraryId
        val lib = if (selected.startsWith("group_")) {
            ZoteroLibrary("group", selected.removePrefix("group_").toLong(), prefs.libraryName)
        } else userLibrary()
        viewModelScope.launch {
            val userCache = repo.load(userLibrary())
            val groups = userCache?.groups.orEmpty()
            _library.update { it.copy(libraries = listOf(userLibrary()) + groups) }
            showLibrary(lib, syncAfter = true)
        }
    }

    private suspend fun showLibrary(lib: ZoteroLibrary, syncAfter: Boolean) {
        val cached = repo.load(lib)
        _library.update {
            it.copy(
                current = lib,
                entries = cached?.entries.orEmpty(),
                collections = cached?.collections.orEmpty(),
                tabs = prefs.tabs(lib.storageId),
                activeTab = prefs.activeTab(lib.storageId),
                collectionsLoaded = cached != null,
                syncedTabs = cached?.syncedCollections.orEmpty(),
                loadingTabs = emptySet(),
                gridView = prefs.gridView,
                sort = prefs.sortOrder,
                onlineCovers = prefs.onlineCovers,
                error = null,
            )
        }
        refreshLocalState()
        if (!syncAfter) return
        // Keep Zotero requests down: on start, only sync when the cache is missing or stale,
        // or an open tab has never been loaded.
        val ui = _library.value
        val stale = System.currentTimeMillis() - prefs.lastSync(lib.storageId) > AUTO_SYNC_AFTER_MS
        when {
            cached == null || stale -> sync()
            ui.tabs.any { !ui.isLoaded(it) } -> syncTabs(ui.tabs.filter { !ui.isLoaded(it) })
        }
    }

    private fun refreshLocalState() {
        LibraryWidgetProvider.refresh(getApplication())
        val downloaded = repo.downloadedIds()
        val lib = _library.value.current
        val progress = if (lib == null) emptyMap() else _library.value.entries.associate {
            val id = repo.bookId(lib, it.key)
            id to prefs.progress(id)
        }.filterValues { it >= 0f }
        val last = prefs.lastBook.takeIf { it.isNotEmpty() && it in downloaded }
        val lastTitle = last?.let { id ->
            _library.value.entries.firstOrNull { lib != null && repo.bookId(lib, it.key) == id }?.title
        }
        _library.update {
            it.copy(
                downloaded = downloaded,
                progress = progress,
                lastBook = if (last != null && lastTitle != null) last to lastTitle else null,
            )
        }
    }

    // ---- Setup ----

    fun connect(apiKey: String) {
        val key = apiKey.trim()
        if (key.isEmpty()) return
        _setupBusy.value = true
        _setupError.value = null
        viewModelScope.launch {
            try {
                signIn(key, method = "key")
            } catch (e: Exception) {
                _setupError.value = e.message ?: e.toString()
            } finally {
                _setupBusy.value = false
            }
        }
    }

    private suspend fun signIn(key: String, method: String) {
        val c = ZoteroClient(key)
        val info = c.keyInfo()
        prefs.apiKey = key
        prefs.authMethod = method
        prefs.userId = info.userId
        prefs.username = info.username
        prefs.libraryId = "user_${info.userId}"
        prefs.libraryName = "My Library"
        client = c
        _screen.value = Screen.LIBRARY
        initLibrary()
    }

    // ---- OAuth ----

    private val builtInClient = BuildConfig.ZOTERO_CLIENT_KEY to BuildConfig.ZOTERO_CLIENT_SECRET

    /** True when OAuth client credentials are built into this APK. */
    val oauthBuiltIn: Boolean get() = builtInClient.first.isNotBlank() && builtInClient.second.isNotBlank()

    private val _oauthClient = MutableStateFlow(prefs.oauthClientKey to prefs.oauthClientSecret)
    /** Client key/secret entered in the app (used when none are built in). */
    val oauthClient: StateFlow<Pair<String, String>> = _oauthClient.asStateFlow()

    fun setOAuthClient(key: String, secret: String) {
        prefs.oauthClientKey = key.trim()
        prefs.oauthClientSecret = secret.trim()
        _oauthClient.value = prefs.oauthClientKey to prefs.oauthClientSecret
    }

    private fun oauth(): ZoteroOAuth? {
        val (k, s) = _oauthClient.value.takeIf { it.first.isNotBlank() && it.second.isNotBlank() }
            ?: builtInClient.takeIf { oauthBuiltIn }
            ?: return null
        return ZoteroOAuth(k, s)
    }

    val oauthAvailable: Boolean get() = oauth() != null

    /** Starts "Sign in with Zotero": fetches a request token, then [openUrl] opens the approval page. */
    fun startOAuth(openUrl: (String) -> Unit) {
        val o = oauth() ?: run {
            _setupError.value = "Enter the OAuth client key and secret first."
            return
        }
        _setupBusy.value = true
        _setupError.value = null
        viewModelScope.launch {
            try {
                val rt = o.requestToken()
                prefs.oauthPending = rt.token to rt.secret
                openUrl(o.authorizeUrl(rt.token))
            } catch (e: Exception) {
                _setupError.value = e.message ?: e.toString()
            } finally {
                _setupBusy.value = false
            }
        }
    }

    /** Handles zotspeed://oauth?oauth_token=…&oauth_verifier=… after the user approves access. */
    fun handleOAuthCallback(token: String?, verifier: String?) {
        val pending = prefs.oauthPending
        val o = oauth()
        if (pending == null || o == null) return
        if (token == null || verifier == null || token != pending.first) {
            prefs.oauthPending = null
            _setupError.value = "Zotero sign-in was cancelled or did not complete."
            return
        }
        _setupBusy.value = true
        _setupError.value = null
        viewModelScope.launch {
            try {
                val at = o.accessToken(ZoteroOAuth.RequestToken(pending.first, pending.second), verifier)
                prefs.oauthPending = null
                signIn(at.apiKey, method = "oauth")
            } catch (e: Exception) {
                _setupError.value = e.message ?: e.toString()
            } finally {
                prefs.oauthPending = null
                _setupBusy.value = false
            }
        }
    }

    fun signOut() {
        syncJob?.cancel()
        // Keys created by "Sign in with Zotero" are revoked; pasted keys are left alone.
        val revoke = client.takeIf { prefs.authMethod == "oauth" }
        if (revoke != null) {
            // Outlives the ViewModel scope so the revoke isn't cancelled by navigation.
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
                .launch { runCatching { revoke.revokeKey() } }
        }
        prefs.clearAccount()
        repo.clearAll()
        covers.clearAll()
        client = null
        _library.value = LibraryUi()
        _reader.value = ReaderUi()
        _screen.value = Screen.SETUP
    }

    // ---- Library ----

    fun selectLibrary(lib: ZoteroLibrary) {
        prefs.libraryId = lib.storageId
        prefs.libraryName = lib.name
        syncJob?.cancel()
        viewModelScope.launch { showLibrary(lib, syncAfter = true) }
    }

    /** Refresh: the collection list, then the books of every open tab. */
    fun sync(full: Boolean = false) = runSync(tabs = null, refreshCollections = true, full = full)

    /** Fetches the books of just these tabs (e.g. a newly opened collection). */
    private fun syncTabs(tabs: List<String>) = runSync(tabs = tabs, refreshCollections = false, full = false)

    /** Tabs requested while a sync was running; picked up when it finishes. */
    private val pendingTabs = LinkedHashSet<String>()

    private fun runSync(tabs: List<String>?, refreshCollections: Boolean, full: Boolean) {
        val c = client ?: return
        val lib = _library.value.current ?: return
        if (syncJob?.isActive == true) {
            pendingTabs.addAll(tabs ?: _library.value.tabs)
            return
        }
        syncJob = viewModelScope.launch {
            _library.update { it.copy(syncing = true, error = null, syncMessage = "Syncing…") }
            try {
                val cached = repo.load(lib)
                var entries = if (full) emptyList() else cached?.entries ?: _library.value.entries
                var version = if (full) 0L else cached?.version ?: 0L
                var synced = if (full) emptySet() else cached?.syncedCollections.orEmpty()
                var collections = cached?.collections ?: _library.value.collections
                var groups = repo.load(userLibrary())?.groups.orEmpty()

                if (refreshCollections || !_library.value.collectionsLoaded) {
                    _library.update { it.copy(syncMessage = "Fetching collections…") }
                    runCatching { c.groups(prefs.userId) }.getOrNull()?.let { groups = it }
                    collections = c.collections(lib)
                    applyCollections(lib, collections, groups)
                }

                suspend fun save() =
                    repo.save(lib, LibraryRepository.Cached(entries, version, groups, collections, synced))

                var todo: List<String> = tabs ?: _library.value.tabs
                while (todo.isNotEmpty()) {
                    for (tab in todo) {
                        if (tab !in _library.value.tabs && tabs == null) continue
                        _library.update { it.copy(loadingTabs = it.loadingTabs + tab) }
                        try {
                            if (tab == LibraryUi.ALL_BOOKS) {
                                val res = c.syncEpubs(lib, entries.takeIf { version > 0 }, version) { msg ->
                                    _library.update { it.copy(syncMessage = msg) }
                                }
                                entries = res.entries
                                version = res.version
                                synced = synced + tab
                            } else {
                                val keys = _library.value.subtree(tab)
                                for ((i, key) in keys.withIndex()) {
                                    val name = collections.firstOrNull { it.key == key }?.name ?: "collection"
                                    val prefix = if (keys.size > 1) "$name (${i + 1}/${keys.size}): " else "$name: "
                                    _library.update { it.copy(syncMessage = prefix + "fetching…") }
                                    val fetched = c.collectionEpubs(lib, key) { msg ->
                                        _library.update { it.copy(syncMessage = prefix + msg) }
                                    }
                                    entries = mergeCollection(entries, fetched, key)
                                    synced = synced + key
                                }
                                synced = synced + tab
                            }
                        } finally {
                            _library.update { it.copy(loadingTabs = it.loadingTabs - tab) }
                        }
                        // Show each tab as soon as it is loaded.
                        _library.update { it.copy(entries = entries, syncedTabs = synced) }
                        save()
                        refreshLocalState()
                    }
                    todo = pendingTabs.toList()
                    pendingTabs.clear()
                }
                save()
                prefs.setLastSync(lib.storageId, System.currentTimeMillis())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = if (e is com.zotspeed.data.ZoteroException && e.code == 429) {
                    "Zotero asked us to slow down. Try again in a minute."
                } else e.message ?: e.toString()
                _library.update { it.copy(error = msg) }
            } finally {
                pendingTabs.clear()
                _library.update { it.copy(syncing = false, syncMessage = null, loadingTabs = emptySet()) }
            }
        }
    }

    /** Updates the collection list and groups; closes tabs whose collection no longer exists. */
    private fun applyCollections(lib: ZoteroLibrary, collections: List<ZoteroCollection>, groups: List<ZoteroLibrary>) {
        _library.update {
            if (it.current != lib) return@update it.copy(libraries = listOf(userLibrary()) + groups)
            val active = it.tabs.getOrNull(it.activeTab)
            var tabs = it.tabs.filter { k -> k == LibraryUi.ALL_BOOKS || collections.any { c -> c.key == k } }
            // A library without collections has nothing to choose: show all books.
            if (tabs.isEmpty() && collections.isEmpty()) tabs = listOf(LibraryUi.ALL_BOOKS)
            val activeTab = tabs.indexOf(active).coerceAtLeast(0)
            prefs.setTabs(lib.storageId, tabs, activeTab)
            it.copy(
                collections = collections,
                collectionsLoaded = true,
                tabs = tabs,
                activeTab = activeTab,
                libraries = listOf(userLibrary()) + groups,
            )
        }
    }

    /** Replaces what we know about collection [key] with a fresh fetch of it. */
    private fun mergeCollection(entries: List<BookEntry>, fetched: List<BookEntry>, key: String): List<BookEntry> {
        val fresh = fetched.associateBy { it.key }
        val out = LinkedHashMap<String, BookEntry>()
        for (e in entries) {
            out[e.key] = if (e.key in fresh) e else if (key in e.collections) e.copy(collections = e.collections - key) else e
        }
        for (f in fetched) {
            val old = out[f.key]
            out[f.key] = f.copy(collections = (f.collections + old?.collections.orEmpty()).distinct())
        }
        return out.values.toList()
    }

    fun dismissError() = _library.update { it.copy(error = null) }

    fun bookIdFor(entry: BookEntry): String? = _library.value.current?.let { repo.bookId(it, entry.key) }

    fun deleteDownload(entry: BookEntry) {
        val id = bookIdFor(entry) ?: return
        repo.delete(id)
        covers.deleteEpubCover(id)
        refreshLocalState()
    }

    // ---- Collections, covers, view ----

    /** Opens [key] (a collection key or [LibraryUi.ALL_BOOKS]) in a tab, or switches to it if already open. */
    fun openTab(key: String) {
        updateTabs { tabs, _ ->
            val i = tabs.indexOf(key)
            if (i >= 0) tabs to i else (tabs + key) to tabs.size
        }
        if (!_library.value.isLoaded(key)) syncTabs(listOf(key))
    }

    fun selectTab(index: Int) = updateTabs { tabs, _ -> tabs to index.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)) }

    /** Closing the last tab brings back the collection prompt. */
    fun closeTab(index: Int) = updateTabs { tabs, active ->
        val rest = tabs.filterIndexed { i, _ -> i != index }
        val newActive = when {
            index < active -> active - 1
            index == active -> (active - 1).coerceAtLeast(0)
            else -> active
        }.coerceIn(0, (rest.size - 1).coerceAtLeast(0))
        rest to newActive
    }

    private fun updateTabs(change: (List<String>, Int) -> Pair<List<String>, Int>) {
        val lib = _library.value.current ?: return
        _library.update {
            val (tabs, active) = change(it.tabs, it.activeTab)
            prefs.setTabs(lib.storageId, tabs, active)
            LibraryWidgetProvider.refresh(getApplication())
            it.copy(tabs = tabs, activeTab = active)
        }
    }

    /** Picking the current key again flips the direction. */
    fun setSort(key: SortKey) {
        val cur = _library.value.sort
        setSortOrder(if (cur.key == key) cur.copy(descending = !cur.descending) else SortOrder(key, cur.descending))
    }

    fun setSortOrder(order: SortOrder) {
        prefs.sortOrder = order
        _library.update { it.copy(sort = order) }
    }

    fun setGridView(grid: Boolean) {
        prefs.gridView = grid
        _library.update { it.copy(gridView = grid) }
    }

    fun setOnlineCovers(on: Boolean) {
        prefs.onlineCovers = on
        _library.update { it.copy(onlineCovers = on) }
    }

    suspend fun cover(entry: BookEntry): ImageBitmap? {
        val id = bookIdFor(entry) ?: return null
        return covers.cover(id, entry, _library.value.onlineCovers)
    }

    /** Downloads every book in the current view that isn't on the device yet. */
    fun downloadAll() {
        val lib = _library.value.current ?: return
        val todo = _library.value.visibleEntries.filter { !repo.isDownloaded(repo.bookId(lib, it.key)) }
        if (todo.isEmpty() || _library.value.batchRemaining > 0) return
        viewModelScope.launch {
            _library.update { it.copy(batchRemaining = todo.size) }
            var failed = 0
            for (e in todo) {
                if (!ensureDownloaded(lib, e, reportErrors = false)) failed++
                _library.update { it.copy(batchRemaining = it.batchRemaining - 1) }
            }
            refreshLocalState()
            if (failed > 0) {
                _library.update { it.copy(error = "$failed of ${todo.size} books could not be downloaded (WebDAV or linked files?).") }
            }
        }
    }

    /** Downloads [entry] if needed (or if it changed in Zotero). Returns true when a local copy exists. */
    private suspend fun ensureDownloaded(lib: ZoteroLibrary, entry: BookEntry, reportErrors: Boolean): Boolean {
        val c = client ?: return false
        val id = repo.bookId(lib, entry.key)
        val needsDownload = !repo.isDownloaded(id) ||
            (entry.md5 != null && repo.localMd5(id) != null && repo.localMd5(id) != entry.md5)
        if (!needsDownload) return true
        _library.update { it.copy(downloading = it.downloading + (id to -1f), error = if (reportErrors) null else it.error) }
        try {
            c.download(lib, entry.key, repo.bookFile(id)) { p ->
                _library.update { it.copy(downloading = it.downloading + (id to p)) }
            }
            repo.setLocalMd5(id, entry.md5)
            covers.deleteEpubCover(id) // re-extract from the new file
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (reportErrors && !repo.isDownloaded(id)) {
                val msg = if (e is com.zotspeed.data.ZoteroException && e.code == 404) {
                    "File not found on zotero.org. Books stored via WebDAV or as linked files can't be downloaded through the Zotero API."
                } else e.message ?: e.toString()
                _library.update { it.copy(error = msg) }
            }
        } finally {
            _library.update { it.copy(downloading = it.downloading - id) }
        }
        refreshLocalState()
        return repo.isDownloaded(id)
    }

    fun open(entry: BookEntry) {
        val lib = _library.value.current ?: return
        val id = repo.bookId(lib, entry.key)
        if (id in _library.value.downloading) return
        viewModelScope.launch {
            if (ensureDownloaded(lib, entry, reportErrors = true)) openBook(id, entry.title)
        }
    }

    /** From the library widget: open (downloading if needed) the tapped book of [libraryId]. */
    fun openFromWidget(libraryId: String, entryKey: String) {
        if (prefs.apiKey.isBlank()) return
        viewModelScope.launch {
            // On a cold start the library is still loading; wait for it.
            val ui = _library.first { it.current != null }
            if (ui.current?.storageId != libraryId && libraryId.isNotEmpty()) {
                val lib = if (libraryId.startsWith("group_")) {
                    val gid = libraryId.removePrefix("group_").toLongOrNull() ?: return@launch
                    ui.libraries.firstOrNull { it.storageId == libraryId } ?: ZoteroLibrary("group", gid, "Group")
                } else userLibrary()
                prefs.libraryId = lib.storageId
                prefs.libraryName = lib.name
                showLibrary(lib, syncAfter = false)
            }
            val entry = _library.value.entries.firstOrNull { it.key == entryKey } ?: return@launch
            if (_screen.value == Screen.READER && _reader.value.bookId == bookIdFor(entry)) return@launch
            if (_screen.value == Screen.READER) closeBook()
            open(entry)
        }
    }

    /** From the cover-screen widget: open the book it shows, straight into the reader. */
    fun openLastFromWidget() {
        val id = prefs.lastBook
        if (prefs.apiKey.isBlank() || id.isEmpty() || !repo.isDownloaded(id)) return
        if (_screen.value == Screen.READER && _reader.value.bookId == id) {
            reloadPosition()
            return
        }
        viewModelScope.launch { openBook(id, prefs.lastBookTitle.ifEmpty { "Book" }) }
    }

    /** Picks up page turns made in the widget while the app was in the background. */
    fun reloadPosition() {
        val r = _reader.value
        val book = r.book ?: return
        if (_screen.value != Screen.READER) return
        val p = prefs.position(r.bookId)
        _position.value = Position(p.chapter.coerceIn(0, book.chapters.lastIndex), p.offset.coerceAtLeast(0))
    }

    fun openLast() {
        val (id, title) = _library.value.lastBook ?: return
        viewModelScope.launch { openBook(id, title) }
    }

    internal suspend fun openBook(id: String, title: String) {
        prefs.lastBook = id
        prefs.lastBookTitle = title
        prefs.setLastOpened(id, System.currentTimeMillis())
        LibraryWidgetProvider.refresh(getApplication()) // the widget lists this book first now
        _reader.value = ReaderUi(bookId = id, title = title, loading = true)
        _position.value = prefs.position(id)
        _screen.value = Screen.READER
        try {
            val book = withContext(Dispatchers.Default) { EpubParser.parse(repo.bookFile(id)) }
            if (book.chapters.isEmpty()) throw IllegalStateException("No readable text found in this EPUB")
            val p = _position.value
            _position.value = Position(p.chapter.coerceIn(0, book.chapters.lastIndex), p.offset.coerceAtLeast(0))
            _reader.value = ReaderUi(bookId = id, title = title, book = book)
        } catch (e: Exception) {
            _reader.value = ReaderUi(bookId = id, title = title, error = "Could not open book: ${e.message ?: e}")
        }
    }

    fun closeBook() {
        persistPosition()
        CoverWidgetProvider.refresh(getApplication())
        _screen.value = Screen.LIBRARY
        refreshLocalState()
    }

    // ---- Reader ----

    fun setPosition(p: Position) {
        if (p == _position.value) return
        _position.value = p
        val now = System.currentTimeMillis()
        if (now - lastSaved > 3000) persistPosition()
    }

    fun goToChapter(index: Int, atEnd: Boolean = false) {
        val book = _reader.value.book ?: return
        if (index !in book.chapters.indices) return
        _position.value = Position(index, if (atEnd) book.chapters[index].length else 0)
        persistPosition()
    }

    fun persistPosition() {
        val r = _reader.value
        if (r.bookId.isEmpty()) return
        val p = _position.value
        prefs.setPosition(r.bookId, p)
        r.book?.let { prefs.setProgress(r.bookId, it.progress(p.chapter, p.offset)) }
        lastSaved = System.currentTimeMillis()
    }

    fun setMode(m: ReadMode) {
        _mode.value = m
        prefs.readMode = m
    }

    fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) {
        val s = transform(_settings.value)
        _settings.value = s
        prefs.reader = s
    }

    /** Called from the Activity for volume / page keys. Returns true if consumed. */
    fun onKey(key: ReaderKey): Boolean {
        if (_screen.value != Screen.READER || !_settings.value.volumeKeys) return false
        return _keys.tryEmit(key)
    }

    fun onBack(): Boolean = when (_screen.value) {
        Screen.READER -> {
            closeBook(); true
        }
        else -> false
    }

    // Last in the class on purpose: properties are initialised in declaration order, and
    // startup can begin a sync that uses them (e.g. pendingTabs) straight away.
    init {
        if (_screen.value == Screen.LIBRARY) initLibrary()
    }
}
