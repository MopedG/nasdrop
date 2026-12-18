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

/** The server answered with an FTP error code. 5xx codes are permanent, 4xx may be retried. */
class RemoteException(val code: Int, message: String) : IOException(message) {
    val permanent: Boolean get() = code >= 500
}

/**
 * One logged-in FTPS (explicit TLS) connection. Not thread safe: use from one thread at a time.
 */
class FtpsSession private constructor(private val ftp: FTPSClient) : Closeable {

    private val supportsMlsd = runCatching { ftp.hasFeature("MLST") }.getOrDefault(false)

    /** @param includePartFiles also return unfinished NasDrop uploads (needed to empty a folder). */
    fun list(path: String, includePartFiles: Boolean = false): List<RemoteEntry> {
        val files: Array<FTPFile> = if (supportsMlsd) {
            ftp.mlistDir(path)
        } else {
            if (!ftp.changeWorkingDirectory(path)) throw remoteError()
            ftp.listFiles()
        }
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw remoteError()
        return files.asSequence()
            .filterNotNull()
            .map { it to it.name.substringAfterLast('/') }
            .filter { (_, name) -> name.isNotEmpty() && name != "." && name != ".." }
            .filterNot { (_, name) -> !includePartFiles && name.endsWith(PART_SUFFIX) }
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

    /** Deletes a folder with everything in it. [onDeleted] gets the number of files removed so far. */
    fun deleteRecursively(path: String, onDeleted: (Int) -> Unit = {}): Int {
        var count = 0
        fun walk(dir: String) {
            for (entry in list(dir, includePartFiles = true)) {
                if (entry.isDirectory) {
                    walk(entry.path)
                } else {
                    delete(entry.path, isDirectory = false)
                    onDeleted(++count)
                }
            }
            delete(dir, isDirectory = true)
        }
        walk(path)
        return count
    }

    fun deleteQuietly(path: String) {
        runCatching { ftp.deleteFile(path) }
    }

    fun rename(from: String, to: String) {
        if (!ftp.rename(from, to)) throw remoteError()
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

    override fun close() {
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

        /** Connects, does the TLS handshake and logs in. Blocking. */
        fun open(connection: NasConnection): FtpsSession {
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
                defaultTimeout = 30_000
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
                ftp.soTimeout = 60_000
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
                return FtpsSession(ftp)
            } catch (e: Exception) {
                runCatching { ftp.disconnect() }
                throw e
            }
        }
    }
}
