package io.github.mopedg.nasdrop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import io.github.mopedg.nasdrop.core.Exif
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.RemoteException
import io.github.mopedg.nasdrop.core.TransferManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

enum class PreviewKind { JPEG, IMAGE, PDF, NONE }

fun previewKind(entry: RemoteEntry): PreviewKind {
    if (entry.isDirectory) return PreviewKind.NONE
    return when (entry.name.substringAfterLast('.', "").lowercase()) {
        "jpg", "jpeg" -> PreviewKind.JPEG
        "png", "webp", "gif", "bmp", "heic", "heif" -> PreviewKind.IMAGE
        "pdf" -> if (canRenderPdf) PreviewKind.PDF else PreviewKind.NONE
        else -> PreviewKind.NONE
    }
}

/**
 * Loads small preview pictures over [CONNECTIONS] separate FTPS connections and keeps them in memory
 * and on disk so every preview is fetched only once.
 *
 * - JPEG: only the first [HEAD_BYTES] are read for the preview the camera embedded. Without one,
 *   small files are downloaded completely.
 * - other images: downloaded completely up to [FULL_IMAGE_LIMIT].
 * - PDF: downloaded up to [PDF_LIMIT] into the "open" cache (so opening it later is instant) and
 *   the first page is drawn.
 * Videos and other files get no preview.
 */
