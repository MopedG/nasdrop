package io.github.mopedg.nasdrop.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Keeps one connection open for browsing and quick operations (list, mkdir, delete).
 * Reconnects transparently if the FritzBox closed the idle connection.
 */
class NasClient(val connection: NasConnection) {
    private val mutex = Mutex()
    private var session: FtpsSession? = null

    suspend fun list(path: String) = run { it.list(path) }
    suspend fun makeDirectory(path: String) = run { it.makeDirectory(path) }
    suspend fun delete(path: String, isDirectory: Boolean) = run { it.delete(path, isDirectory) }
    suspend fun deleteRecursively(path: String) = run { it.deleteRecursively(path) }
    suspend fun rename(from: String, to: String) = run { it.rename(from, to) }

    suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            session?.close()
            session = null
        }
    }

    private suspend fun <T> run(block: (FtpsSession) -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            session?.let { existing ->
                try {
                    return@withLock block(existing)
                } catch (e: IOException) {
                    if (!e.isConnectionProblem()) throw e
                    existing.close()
                    session = null
                }
            }
            val fresh = FtpsSession.open(connection)
            session = fresh
            try {
                block(fresh)
            } catch (e: IOException) {
                if (e.isConnectionProblem()) {
                    fresh.close()
                    session = null
                }
                throw e
            }
        }
    }

    private fun IOException.isConnectionProblem() =
        this !is RemoteException && this !is LoginFailedException && this !is UntrustedCertificateException &&
            this !is DeleteFailedException
}
