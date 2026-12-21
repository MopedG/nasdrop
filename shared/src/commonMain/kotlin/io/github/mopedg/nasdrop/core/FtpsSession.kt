package io.github.mopedg.nasdrop.core

import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Duration

class LoginFailedException(message: String) : IOException(message)

/** Deleting a folder stopped at [path]; tells the user which item could not be removed. */
class DeleteFailedException(val path: String, val isDirectory: Boolean, cause: RemoteException) :
    IOException("Could not delete $path: ${cause.message}", cause)

/** The server answered with an FTP error code. 5xx codes are permanent, 4xx may be retried. */
class RemoteException(val code: Int, message: String) : IOException(message) {
    val permanent: Boolean get() = code >= 500
}

/**
 * One logged-in FTPS (explicit TLS) connection. Not thread safe: use from one thread at a time.
 */
class FtpsSession private constructor(private val ftp: FTPSClient, useMlsd: Boolean, host: String) : Closeable {

    // Asked once per server (FEAT costs a round trip on every login otherwise).
    private val supportsMlsd = useMlsd && mlsdByHost.getOrPut(host) {
        runCatching { ftp.hasFeature("MLST") }.getOrDefault(false)
    }

    /**
     * Whether the connection still answers, within [timeoutMs]. A mobile network can drop an idle
     * connection without telling either side; the next real command would then wait for the full
     * reply timeout.
     */
    fun isAlive(timeoutMs: Int = 4_000): Boolean = try {
        val old = ftp.soTimeout
        ftp.soTimeout = timeoutMs
        try {
            ftp.sendNoOp()
        } finally {
            ftp.soTimeout = old
        }
    } catch (e: IOException) {
        false
    }

    /** null = not tried yet; whether the server understands "LIST -a" (show hidden files). */
    private var listHiddenWorks: Boolean? = null

    /**
     * @param includeHidden also return hidden files (names starting with "."), e.g. ".nomedia" or
     *   unfinished NasDrop uploads. Needed to empty a folder before deleting it.
     */
    fun list(path: String, includeHidden: Boolean = false): List<RemoteEntry> {
        val files: Array<FTPFile> = if (supportsMlsd) {
            ftp.mlistDir(path).also { if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw remoteError() }
        } else {
            listWithLegacyList(path)
        }
        return files.asSequence()
            .filterNotNull()
            .map { it to it.name.substringAfterLast('/') }
            .filter { (_, name) -> name.isNotEmpty() && name != "." && name != ".." }
            .filter { (_, name) -> includeHidden || !name.startsWith(".") }
            .map { (f, name) ->
                RemoteEntry(
                    name = name,
                    path = RemotePath.join(path, name),
                    isDirectory = f.isDirectory,
                    size = if (f.isDirectory) -1 else f.size,
                    modifiedMillis = f.timestamp?.timeInMillis,
                )
            }
            .sortedWith(
                compareByDescending<RemoteEntry> { it.isDirectory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
            .toList()
    }

    /**
     * Plain "LIST" hides dot files on many servers, and a folder that still contains them can't be
     * removed. Try "LIST -a" first; some servers read "-a" as a file name and answer with an error or
     * an empty list, so fall back to plain "LIST" then.
     */
    private fun listWithLegacyList(path: String): Array<FTPFile> {
        if (!ftp.changeWorkingDirectory(path)) throw remoteError()
        if (listHiddenWorks != false) {
            ftp.setListHiddenFiles(true)
            val withHidden = ftp.listFiles()
            val ok = FTPReply.isPositiveCompletion(ftp.replyCode)
            ftp.setListHiddenFiles(false)
            if (ok && (withHidden.isNotEmpty() || listHiddenWorks == true)) {
                listHiddenWorks = true
                return withHidden
            }
            if (ok) {
                // Empty answer: either the folder is empty or "-a" isn't understood. Plain LIST tells.
                val plain = ftp.listFiles()
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw remoteError()
                if (plain.isNotEmpty()) listHiddenWorks = false
                return plain
            }
            listHiddenWorks = false
        }
        val plain = ftp.listFiles()
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw remoteError()
        return plain
    }

    /**
     * Reads at most [maxBytes] from the start of a file and stops the transfer, e.g. to get the
     * preview picture that phone cameras embed at the start of every JPEG.
     */
    fun readHead(remotePath: String, maxBytes: Int): ByteArray {
        ftp.restartOffset = 0
        // A small receive window keeps the server from pushing megabytes we will throw away
        // (matters on mobile data). Only for this transfer.
        ftp.setReceieveDataSocketBufferSize(minOf(maxBytes, 64 * 1024))
        val input = try {
            ftp.retrieveFileStream(remotePath) ?: throw remoteError()
        } finally {
            ftp.setReceieveDataSocketBufferSize(-1)
        }
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 256 * 1024))
        var reachedEnd = false
        try {
            val buffer = ByteArray(16 * 1024)
            while (out.size() < maxBytes) {
                val n = input.read(buffer, 0, minOf(buffer.size, maxBytes - out.size()))
                if (n < 0) {
                    reachedEnd = true
                    break
                }
                out.write(buffer, 0, n)
            }
        } finally {
            runCatching { input.close() }
        }
        // Stopping early makes the server answer "426 transfer aborted" (or 226 if it had already sent
        // everything). Either way exactly one reply has to be read to keep the connection in sync.
        val ok = ftp.completePendingCommand()
        if (!ok && reachedEnd) throw remoteError()
        return out.toByteArray()
    }

