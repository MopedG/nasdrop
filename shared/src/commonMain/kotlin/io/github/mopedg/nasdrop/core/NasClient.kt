package io.github.mopedg.nasdrop.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTPConnectionClosedException
import java.io.EOFException
import java.io.IOException
import java.net.SocketException

/**
 * Keeps one connection open for browsing and quick operations (list, mkdir, rename).
 * Reconnects transparently if the FritzBox closed the idle connection.
 *
 * Slow operations (deleting folders) must not run here: everything queues behind the open command.
 * Those run in [TransferManager] on their own connection.
 */
class NasClient(val connection: NasConnection, private val replyTimeoutMs: Int = FtpsSession.REPLY_TIMEOUT_MS) {
    private val mutex = Mutex()
    private var session: FtpsSession? = null
    private var lastUsed = 0L

    suspend fun list(path: String) = run { it.list(path) }
    suspend fun makeDirectory(path: String) = run { it.makeDirectory(path) }
    suspend fun rename(from: String, to: String) = run { it.rename(from, to) }

    /** Like [list], but with hidden files (".nomedia", unfinished uploads) too. */
    suspend fun listIncludingHidden(path: String) = run { it.list(path, includeHidden = true) }
    suspend fun delete(path: String, isDirectory: Boolean) = run { it.delete(path, isDirectory) }

    suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            session?.close()
            session = null
        }
    }

    private suspend fun <T> run(block: (FtpsSession) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            session?.let { existing ->
                // Unused for a while (app in the background, phone on mobile data): check quickly that
                // the connection still works instead of waiting for the reply timeout on a dead one.
                if (System.currentTimeMillis() - lastUsed > IDLE_CHECK_MS && !existing.isAlive()) {
                    existing.close()
                    session = null
                }
            }
            session?.let { existing ->
                try {
                    return@withLock block(existing).also { lastUsed = System.currentTimeMillis() }
                } catch (e: IOException) {
                    if (!e.isConnectionProblem()) throw e
                    existing.close()
                    session = null
                    // Only a connection the FritzBox closed while idle is worth a second try. If it
                    // stopped answering (timeout), trying again would just make the user wait twice.
                    if (!e.isStaleConnection()) throw e
                }
            }
            val fresh = FtpsSession.open(connection, replyTimeoutMs = replyTimeoutMs)
            session = fresh
            try {
                block(fresh).also { lastUsed = System.currentTimeMillis() }
            } catch (e: IOException) {
                if (e.isConnectionProblem()) {
                    fresh.close()
                    session = null
                }
                throw e
            }
        }
    }

    private companion object {
        const val IDLE_CHECK_MS = 30_000L
    }

    private fun IOException.isConnectionProblem() =
        this !is RemoteException && this !is LoginFailedException && this !is UntrustedCertificateException &&
            this !is DeleteFailedException

    private fun IOException.isStaleConnection() =
        this is FTPConnectionClosedException || this is SocketException || this is EOFException
}
