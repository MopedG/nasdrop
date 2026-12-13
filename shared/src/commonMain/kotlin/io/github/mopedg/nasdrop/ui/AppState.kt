package io.github.mopedg.nasdrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mopedg.nasdrop.core.CertificateInfo
import io.github.mopedg.nasdrop.core.ConnectionStore
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.LocalSource
import io.github.mopedg.nasdrop.core.NasClient
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemotePath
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

    var screen: Screen by mutableStateOf(if (store.state.value.connections.isEmpty()) Screen.Setup(null) else Screen.Browser)
        private set
    var currentPath by mutableStateOf("/")
        private set
    var entries by mutableStateOf<List<RemoteEntry>>(emptyList())
        private set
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

    /** Desktop: something is being dragged over the window. */
    var dragHover by mutableStateOf(false)

    private var client: NasClient? = null
    private var loadJob: Job? = null

    val activeConnection: NasConnection? get() = store.selected

    init {
        transfers.onUploadFinished = { connectionId, dir ->
            scope.launch {
                val stillUploadingHere = transfers.items.value.any {
                    it.status.isActive && it.connectionId == connectionId && it.remotePath == dir &&
                        it.kind == io.github.mopedg.nasdrop.core.TransferKind.UPLOAD
                }
                if (!stillUploadingHere && connectionId == activeConnection?.id && dir == currentPath) {
                    openDir(dir, showSpinner = false)
                }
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
        client = NasClient(connection)
        openDir(store.state.value.lastPaths[connection.id] ?: "/")
    }

    private fun closeClient() {
        val old = client ?: return
        client = null
        scope.launch { old.close() }
    }

    // ---------- Browsing ----------

    fun openDir(path: String, showSpinner: Boolean = true) {
        val c = client ?: return
        loadJob?.cancel()
        if (path != currentPath) entries = emptyList()
        currentPath = path
        browseError = null
        if (showSpinner) loading = true
        store.update { it.copy(lastPaths = it.lastPaths + (c.connection.id to path)) }
        loadJob = scope.launch {
            try {
                val list = c.list(path)
                if (currentPath == path) entries = list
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
        val parent = RemotePath.parent(currentPath) ?: return false
        openDir(parent)
        return true
    }

    fun createFolder(name: String) {
        val c = client ?: return
        val clean = name.trim().replace("/", "-")
        if (clean.isEmpty()) return
        scope.launch {
            try {
                c.makeDirectory(RemotePath.join(currentPath, clean))
                refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _messages.tryEmit("Ordner konnte nicht erstellt werden: ${e.toUserMessage()}")
            }
        }
    }

    fun delete(entry: RemoteEntry) {
        val c = client ?: return
        scope.launch {
            try {
                c.delete(entry.path, entry.isDirectory)
                refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val hint = if (entry.isDirectory) " (Nur leere Ordner können gelöscht werden.)" else ""
                _messages.tryEmit("Löschen fehlgeschlagen: ${e.toUserMessage()}$hint")
            }
        }
    }

    fun rename(entry: RemoteEntry, newName: String) {
        val c = client ?: return
        val clean = newName.trim().replace("/", "-")
        if (clean.isEmpty() || clean == entry.name) return
        scope.launch {
            try {
                c.rename(entry.path, RemotePath.join(RemotePath.parent(entry.path) ?: "/", clean))
                refresh()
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

    fun receiveShare(sources: List<LocalSource>) {
        if (sources.isNotEmpty()) pendingShare = sources
    }

    fun uploadShareHere() {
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