    fun sizeOrNull(path: String): Long? {
        val code = ftp.sendCommand("SIZE", path)
        if (code != 213) return null
        return ftp.replyString.trim().substringAfter(' ').trim().toLongOrNull()
    }

    fun makeDirectory(path: String) {
        if (!ftp.makeDirectory(path)) throw remoteError()
    }

    fun delete(path: String, isDirectory: Boolean) {
        val ok = if (isDirectory) ftp.removeDirectory(path) else ftp.deleteFile(path)
        if (!ok) throw remoteError()
    }

    /**
     * Deletes a folder with everything in it. [onDeleted] gets the number of files removed so far;
     * [beforeDelete] gets each file just before it is deleted.
     */
    fun deleteRecursively(path: String, beforeDelete: (String) -> Unit = {}, onDeleted: (Int) -> Unit = {}): Int {
        var count = 0
        fun walk(dir: String) {
            val content = try {
                list(dir, includeHidden = true)
            } catch (e: RemoteException) {
                throw DeleteFailedException(dir, isDirectory = true, cause = e)
            }
            for (entry in content) {
                if (entry.isDirectory) {
                    walk(entry.path)
                } else {
                    beforeDelete(entry.path)
                    try {
                        delete(entry.path, isDirectory = false)
                    } catch (e: RemoteException) {
                        throw DeleteFailedException(entry.path, isDirectory = false, cause = e)
                    }
                    onDeleted(++count)
                }
            }
            try {
                delete(dir, isDirectory = true)
            } catch (e: RemoteException) {
                throw DeleteFailedException(dir, isDirectory = true, cause = e)
            }
        }
        walk(path)
        return count
    }

    /** Whether [path] (file or folder) is still there, judged from its parent folder's listing. */
    fun exists(path: String): Boolean {
        val parent = RemotePath.parent(path) ?: return true
        val name = RemotePath.name(path)
        return try {
            list(parent, includeHidden = true).any { it.name == name }
        } catch (e: RemoteException) {
            if (e.permanent) false else throw e
        }
    }

    fun deleteQuietly(path: String) {
        runCatching { ftp.deleteFile(path) }
    }

    fun rename(from: String, to: String) {
        if (!ftp.rename(from, to)) throw remoteError()
    }

    /** Sets the file date (MFMT). Servers without MFMT just keep the upload time; returns false then. */
    fun setModified(path: String, millis: Long): Boolean = try {
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(java.time.ZoneOffset.UTC)
            .format(java.time.Instant.ofEpochMilli(millis))
        ftp.setModificationTime(path, stamp)
    } catch (e: IOException) {
        // The file is already in place; a lost date is no reason to upload it again.
        false
    }

