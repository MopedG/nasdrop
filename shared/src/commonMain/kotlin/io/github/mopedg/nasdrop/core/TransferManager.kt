package io.github.mopedg.nasdrop.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class TransferKind {
    UPLOAD, DOWNLOAD, OPEN,

    /** Deleting a file or a whole folder. [Transfer.doneBytes] counts deleted files, there are no bytes. */
    DELETE,

    /** Loading preview pictures of a folder ahead of time. Done/total count files, not bytes. */
    PREVIEWS,
}

/** Kinds whose done/total are counts of files instead of bytes. */
val TransferKind.countsFiles: Boolean get() = this == TransferKind.DELETE || this == TransferKind.PREVIEWS

enum class TransferStatus {
    QUEUED, RUNNING, WAITING_RETRY, DONE, FAILED, CANCELLED;

    val isActive get() = this == QUEUED || this == RUNNING || this == WAITING_RETRY
}

data class Transfer(
    val id: Long,
    val kind: TransferKind,
    val connectionId: String,
    val name: String,
    /** Upload: target folder. Download/Open/Delete: remote path of the file or folder. */
    val remotePath: String,
    val totalBytes: Long,
    val doneBytes: Long = 0,
    val status: TransferStatus = TransferStatus.QUEUED,
    val message: String? = null,
    /** Delete: whether a folder is removed. */
    val isDirectory: Boolean = false,
) {
    val progress: Float? get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null

    /** Delete: number of files removed so far. */
    val filesDeleted: Int get() = if (kind == TransferKind.DELETE) doneBytes.toInt() else 0
}

private class TransferCancelled : RuntimeException()

/**
 * Runs uploads, downloads and deletes: one queue each, each on its own connection, so the three run
 * side by side while jobs of the same kind wait their turn. Failed jobs are retried with backoff;
 * uploads continue where they stopped, deletes continue with what is left.
 *
 * Uploads are written to a hidden ".name.nasdrop-part" file first and renamed at the end,
 * so a half-finished upload never looks like a complete file on the NAS.
 */
