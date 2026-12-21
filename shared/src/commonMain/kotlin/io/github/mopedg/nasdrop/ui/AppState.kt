package io.github.mopedg.nasdrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mopedg.nasdrop.core.CertificateInfo
import io.github.mopedg.nasdrop.core.ConnectionStore
import io.github.mopedg.nasdrop.core.FolderScope
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.LocalSource
import io.github.mopedg.nasdrop.core.NasClient
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemotePath
import io.github.mopedg.nasdrop.core.SortOrder
import io.github.mopedg.nasdrop.core.Design
import io.github.mopedg.nasdrop.core.TransferKind
import io.github.mopedg.nasdrop.core.TransferManager
import io.github.mopedg.nasdrop.core.UntrustedCertificateException
import io.github.mopedg.nasdrop.core.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data class Setup(val editing: NasConnection?) : Screen
    data object Browser : Screen

    /** Pick which folders of the drive are shown. */
    data object Folders : Screen

    data object Settings : Screen
}

sealed interface TestResult {
    data object Ok : TestResult
    data class NeedsCertificate(val info: CertificateInfo) : TestResult
    data class Failed(val message: String) : TestResult
}

/**
 * All UI state. Lives as long as the app process (Android: in the Application), so uploads and the
 * current folder survive screen rotation and closing the window.
 * Must be used from the main thread; [scope] must use the main dispatcher.
 */
class AppState(val services: PlatformServices, private val scope: CoroutineScope) {
    val store = ConnectionStore(services.secureStorage)

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val transfers = TransferManager(scope, services, store::find) { _messages.tryEmit(it) }

    val thumbnails = ThumbnailLoader(services.thumbnailDir, store::find, transfers)

    var screen: Screen by mutableStateOf(if (store.state.value.connections.isEmpty()) Screen.Setup(null) else Screen.Browser)
        private set
    var currentPath by mutableStateOf("/")
        private set
    var entries by mutableStateOf<List<RemoteEntry>>(emptyList())
        private set

    var typeFilter by mutableStateOf(TypeFilter.ALL)
        private set
    var dateFilter by mutableStateOf<DateFilter>(DateFilter.All)
        private set
    val isFiltered get() = typeFilter != TypeFilter.ALL || dateFilter != DateFilter.All

    /** [entries] sorted and filtered as chosen above the list. */
    val shownEntries: List<RemoteEntry>
        get() = if (folderScope.isVirtualRoot(currentPath)) {
            entries
        } else {
            arrange(entries, store.state.value.sortOrder, typeFilter, dateFilter)
        }

    fun setSortOrder(order: SortOrder) {
        store.update { it.copy(sortOrder = order) }
    }

    fun updateFilter(type: TypeFilter = typeFilter, date: DateFilter = dateFilter) {
        typeFilter = type
        dateFilter = date
        clearSelection()
    }

    fun resetFilter() = updateFilter(TypeFilter.ALL, DateFilter.All)

    var loading by mutableStateOf(false)
        private set
    var browseError by mutableStateOf<String?>(null)
        private set

    /** Set when the FritzBox shows a certificate we don't know yet (e.g. it changed). */
    var certificatePrompt by mutableStateOf<CertificateInfo?>(null)
        private set

    /** Files shared from another app, waiting for the user to pick a target folder. */
    var pendingShare by mutableStateOf<List<LocalSource>>(emptyList())
        private set

    /** Paths of the entries picked for a joint action (move, delete, download).
     * Declared before `init`, which already clears it. */
    var selection by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Desktop: something is being dragged over the window. */
    var dragHover by mutableStateOf(false)

    private var client: NasClient? = null
    private var loadJob: Job? = null
    private val listings = ListingCache(services.listingDir)
    private var saveListingsJob: Job? = null

