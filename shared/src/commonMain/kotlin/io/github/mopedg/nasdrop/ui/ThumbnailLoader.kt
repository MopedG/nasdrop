package io.github.mopedg.nasdrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import io.github.mopedg.nasdrop.core.Exif
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.TransferManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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
 * Loads small preview pictures over a separate FTPS connection, one at a time, and keeps them in
 * memory and on disk so every preview is fetched only once.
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
    private val mutex = Mutex()
    private var session: FtpsSession? = null
    private var sessionConnection: NasConnection? = null

    private val memory = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > MEMORY_ENTRIES
    }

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
            mutex.withLock {
                fromDisk(key)?.let { return@withLock it }
                if (synchronized(failed) { key in failed }) return@withLock null
                val bytes = try {
                    fetch(connectionId, entry)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    closeSession()
                    synchronized(failed) { failed += key }
                    return@withLock null
                }
                dir.mkdirs()
                if (bytes == null) {
                    File(dir, "$key.none").createNewFile()
                    return@withLock null
                }
                File(dir, "$key.jpg").writeBytes(bytes)
                remember(key, bytes)
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) { mutex.withLock { closeSession() } }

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

    private fun fetch(connectionId: String, entry: RemoteEntry): ByteArray? {
        val connection = connectionFor(connectionId) ?: return null
        return when (previewKind(entry)) {
            PreviewKind.JPEG -> {
                val head = session(connection).readHead(entry.path, HEAD_BYTES)
                val exif = Exif.parse(head)
                exif.thumbnail?.let { makeThumbnail(it, exif.orientation, MAX_SIZE) }
                    ?: wholeImage(connection, entry, head)?.let { makeThumbnail(it, Exif.parse(it).orientation, MAX_SIZE) }
            }
            PreviewKind.IMAGE -> wholeImage(connection, entry, null)?.let { makeThumbnail(it, Exif.ORIENTATION_NORMAL, MAX_SIZE) }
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
    private fun wholeImage(connection: NasConnection, entry: RemoteEntry, head: ByteArray?): ByteArray? {
        if (entry.size !in 1..FULL_IMAGE_LIMIT) return null
        if (head != null && head.size.toLong() >= entry.size) return head
        return session(connection).readHead(entry.path, entry.size.toInt() + 1)
    }

    private fun session(connection: NasConnection): FtpsSession {
        val existing = session
        if (existing != null && sessionConnection == connection) return existing
        closeSession()
        return FtpsSession.open(connection).also {
            session = it
            sessionConnection = connection
        }
    }

    private fun closeSession() {
        session?.close()
        session = null
        sessionConnection = null
    }

    private fun key(connectionId: String, entry: RemoteEntry): String {
        val raw = "$connectionId|${entry.path}|${entry.size}|${entry.modifiedMillis}"
        return MessageDigest.getInstance("SHA-1").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_SIZE = 320
        const val HEAD_BYTES = 128 * 1024
        const val FULL_IMAGE_LIMIT = 4L * 1024 * 1024
        const val PDF_LIMIT = 8L * 1024 * 1024
        private const val MEMORY_ENTRIES = 120
    }
}