class TransferManager(
    private val scope: CoroutineScope,
    private val services: PlatformServices,
    private val connectionFor: (String) -> NasConnection?,
    private val notify: (String) -> Unit,
) {
    private val _items = MutableStateFlow<List<Transfer>>(emptyList())
    val items: StateFlow<List<Transfer>> = _items.asStateFlow()
    val hasActive = items.map { list -> list.any { it.status.isActive } }.distinctUntilChanged()

    /** Called (on a background thread) after an upload into [dir] finished or something in [dir] was deleted. */
    var onRemoteChanged: ((connectionId: String, dir: String) -> Unit)? = null

    /** Called (on a background thread) after [path] was deleted. */
    var onDeleted: ((connectionId: String, path: String) -> Unit)? = null

    private sealed interface Spec {
        class Upload(val source: LocalSource, val dir: String) : Spec {
            @Volatile
            var finalName: String? = null
        }

        class Download(val remotePath: String, val target: DownloadTarget) : Spec
        class Open(val remotePath: String, val file: File, val modifiedMillis: Long?) : Spec
        /** Work defined by the caller; must be safe to run again after an interruption. */
        class Job(val work: (FtpsSession, report: (done: Long, total: Long) -> Unit) -> String?) : Spec

        class Delete(val remotePath: String, val isDirectory: Boolean) : Spec {
            /** Files deleted by earlier attempts. */
            @Volatile
            var deletedBefore = 0

            @Volatile
            var attempted = false

            /** The file being deleted when the connection broke; it may be gone without us being told. */
            @Volatile
            var inFlight: String? = null
        }
    }

    private val specs = ConcurrentHashMap<Long, Spec>()
    private val cancelled: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val ids = AtomicLong(1)
    private val uploadQueue = Channel<Long>(Channel.UNLIMITED)
    private val downloadQueue = Channel<Long>(Channel.UNLIMITED)
    private val deleteQueue = Channel<Long>(Channel.UNLIMITED)
    private val jobQueue = Channel<Long>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) { worker(uploadQueue) }
        scope.launch(Dispatchers.IO) { worker(downloadQueue) }
        scope.launch(Dispatchers.IO) { worker(deleteQueue) }
        scope.launch(Dispatchers.IO) { worker(jobQueue) }
        scope.launch { hasActive.collect { services.onTransfersActiveChanged(it) } }
    }

    fun enqueueUploads(connectionId: String, dir: String, sources: List<LocalSource>) {
        for (source in sources) {
            add(
                Transfer(ids.getAndIncrement(), TransferKind.UPLOAD, connectionId, source.name, dir, source.size),
                Spec.Upload(source, dir),
                uploadQueue,
            )
        }
    }

    fun enqueueDownload(connectionId: String, entry: RemoteEntry) {
        add(
            Transfer(ids.getAndIncrement(), TransferKind.DOWNLOAD, connectionId, entry.name, entry.path, entry.size),
            Spec.Download(entry.path, services.createDownloadTarget(entry.name)),
            downloadQueue,
        )
    }

    /** Queues deleting [entry] (a folder with everything in it). Returns false if it is already queued. */
    fun enqueueDelete(connectionId: String, entry: RemoteEntry): Boolean {
        val already = _items.value.any {
            it.kind == TransferKind.DELETE && it.status.isActive && it.connectionId == connectionId &&
                (entry.path == it.remotePath || entry.path.startsWith(it.remotePath.trimEnd('/') + "/"))
        }
        if (already) return false
        add(
            Transfer(
                ids.getAndIncrement(), TransferKind.DELETE, connectionId, entry.name, entry.path,
                totalBytes = -1, isDirectory = entry.isDirectory,
            ),
            Spec.Delete(entry.path, entry.isDirectory),
            deleteQueue,
        )
        return true
    }

    /**
     * Queues background work of [kind] (e.g. loading previews) on its own connection. [work] reports
     * progress and returns a message for the user, or null. Returns false if a job for [remotePath]
     * is already queued.
     */
    fun enqueueJob(
        connectionId: String,
        kind: TransferKind,
        name: String,
        remotePath: String,
        work: (FtpsSession, report: (done: Long, total: Long) -> Unit) -> String?,
    ): Boolean {
        val already = _items.value.any {
            it.kind == kind && it.status.isActive && it.connectionId == connectionId && it.remotePath == remotePath
        }
        if (already) return false
        add(
            Transfer(ids.getAndIncrement(), kind, connectionId, name, remotePath, totalBytes = -1, isDirectory = true),
            Spec.Job(work),
            jobQueue,
        )
        return true
    }

    /** Where a file opened from the NAS is kept, so opening it again needs no download. */
    fun openCacheFile(connectionId: String, entry: RemoteEntry): File =
        File(File(services.cacheDir, "%08x".format((connectionId + entry.path).hashCode())), entry.name)

    fun isCached(file: File, entry: RemoteEntry): Boolean =
        file.exists() && file.length() == entry.size &&
            (entry.modifiedMillis == null || file.lastModified() == entry.modifiedMillis)

    fun enqueueOpen(connectionId: String, entry: RemoteEntry) {
        val file = openCacheFile(connectionId, entry)
        val cached = isCached(file, entry)
        if (cached) {
            services.openLocalFile(file, entry.name)
            return
        }
        add(
            Transfer(ids.getAndIncrement(), TransferKind.OPEN, connectionId, entry.name, entry.path, entry.size),
            Spec.Open(entry.path, file, entry.modifiedMillis),
            downloadQueue,
        )
    }

    fun cancel(id: Long) {
        cancelled += id
        _items.update { list ->
            list.map {
                if (it.id == id && (it.status == TransferStatus.QUEUED || it.status == TransferStatus.WAITING_RETRY)) {
                    it.copy(status = TransferStatus.CANCELLED, message = null)
                } else {
                    it
                }
            }
        }
    }

    fun retry(id: Long) {
        val t = _items.value.firstOrNull { it.id == id } ?: return
        if (t.status != TransferStatus.FAILED) return
        cancelled -= id
        update(id) { it.copy(status = TransferStatus.QUEUED, message = null) }
        when (t.kind) {
            TransferKind.UPLOAD -> uploadQueue
            TransferKind.DELETE -> deleteQueue
            TransferKind.PREVIEWS -> jobQueue
            else -> downloadQueue
        }.trySend(id)
    }

    fun clearFinished() {
        val finished = _items.value.filterNot { it.status.isActive }.map { it.id }.toSet()
        finished.forEach { specs.remove(it); cancelled.remove(it) }
        _items.update { list -> list.filter { it.id !in finished } }
    }

    private fun add(transfer: Transfer, spec: Spec, queue: Channel<Long>) {
        specs[transfer.id] = spec
        _items.update { it + transfer }
        queue.trySend(transfer.id)
    }

    private fun update(id: Long, transform: (Transfer) -> Transfer) {
        _items.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun current(id: Long) = _items.value.firstOrNull { it.id == id }

    private suspend fun worker(queue: Channel<Long>) {
        var session: FtpsSession? = null
        var sessionConnection: NasConnection? = null

        for (id in queue) {
            val transfer = current(id) ?: continue
            if (transfer.status == TransferStatus.CANCELLED || id in cancelled) continue
            val spec = specs[id] ?: continue
            val connection = connectionFor(transfer.connectionId)
            if (connection == null) {
                update(id) { it.copy(status = TransferStatus.FAILED, message = "Verbindung wurde entfernt.") }
                continue
            }

            var attempt = 0
            while (true) {
                val doneBefore = current(id)?.doneBytes ?: 0
                update(id) { it.copy(status = TransferStatus.RUNNING, message = null) }
                try {
                    if (session == null || sessionConnection != connection) {
                        session?.close()
                        session = FtpsSession.open(connection)
                        sessionConnection = connection
                    }
                    execute(session, current(id) ?: break, spec, progressReporter(id))
                    update(id) { it.copy(status = TransferStatus.DONE, doneBytes = maxOf(it.doneBytes, it.totalBytes)) }
                    break
                } catch (e: TransferCancelled) {
                    session?.close()
                    session = null
                    cleanupAfterGiveUp(spec)
                    update(id) { it.copy(status = TransferStatus.CANCELLED, message = null) }
                    break
                } catch (e: Exception) {
                    session?.close()
                    session = null
                    // A job that got further than last time (e.g. a big folder delete the FritzBox keeps
                    // interrupting) gets the full number of retries again.
                    if ((current(id)?.doneBytes ?: 0) > doneBefore) attempt = 0
                    // A refused delete gets one more try on a fresh connection: after a dropped connection
                    // the server may answer for something that is already gone.
                    val retryable = e.isTransient() || (spec is Spec.Delete && e is DeleteFailedException && attempt == 0)
                    if (!retryable || attempt >= RETRY_DELAYS_SECONDS.size) {
                        cleanupAfterGiveUp(spec)
                        update(id) { it.copy(status = TransferStatus.FAILED, message = e.toUserMessage()) }
                        break
                    }
                    val wait = RETRY_DELAYS_SECONDS[attempt++]
                    update(id) {
                        it.copy(
                            status = TransferStatus.WAITING_RETRY,
                            message = "${e.toUserMessage()} Neuer Versuch in $wait s …",
                        )
                    }
                    delay(wait * 1000L)
                    if (id in cancelled) {
                        cleanupAfterGiveUp(spec)
                        update(id) { it.copy(status = TransferStatus.CANCELLED, message = null) }
                        break
                    }
                }
            }
        }
    }

    private fun progressReporter(id: Long): (Long) -> Unit {
        var lastUpdate = 0L
        return { bytes ->
            if (id in cancelled) throw TransferCancelled()
            val now = System.currentTimeMillis()
            if (now - lastUpdate > 250) {
                lastUpdate = now
                update(id) { it.copy(doneBytes = bytes) }
            }
        }
    }

    private fun execute(session: FtpsSession, t: Transfer, spec: Spec, progress: (Long) -> Unit) {
        when (spec) {
            is Spec.Upload -> upload(session, t, spec, progress)
            is Spec.Download -> {
                spec.target.openOutput().use { out -> session.download(spec.remotePath, out, progress) }
                spec.target.complete()
                notify("„${t.name}“ gespeichert in ${spec.target.description}")
            }
            is Spec.Delete -> delete(session, t, spec, progress)
            is Spec.Job -> {
                var last = 0L
                val message = spec.work(session) { done, total ->
                    if (t.id in cancelled) throw TransferCancelled()
                    val now = System.currentTimeMillis()
                    if (now - last > 250 || done >= total) {
                        last = now
                        update(t.id) { it.copy(doneBytes = done, totalBytes = total) }
                    }
                }
                message?.let(notify)
            }
            is Spec.Open -> {
                spec.file.parentFile?.mkdirs()
                val tmp = File(spec.file.path + ".part")
                FileOutputStream(tmp).use { out -> session.download(spec.remotePath, out, progress) }
                spec.file.delete()
                if (!tmp.renameTo(spec.file)) throw IOException("Datei konnte nicht gespeichert werden")
                spec.modifiedMillis?.let { spec.file.setLastModified(it) }
                services.openLocalFile(spec.file, t.name)
            }
        }
    }

    private fun upload(session: FtpsSession, t: Transfer, spec: Spec.Upload, progress: (Long) -> Unit) {
        val fresh = spec.finalName == null
        val finalName = spec.finalName ?: run {
            val taken = session.list(spec.dir).map { it.name }.toHashSet()
            RemotePath.uniqueName(spec.source.name, taken).also { name ->
                spec.finalName = name
                update(t.id) { it.copy(name = name) }
            }
        }
        val partPath = RemotePath.join(spec.dir, ".$finalName${FtpsSession.PART_SUFFIX}")

        var offset = if (fresh) {
            session.deleteQuietly(partPath)
            0L
        } else {
            session.sizeOrNull(partPath) ?: 0L
        }
        if (t.totalBytes in 0 until offset) {
            session.deleteQuietly(partPath)
            offset = 0L
        }

        spec.source.open().use { input ->
            input.skipFully(offset)
            progress(offset)
            session.upload(input, partPath, append = offset > 0) { n -> progress(offset + n) }
        }
        if (t.totalBytes >= 0) {
            val uploaded = session.sizeOrNull(partPath)
            if (uploaded != null && uploaded != t.totalBytes) {
                throw IOException("Hochgeladene Größe passt nicht ($uploaded von ${t.totalBytes} Bytes)")
            }
        }
        val finalPath = RemotePath.join(spec.dir, finalName)
        session.rename(partPath, finalPath)
        // Keep the photo's own date, so sorting by date works (otherwise it's the upload time).
        spec.source.modifiedMillis?.takeIf { it > 0 }?.let { session.setModified(finalPath, it) }
        onRemoteChanged?.invoke(t.connectionId, spec.dir)
    }

    private fun delete(session: FtpsSession, t: Transfer, spec: Spec.Delete, progress: (Long) -> Unit) {
        val retry = spec.attempted
        spec.attempted = true
        // A retry after a lost connection: the last step may have worked without us hearing about it.
        spec.inFlight?.let { if (retry && !session.exists(it)) spec.deletedBefore++ }
        spec.inFlight = null
        val gone = retry && !session.exists(spec.remotePath)
        if (!gone) {
            if (spec.isDirectory) {
                val before = spec.deletedBefore
                try {
                    session.deleteRecursively(spec.remotePath, beforeDelete = { spec.inFlight = it }) { n ->
                        spec.inFlight = null
                        spec.deletedBefore = before + n
                        progress((before + n).toLong())
                    }
                } finally {
                    update(t.id) { it.copy(doneBytes = spec.deletedBefore.toLong()) }
                }
            } else {
                session.delete(spec.remotePath, isDirectory = false)
                spec.deletedBefore = 1
            }
        }
        val files = if (spec.isDirectory) spec.deletedBefore else 1
        update(t.id) { it.copy(doneBytes = files.toLong(), totalBytes = files.toLong()) }
        notify(
            if (spec.isDirectory) {
                "Ordner „${t.name}“ gelöscht" + if (files > 0) " ($files ${if (files == 1) "Datei" else "Dateien"})" else ""
            } else {
                "„${t.name}“ gelöscht"
            },
        )
        onDeleted?.invoke(t.connectionId, spec.remotePath)
        onRemoteChanged?.invoke(t.connectionId, RemotePath.parent(spec.remotePath) ?: "/")
    }

    private fun cleanupAfterGiveUp(spec: Spec) {
        when (spec) {
            is Spec.Download -> runCatching { spec.target.abort() }
            is Spec.Open -> runCatching { File(spec.file.path + ".part").delete() }
            is Spec.Upload -> Unit // the hidden part file stays; a retry can continue from it
            is Spec.Delete, is Spec.Job -> Unit
        }
    }

    private fun InputStream.skipFully(bytes: Long) {
        var remaining = bytes
        while (remaining > 0) {
            val skipped = skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else if (read() >= 0) {
                remaining--
            } else {
                throw IOException("Lokale Datei ist kürzer als erwartet")
            }
        }
    }

    private companion object {
        val RETRY_DELAYS_SECONDS = listOf(2, 5, 10, 20, 30, 30, 60, 60, 120, 120)
    }
}