    /** Uploads [input] to [remotePath]; with [append] the bytes are added to an existing (partial) file. */
    fun upload(input: InputStream, remotePath: String, append: Boolean, onBytes: (Long) -> Unit) {
        val out = (if (append) ftp.appendFileStream(remotePath) else ftp.storeFileStream(remotePath))
            ?: throw remoteError()
        out.use { copy(input, it, onBytes) }
        if (!ftp.completePendingCommand()) throw remoteError()
    }

    fun download(remotePath: String, out: OutputStream, onBytes: (Long) -> Unit) {
        ftp.restartOffset = 0
        val input = ftp.retrieveFileStream(remotePath) ?: throw remoteError()
        input.use { copy(it, out, onBytes) }
        if (!ftp.completePendingCommand()) throw remoteError()
    }

    /** Says goodbye politely, but never waits long for a server that stopped answering. */
    override fun close() {
        runCatching { ftp.soTimeout = 3_000 }
        runCatching { if (ftp.isConnected) ftp.logout() }
        runCatching { ftp.disconnect() }
    }

    private fun remoteError(): IOException {
        val text = ftp.replyString?.trim().orEmpty()
        return RemoteException(ftp.replyCode, text.ifEmpty { "Fehlercode ${ftp.replyCode}" })
    }

    private fun copy(input: InputStream, out: OutputStream, onBytes: (Long) -> Unit) {
        val buffer = ByteArray(BUFFER_SIZE)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            total += n
            onBytes(total)
        }
        out.flush()
    }

    companion object {
        const val PART_SUFFIX = ".nasdrop-part"
        private const val BUFFER_SIZE = 128 * 1024
        private val mlsdByHost = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

        /** Connects, does the TLS handshake and logs in. Blocking. */
        /** How long to wait for the server's answer to a command before giving up. */
        const val REPLY_TIMEOUT_MS = 30_000

        /**
         * @param useMlsd false forces the old LIST command (for tests; servers without MLSD use it anyway).
         * @param replyTimeoutMs see [REPLY_TIMEOUT_MS]; shorter in tests.
         */
        fun open(connection: NasConnection, useMlsd: Boolean = true, replyTimeoutMs: Int = REPLY_TIMEOUT_MS): FtpsSession {
            val trust = PinningTrustManager(connection.host, connection.pinnedCertSha256)
            val ftp = FTPSClient("TLS", false).apply {
                setTrustManager(trust)
                // TLS 1.3 servers send session tickets after the handshake. We never read from an upload
                // data connection, so on close() the unread ticket makes the OS reset the connection and
                // the server drops the last few hundred KB (seen with Android's Conscrypt). TLS 1.2 has no
                // post-handshake messages.
                enabledProtocols = arrayOf("TLSv1.2")
                controlEncoding = "UTF-8"
                connectTimeout = 20_000
                defaultTimeout = replyTimeoutMs
                setDataTimeout(Duration.ofSeconds(60))
                setControlKeepAliveTimeout(Duration.ofSeconds(20))
                bufferSize = BUFFER_SIZE
            }
            try {
                ftp.connect(connection.host, connection.port)
            } catch (e: IOException) {
                runCatching { ftp.disconnect() }
                trust.rejected?.let { throw UntrustedCertificateException(CertificateInfo.of(it), e) }
                throw e
            }
            try {
                ftp.soTimeout = replyTimeoutMs
                if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                    throw RemoteException(ftp.replyCode, ftp.replyString.trim())
                }
                if (!ftp.login(connection.username, connection.password)) {
                    throw LoginFailedException(ftp.replyString?.trim().orEmpty())
                }
                ftp.execPBSZ(0)
                ftp.execPROT("P")
                ftp.enterLocalPassiveMode()
                if (!ftp.setFileType(FTP.BINARY_FILE_TYPE)) {
                    throw RemoteException(ftp.replyCode, ftp.replyString.trim())
                }
                runCatching { ftp.sendCommand("OPTS", "UTF8 ON") }
                return FtpsSession(ftp, useMlsd, "${connection.host}:${connection.port}")
            } catch (e: Exception) {
                runCatching { ftp.disconnect() }
                throw e
            }
        }
    }
}