    private fun rememberListing(connectionId: String, path: String, list: List<RemoteEntry>) {
        listings.put(connectionId, path, list)
        saveListingsJob?.cancel()
        saveListingsJob = scope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(500)
            listings.save()
        }
    }

    /** Shows a change at once (the server already confirmed it); the background refresh follows. */
    private fun changeShown(update: (List<RemoteEntry>) -> List<RemoteEntry>) {
        val updated = update(entries)
        entries = updated
        activeConnection?.id?.let { rememberListing(it, currentPath, updated) }
    }

    val activeConnection: NasConnection? get() = store.selected

    val folderScope: FolderScope get() = activeConnection?.scope ?: FolderScope(emptyList())

    /** False on the virtual home screen that only lists the picked folders. */
    val canWriteHere: Boolean get() = !folderScope.isVirtualRoot(currentPath)

    /** Picked folders themselves can't be renamed or deleted from inside the app. */
    /** One of the folders picked under "Sichtbare Ordner". */
    fun isPicked(entry: RemoteEntry) = entry.path in folderScope.folders

    init {
        transfers.onDeleted = { connectionId, path ->
            scope.launch {
                // A deleted picked folder leaves the list of visible folders.
                val connection = store.find(connectionId) ?: return@launch
                val remaining = connection.visibleFolders.filterNot { it == path || it.startsWith("$path/") }
                if (remaining.size != connection.visibleFolders.size) {
                    store.update { s ->
                        s.copy(connections = s.connections.map { if (it.id == connectionId) it.copy(visibleFolders = remaining) else it })
                    }
                    if (connectionId == activeConnection?.id) {
                        val scopeNow = folderScope
                        openDir(if (scopeNow.contains(currentPath)) currentPath else scopeNow.home)
                    }
                }
            }
        }
        transfers.onRemoteChanged = { connectionId, dir ->
            scope.launch {
                if (connectionId != activeConnection?.id || screen != Screen.Browser) return@launch
                if (dir != currentPath) return@launch
                // While many uploads into this folder run, refresh once at the end instead of after each.
                val stillUploadingHere = transfers.items.value.any {
                    it.status.isActive && it.connectionId == connectionId && it.remotePath == dir &&
                        it.kind == TransferKind.UPLOAD
                }
                if (!stillUploadingHere) openDir(dir, showSpinner = false)
            }
        }
        if (screen == Screen.Browser) connectActive()
    }

    // ---------- Connections ----------

    suspend fun testConnection(connection: NasConnection): TestResult = withContext(Dispatchers.IO) {
        try {
            FtpsSession.open(connection).use { it.list("/") }
            TestResult.Ok
        } catch (e: UntrustedCertificateException) {
            TestResult.NeedsCertificate(e.info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TestResult.Failed(e.toUserMessage())
        }
    }

    fun finishSetup(connection: NasConnection) {
        val isNew = store.find(connection.id) == null
        store.update { s ->
            val list = if (s.connections.any { it.id == connection.id }) {
                s.connections.map { if (it.id == connection.id) connection else it }
            } else {
                s.connections + connection
            }
            s.copy(connections = list, selectedId = connection.id)
        }
        screen = Screen.Browser
        connectActive()
        // New FritzBox: ask right away which folders should be visible (can be skipped).
        if (isNew) screen = Screen.Folders
    }

    fun addConnection() {
        screen = Screen.Setup(null)
    }

    fun editActiveConnection() {
        screen = Screen.Setup(activeConnection)
    }

    fun cancelSetup() {
        if (store.state.value.connections.isNotEmpty()) screen = Screen.Browser
    }

    fun selectConnection(id: String) {
        store.update { it.copy(selectedId = id) }
        connectActive()
    }

    fun removeActiveConnection() {
        val id = activeConnection?.id ?: return
        store.update { s ->
            s.copy(
                connections = s.connections.filterNot { it.id == id },
                selectedId = null,
                lastPaths = s.lastPaths - id,
            )
        }
        if (store.state.value.connections.isEmpty()) {
            closeClient()
            entries = emptyList()
            screen = Screen.Setup(null)
        } else {
            connectActive()
        }
    }

    fun acceptCertificate() {
        val info = certificatePrompt ?: return
        val connection = activeConnection ?: return
        certificatePrompt = null
        store.update { s ->
            s.copy(connections = s.connections.map { if (it.id == connection.id) it.copy(pinnedCertSha256 = info.sha256) else it })
        }
        connectActive()
    }

    fun dismissCertificate() {
        certificatePrompt = null
    }

    private fun connectActive() {
        val connection = activeConnection ?: return
        closeClient()
        clearSelection()
        client = NasClient(connection)
        openDir(connection.scope.startPath(store.state.value.lastPaths[connection.id]))
    }

    private fun closeClient() {
        scope.launch { thumbnails.close() }
        val old = client ?: return
        client = null
        scope.launch { old.close() }
    }

    fun toggleGridView() {
        store.update { it.copy(gridView = !it.gridView) }
    }

    // ---------- Settings ----------

    fun openSettings() {
        screen = Screen.Settings
    }

    fun closeSettings() {
        screen = if (store.state.value.connections.isEmpty()) Screen.Setup(null) else Screen.Browser
    }

    fun setDesign(design: Design) {
        store.update { it.copy(design = design) }
    }

    fun setProgressNotification(enabled: Boolean) {
        store.update { it.copy(progressNotification = enabled) }
    }

    // ---------- Browsing ----------

    fun openDir(requested: String, showSpinner: Boolean = true) {
        val c = client ?: return
        // From the store, not c.connection: the folder selection can change while connected.
        val folders = folderScope
        val path = if (folders.contains(requested)) FolderScope.normalize(requested) else folders.home
        loadJob?.cancel()
        if (path != currentPath) {
            // Last known contents right away; the fresh listing replaces them when it arrives.
            entries = if (folders.isVirtualRoot(path)) emptyList() else listings.get(c.connection.id, path) ?: emptyList()
            clearSelection()
        }
        currentPath = path
        browseError = null
        store.update { it.copy(lastPaths = it.lastPaths + (c.connection.id to path)) }
        if (folders.isVirtualRoot(path)) {
            loading = false
            entries = folders.virtualEntries()
            return
        }
        if (showSpinner) loading = true
        loadJob = scope.launch {
            try {
                val list = c.list(path)
                rememberListing(c.connection.id, path, list)
                if (currentPath == path) {
                    entries = list
                    // Items that are gone (deleted, moved away) can't stay selected.
                    val paths = list.map { it.path }.toSet()
                    if (selection.any { it !in paths }) selection = selection.filter { it in paths }.toSet()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: UntrustedCertificateException) {
                certificatePrompt = e.info
                browseError = e.toUserMessage()
            } catch (e: Exception) {
                if (currentPath == path) browseError = e.toUserMessage()
            } finally {
                if (currentPath == path) loading = false
            }
        }
    }

    fun refresh() = openDir(currentPath)

    /** Returns false if there is nothing to go back to (Android then closes the app). */
    fun navigateBack(): Boolean {
        val s = screen
        if (s is Screen.Setup) {
            if (store.state.value.connections.isEmpty()) return false
            screen = Screen.Browser
            return true
        }
        if (s is Screen.Folders || s is Screen.Settings) {
            screen = Screen.Browser
            return true
        }
        if (selection.isNotEmpty()) {
            clearSelection()
            return true
        }
        val parent = folderScope.parent(currentPath) ?: return false
        openDir(parent)
        return true
    }

    // ---------- Visible folders ----------

    fun openFolderSettings() {
        if (activeConnection != null) screen = Screen.Folders
    }

    fun closeFolderSettings() {
        screen = Screen.Browser
    }

    /** Subfolders of [path] on the whole drive, ignoring the current folder selection. */
    suspend fun listAllFolders(path: String): List<RemoteEntry> {
        val c = client ?: throw IllegalStateException("Nicht verbunden")
        return c.list(path).filter { it.isDirectory }
    }

    fun saveVisibleFolders(folders: List<String>) {
        val id = activeConnection?.id ?: return
        val normalized = FolderScope(folders).folders
        store.update { s ->
            s.copy(connections = s.connections.map { if (it.id == id) it.copy(visibleFolders = normalized) else it })
        }
        screen = Screen.Browser
        val scopeNow = folderScope
        openDir(if (scopeNow.contains(currentPath)) currentPath else scopeNow.home)
    }

    /** Keeps the picked folders pointing at a folder that was renamed or moved. */
    private fun replaceVisiblePath(old: String, new: String) {
        val id = activeConnection?.id ?: return
        store.update { s ->
            s.copy(
                connections = s.connections.map { c ->
                    if (c.id != id) return@map c
                    val updated = c.visibleFolders.map { f ->
                        when {
                            f == old -> new
                            f.startsWith("$old/") -> new + f.removePrefix(old)
                            else -> f
                        }
                    }
                    if (updated == c.visibleFolders) c else c.copy(visibleFolders = FolderScope(updated).folders)
                },
            )
        }
    }

    /** [rename] for the open folder; not on the start screen. */
    val currentFolderEntry: RemoteEntry?
        get() {
            if (folderScope.isVirtualRoot(currentPath) || currentPath == "/") return null
            return RemoteEntry(RemotePath.name(currentPath), currentPath, isDirectory = true, size = -1, modifiedMillis = null)
        }

    private fun removeVisiblePath(path: String) {
        val id = activeConnection?.id ?: return
        store.update { s ->
            s.copy(
                connections = s.connections.map { c ->
                    if (c.id != id) return@map c
                    val remaining = c.visibleFolders.filterNot { it == path || it.startsWith("$path/") }
                    if (remaining.size == c.visibleFolders.size) c else c.copy(visibleFolders = remaining)
                },
            )
        }
    }

    private fun addVisibleFolders(paths: List<String>) {
        val id = activeConnection?.id ?: return
        store.update { s ->
            s.copy(
                connections = s.connections.map {
                    if (it.id == id) it.copy(visibleFolders = FolderScope(it.visibleFolders + paths).folders) else it
                },
            )
        }
    }

    fun createFolder(name: String) {
        if (!canWriteHere) return
        val c = client ?: return
        val clean = name.trim().replace("/", "-")
        if (clean.isEmpty()) return
        scope.launch {
            try {
                val path = RemotePath.join(currentPath, clean)
                c.makeDirectory(path)
                if (RemotePath.parent(path) == currentPath) {
                    changeShown { it + RemoteEntry(clean, path, isDirectory = true, size = -1, modifiedMillis = System.currentTimeMillis()) }
                }
                openDir(currentPath, showSpinner = false)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _messages.tryEmit("Ordner konnte nicht erstellt werden: ${e.toUserMessage()}")
            }
        }
    }

    /** Queues the deletes; they run in the background next to uploads, see [TransferManager]. */
    fun delete(items: List<RemoteEntry>) {
        val connection = activeConnection ?: return
        val list = items
        clearSelection()
        val already = list.filterNot { transfers.enqueueDelete(connection.id, it) }
        if (already.size == 1 && list.size == 1) {
            _messages.tryEmit("„${already[0].name}“ wird schon gelöscht.")
        } else if (already.isNotEmpty()) {
            _messages.tryEmit("${already.size} davon werden schon gelöscht.")
        }
    }

    /**
     * Loads and stores the previews of all pictures and PDFs in [items] (folders with everything in
     * them) as a background job, so browsing there later shows them right away.
     */
    fun loadPreviews(items: List<RemoteEntry>) {
        val connection = activeConnection ?: return
        val list = items.filter { it.isDirectory || previewKind(it) != PreviewKind.NONE }
        clearSelection()
        if (list.isEmpty()) {
            _messages.tryEmit("Dafür gibt es keine Vorschauen.")
            return
        }
        val name = if (list.size == 1) list[0].name else "${list.size} Elemente"
        val queued = transfers.enqueueJob(connection.id, TransferKind.PREVIEWS, name, list.joinToString("|") { it.path }) { session, report ->
            val files = ArrayList<RemoteEntry>()
            fun walk(dir: String) {
                for (e in session.list(dir)) {
                    if (e.isDirectory) walk(e.path) else if (previewKind(e) != PreviewKind.NONE) files += e
                }
                report(0, -1)
            }
            for (e in list) if (e.isDirectory) walk(e.path) else files += e
            report(0, files.size.toLong())
            files.forEachIndexed { i, file ->
                thumbnails.prefetch(session, connection.id, file)
                report(i + 1L, files.size.toLong())
            }
            thumbnails.refreshVisible()
            if (files.isEmpty()) "In „$name“ gibt es keine Bilder oder PDFs." else "Vorschauen für „$name“ geladen (${files.size})"
        }
        _messages.tryEmit(
            if (queued) "Vorschauen werden geladen – unterwegs am besten im WLAN." else "Vorschauen für „$name“ werden schon geladen.",
        )
    }

    /** [loadPreviews] for the open folder (on the start screen: all picked folders). */
    fun loadPreviewsHere() {
        if (folderScope.isVirtualRoot(currentPath)) {
            loadPreviews(entries)
        } else {
            val name = folderScope.crumbs(currentPath).lastOrNull()?.first ?: RemotePath.name(currentPath).ifEmpty { "/" }
            loadPreviews(listOf(RemoteEntry(name, currentPath, isDirectory = true, size = -1, modifiedMillis = null)))
        }
    }

    // ---------- Selection ----------

    val selectedEntries: List<RemoteEntry> get() = entries.filter { it.path in selection }

    fun toggleSelection(entry: RemoteEntry) {
        selection = if (entry.path in selection) selection - entry.path else selection + entry.path
    }

    fun selectAll(exclude: (RemoteEntry) -> Boolean = { false }) {
        selection = shownEntries.filterNot(exclude).map { it.path }.toSet()
    }

    fun clearSelection() {
        selection = emptySet()
    }

    /**
     * Moves files and folders (all from the open folder) into [targetDir] on the same drive. The
     * FritzBox only changes where they are listed, so even big folders move instantly.
     */
    fun move(items: List<RemoteEntry>, targetDir: String) {
        val list = items
        if (list.isEmpty()) return
        val c = client ?: return
        val target = FolderScope.normalize(targetDir)
        val targetName = RemotePath.name(target).ifEmpty { "/" }
        if (list.all { (RemotePath.parent(it.path) ?: "/") == target }) return
        if (list.any { it.isDirectory && (target == it.path || target.startsWith(it.path.trimEnd('/') + "/")) }) {
            _messages.tryEmit("Ein Ordner kann nicht in sich selbst verschoben werden.")
            return
        }
        clearSelection()
        scope.launch {
            try {
                val taken = c.list(target).map { it.name.lowercase() }.toSet()
                val (clashes, toMove) = list.partition { it.name.lowercase() in taken }
                var moved = 0
                var failure: Exception? = null
                val movedFolders = ArrayList<String>()
                for (entry in toMove) {
                    try {
                        val newPath = RemotePath.join(target, entry.name)
                        val wasPicked = isPicked(entry)
                        c.rename(entry.path, newPath)
                        changeShown { l -> l.filterNot { it.path == entry.path } }
                        moved++
                        if (entry.isDirectory) {
                            replaceVisiblePath(entry.path, newPath)
                            if (!wasPicked) movedFolders += newPath
                        }
                    } catch (e: Exception) {
                        if (e is CancellationException) throw e
                        failure = e
                        break
                    }
                }
                val text = buildList {
                    when {
                        moved == 1 && list.size == 1 -> add("„${list[0].name}“ nach „$targetName“ verschoben.")
                        moved > 0 -> add("$moved ${if (moved == 1) "Element" else "Elemente"} nach „$targetName“ verschoben.")
                    }
                    when {
                        clashes.size == 1 && list.size == 1 ->
                            add("In „$targetName“ gibt es schon etwas mit dem Namen „${clashes[0].name}“.")
                        clashes.isNotEmpty() ->
                            add("${clashes.size} übersprungen, weil es den Namen in „$targetName“ schon gibt: " +
                                clashes.joinToString(", ") { it.name } + ".")
                    }
                    failure?.let { add("Verschieben fehlgeschlagen: ${it.toUserMessage()}") }
                    // Moved out of the visible folders: keep folders visible by adding them to the selection.
                    val scopeNow = folderScope
                    if (scopeNow.isRestricted && !scopeNow.contains(target)) {
                        if (movedFolders.isNotEmpty()) {
                            addVisibleFolders(movedFolders)
                            add(if (movedFolders.size == 1) "Er ist jetzt einer deiner sichtbaren Ordner." else "Sie sind jetzt sichtbare Ordner.")
                        }
                        val files = moved - movedFolders.size
                        if (files > 0) add("Dateien dort zeigt die App nicht an, weil „$targetName“ nicht zu deinen sichtbaren Ordnern gehört.")
                    }
                }.joinToString(" ")
                if (text.isNotEmpty()) _messages.tryEmit(text)
                refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _messages.tryEmit("Verschieben fehlgeschlagen: ${e.toUserMessage()}")
            }
        }
    }

    /**
     * Moves everything inside [folder] (hidden files too) into [targetDir] and then deletes the
     * empty [folder]. Names that already exist in the target are skipped; then [folder] stays.
     */
    fun moveContents(folder: RemoteEntry, targetDir: String) {
        val c = client ?: return
        val target = FolderScope.normalize(targetDir)
        val targetName = RemotePath.name(target).ifEmpty { "/" }
        if (target == folder.path || target.startsWith(folder.path.trimEnd('/') + "/")) {
            _messages.tryEmit("Der Inhalt kann nicht in den Ordner selbst oder einen Unterordner davon verschoben werden.")
            return
        }
        clearSelection()
        scope.launch {
            var source = folder.path
            try {
                val parent = RemotePath.parent(folder.path) ?: "/"
                var children = c.listIncludingHidden(source)
                // Moving up into the parent where a child has the folder's own name ("A/A"):
                // get the folder out of the way first.
                if (target == parent && children.any { it.name.equals(folder.name, ignoreCase = true) }) {
                    val temp = RemotePath.join(parent, ".${folder.name}.nasdrop-move")
                    c.rename(source, temp)
                    source = temp
                    children = c.listIncludingHidden(source)
                }
                val taken = c.listIncludingHidden(target).map { it.name.lowercase() }.toSet()
                var moved = 0
                val skipped = ArrayList<String>()
                val movedFolders = ArrayList<String>()
                for (child in children) {
                    val from = RemotePath.join(source, child.name)
                    if (child.name.lowercase() in taken) {
                        // The target has its own ".nomedia"; the old one can go.
                        if (child.name == ".nomedia" && !child.isDirectory) c.delete(from, false) else skipped += child.name
                        continue
                    }
                    val to = RemotePath.join(target, child.name)
                    c.rename(from, to)
                    if (!child.name.startsWith(".")) moved++
                    if (child.isDirectory) {
                        replaceVisiblePath(RemotePath.join(folder.path, child.name), to)
                        movedFolders += to
                    }
                }
                val emptied = skipped.isEmpty() && c.listIncludingHidden(source).isEmpty()
                if (emptied) {
                    c.delete(source, true)
                    removeVisiblePath(folder.path)
                } else if (source != folder.path) {
                    c.rename(source, folder.path)
                    source = folder.path
                }
                val text = buildList {
                    add(
                        when (moved) {
                            0 -> "„${folder.name}“ war leer."
                            1 -> "1 Element aus „${folder.name}“ nach „$targetName“ verschoben."
                            else -> "$moved Elemente aus „${folder.name}“ nach „$targetName“ verschoben."
                        },
                    )
                    if (emptied) {
                        add("Der leere Ordner wurde gelöscht.")
                    } else {
                        add(
                            "„${folder.name}“ bleibt, weil es in „$targetName“ schon gibt: " +
                                skipped.joinToString(", ") + ".",
                        )
                    }
                    val scopeNow = folderScope
                    if (scopeNow.isRestricted && !scopeNow.contains(target)) {
                        val newFolders = movedFolders.filterNot { RemotePath.name(it).startsWith(".") }
                        if (newFolders.isNotEmpty()) {
                            addVisibleFolders(newFolders)
                            add(if (newFolders.size == 1) "Der Ordner ist jetzt einer deiner sichtbaren Ordner." else "Die Ordner sind jetzt sichtbare Ordner.")
                        }
                        if (moved > newFolders.size) add("Dateien dort zeigt die App nicht an, weil „$targetName“ nicht zu deinen sichtbaren Ordnern gehört.")
                    }
                }.joinToString(" ")
                _messages.tryEmit(text)
                val open = currentPath
                if (emptied && (open == folder.path || open.startsWith(folder.path + "/"))) {
                    openDir(if (folderScope.contains(target)) target else folderScope.home)
                } else {
                    refresh()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // Put a temporarily renamed folder back under its name.
                if (source != folder.path) runCatching { c.rename(source, folder.path) }
                _messages.tryEmit("Inhalt verschieben fehlgeschlagen: ${e.toUserMessage()}")
                refresh()
            }
        }
    }

    fun rename(entry: RemoteEntry, newName: String) {
        val c = client ?: return
        val clean = newName.trim().replace("/", "-")
        if (clean.isEmpty() || clean == entry.name) return
        scope.launch {
            try {
                val newPath = RemotePath.join(RemotePath.parent(entry.path) ?: "/", clean)
                c.rename(entry.path, newPath)
                changeShown { l -> l.map { if (it.path == entry.path) it.copy(name = clean, path = newPath) else it } }
                if (entry.isDirectory) replaceVisiblePath(entry.path, newPath)
                val open = currentPath
                if (entry.isDirectory && (open == entry.path || open.startsWith(entry.path + "/"))) {
                    // Renamed the open folder (or one it is in): stay in it under its new name.
                    openDir(newPath + open.removePrefix(entry.path))
                } else {
                    refresh()
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _messages.tryEmit("Umbenennen fehlgeschlagen: ${e.toUserMessage()}")
            }
        }
    }

    // ---------- Transfers ----------

    fun upload(sources: List<LocalSource>) {
        val connection = activeConnection ?: return
        if (sources.isEmpty()) return
        if (!canWriteHere) {
            _messages.tryEmit("Bitte öffne zuerst einen Ordner, in den hochgeladen werden soll.")
            return
        }
        transfers.enqueueUploads(connection.id, currentPath, sources)
        _messages.tryEmit(
            if (sources.size == 1) "„${sources[0].name}“ wird hochgeladen" else "${sources.size} Dateien werden hochgeladen",
        )
    }

    fun open(entry: RemoteEntry) {
        val connection = activeConnection ?: return
        transfers.enqueueOpen(connection.id, entry)
    }

    fun download(entry: RemoteEntry) {
        val connection = activeConnection ?: return
        transfers.enqueueDownload(connection.id, entry)
    }

    /** Downloads the selected files (folders are skipped). */
    fun download(items: List<RemoteEntry>) {
        val files = items.filterNot { it.isDirectory }
        files.forEach(::download)
        clearSelection()
        if (files.size > 1) _messages.tryEmit("${files.size} Dateien werden heruntergeladen")
    }

    fun receiveShare(sources: List<LocalSource>) {
        if (sources.isNotEmpty()) pendingShare = sources
    }

    fun uploadShareHere() {
        if (!canWriteHere) {
            _messages.tryEmit("Bitte öffne zuerst einen Ordner, in den hochgeladen werden soll.")
            return
        }
        upload(pendingShare)
        pendingShare = emptyList()
    }

    fun cancelShare() {
        pendingShare = emptyList()
    }

    fun message(text: String) {
        _messages.tryEmit(text)
    }
}