class ThumbnailLoader(
    private val dir: File,
    private val connectionFor: (String) -> NasConnection?,
    private val transfers: TransferManager,
) {
    /** One preview connection; opened when first needed. */
    private class Slot {
        val mutex = Mutex()
        var session: FtpsSession? = null
        var connection: NasConnection? = null
        var lastUsed = 0L

        fun session(wanted: NasConnection): FtpsSession {
            val existing = session
            if (existing != null && connection == wanted) {
                if (System.currentTimeMillis() - lastUsed < IDLE_CHECK_MS || existing.isAlive()) return existing
            }
            close()
            return FtpsSession.open(wanted).also {
                session = it
                connection = wanted
            }
        }

        fun close() {
            session?.close()
            session = null
            connection = null
        }
    }

    private val slots = List(CONNECTIONS) { Slot() }
    private val freeSlots = Channel<Slot>(CONNECTIONS).apply { slots.forEach { trySend(it) } }

    private val memory = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > MEMORY_ENTRIES
    }

    /** Grows when previews were stored in the background, so visible tiles look again. */
    var generation by mutableIntStateOf(0)
        private set
    private var lastBump = 0L

    /** Failed this session (e.g. network); not retried until the app restarts. */
    private val failed = HashSet<String>()

    fun cached(connectionId: String, entry: RemoteEntry): ImageBitmap? =
        synchronized(memory) { memory[key(connectionId, entry)] }

    suspend fun load(connectionId: String, entry: RemoteEntry): ImageBitmap? {
        if (previewKind(entry) == PreviewKind.NONE) return null
        val key = key(connectionId, entry)
        synchronized(memory) { memory[key] }?.let { return it }
        return withContext(Dispatchers.IO) {
            fromDisk(key)?.let { return@withContext it }
            if (File(dir, "$key.none").exists()) return@withContext null
            val slot = freeSlots.receive()
            try {
                slot.mutex.withLock { loadWith(slot, connectionId, entry, key) }
            } finally {
                freeSlots.trySend(slot)
            }
        }
    }

    private fun loadWith(slot: Slot, connectionId: String, entry: RemoteEntry, key: String): ImageBitmap? {
                fromDisk(key)?.let { return it }
                if (synchronized(failed) { key in failed }) return null
                val bytes = try {
                    fetch(connectionId, entry) { slot.session(it) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    slot.close()
                    synchronized(failed) { failed += key }
                    return null
                } finally {
                    slot.lastUsed = System.currentTimeMillis()
                }
                dir.mkdirs()
                if (bytes == null) {
                    File(dir, "$key.none").createNewFile()
                    return null
                }
                val tmp = File(dir, "$key.jpg.tmp${slot.hashCode()}")
                tmp.writeBytes(bytes)
                tmp.renameTo(File(dir, "$key.jpg"))
                return remember(key, bytes)
    }

    suspend fun close() = withContext(Dispatchers.IO) { slots.forEach { it.mutex.withLock { it.close() } } }

    /** Whether a preview (or the knowledge that there is none) is already stored. */
    fun isStored(connectionId: String, entry: RemoteEntry): Boolean {
        val key = key(connectionId, entry)
        return File(dir, "$key.jpg").exists() || File(dir, "$key.none").exists()
    }

    /**
     * Creates and stores the preview of [entry] using [session] (a background job's connection).
     * Blocking. Connection problems are thrown so the job can retry; a file the server refuses or
     * that can't be decoded is skipped.
     */
    fun prefetch(session: FtpsSession, connectionId: String, entry: RemoteEntry) {
        if (previewKind(entry) == PreviewKind.NONE || isStored(connectionId, entry)) return
        val key = key(connectionId, entry)
        val bytes = try {
            fetch(connectionId, entry) { session }
        } catch (e: RemoteException) {
            return
        }
        dir.mkdirs()
        if (bytes == null) {
            File(dir, "$key.none").createNewFile()
        } else {
            val tmp = File(dir, "$key.jpg.tmp")
            tmp.writeBytes(bytes)
            tmp.renameTo(File(dir, "$key.jpg"))
        }
        synchronized(failed) { failed -= key }
        val now = System.currentTimeMillis()
        if (now - lastBump > 1000) {
            lastBump = now
            generation++
        }
    }

    /** Lets visible tiles pick up what a background job stored last. */
    fun refreshVisible() {
        generation++
    }

    private fun fromDisk(key: String): ImageBitmap? {
        val file = File(dir, "$key.jpg")
        if (!file.exists()) return null
        return remember(key, file.readBytes())
    }

    private fun remember(key: String, bytes: ByteArray): ImageBitmap? {
        val bitmap = decodeImage(bytes) ?: return null
        synchronized(memory) { memory[key] = bitmap }
        return bitmap
    }

    private fun fetch(connectionId: String, entry: RemoteEntry, session: (NasConnection) -> FtpsSession): ByteArray? {
        val connection = connectionFor(connectionId) ?: return null
        return when (previewKind(entry)) {
            PreviewKind.JPEG -> {
                val head = session(connection).readHead(entry.path, HEAD_BYTES)
                val exif = Exif.parse(head)
                exif.thumbnail?.let { makeThumbnail(it, exif.orientation, MAX_SIZE) }
                    ?: wholeImage(session(connection), entry, head)?.let { makeThumbnail(it, Exif.parse(it).orientation, MAX_SIZE) }
            }
            PreviewKind.IMAGE -> wholeImage(session(connection), entry, null)?.let { makeThumbnail(it, Exif.ORIENTATION_NORMAL, MAX_SIZE) }
            PreviewKind.PDF -> {
                if (entry.size !in 1..PDF_LIMIT) return null
                val file = transfers.openCacheFile(connectionId, entry)
                if (!transfers.isCached(file, entry)) {
                    file.parentFile?.mkdirs()
                    val tmp = File(file.path + ".part")
                    FileOutputStream(tmp).use { session(connection).download(entry.path, it) {} }
                    file.delete()
                    if (!tmp.renameTo(file)) throw IOException("PDF konnte nicht zwischengespeichert werden")
                    entry.modifiedMillis?.let { file.setLastModified(it) }
                }
                pdfThumbnail(file, MAX_SIZE)
            }
            PreviewKind.NONE -> null
        }
    }

    /** The whole file if it is small enough; [head] is reused when it already holds everything. */
    private fun wholeImage(session: FtpsSession, entry: RemoteEntry, head: ByteArray?): ByteArray? {
        if (entry.size !in 1..FULL_IMAGE_LIMIT) return null
        if (head != null && head.size.toLong() >= entry.size) return head
        return session.readHead(entry.path, entry.size.toInt() + 1)
    }


    private fun key(connectionId: String, entry: RemoteEntry): String {
        val raw = "$connectionId|${entry.path}|${entry.size}|${entry.modifiedMillis}"
        return MessageDigest.getInstance("SHA-1").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Previews load over this many connections at once. */
        const val CONNECTIONS = 2
        private const val IDLE_CHECK_MS = 30_000L
        const val MAX_SIZE = 320
        const val HEAD_BYTES = 128 * 1024
        const val FULL_IMAGE_LIMIT = 4L * 1024 * 1024
        const val PDF_LIMIT = 8L * 1024 * 1024
        private const val MEMORY_ENTRIES = 120
    }
}
