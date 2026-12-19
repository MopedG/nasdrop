package io.github.mopedg.nasdrop.ui

import io.github.mopedg.nasdrop.core.DownloadTarget
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.SecureStorage
import io.github.mopedg.nasdrop.core.UntrustedCertificateException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Renaming, moving and deleting the picked ("visible") folders keeps that list right. Needs the test server. */
class PickedFolderTest {
    private val port = System.getenv("NASDROP_TEST_PORT")?.toIntOrNull()
    private val root = System.getenv("NASDROP_TEST_ROOT")?.let(::File)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache: File = Files.createTempDirectory("nasdrop-picked").toFile()

    @AfterTest
    fun tearDown() {
        scope.cancel()
        cache.deleteRecursively()
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        withTimeout(20_000) { while (!check()) delay(100) }
        assertTrue(check(), what)
    }

    private fun dir(path: String) = RemoteEntry(path.substringAfterLast('/'), path, isDirectory = true, size = -1, modifiedMillis = null)

    @Test
    fun renameMoveAndDeleteKeepVisibleFoldersInStep() = runBlocking {
        if (port == null || root == null) return@runBlocking
        File(root, "Platte/A/Sub").mkdirs()
        File(root, "Platte/A/Sub/x.txt").writeText("x")
        File(root, "Platte/B").mkdirs()
        File(root, "Platte/B/y.txt").writeText("y")

        val pin = try {
            FtpsSession.open(NasConnection("t", "T", "localhost", port, "nasdrop", "geheim")).close()
            null
        } catch (e: UntrustedCertificateException) {
            e.info.sha256
        }
        val saved = """{"connections":[{"id":"t","name":"Test","host":"localhost","port":$port,
            "username":"nasdrop","password":"geheim","pinnedCertSha256":"$pin",
            "visibleFolders":["/Platte/A","/Platte/B"]}],"selectedId":"t"}"""
        val state = AppState(
            object : PlatformServices {
                override val secureStorage = object : SecureStorage {
                    override fun load() = saved
                    override fun save(data: String) = Unit
                }
                override val cacheDir = cache
                override fun createDownloadTarget(fileName: String): DownloadTarget = error("not used")
                override fun openLocalFile(file: File, displayName: String) = Unit
            },
            scope,
        )
        fun visible() = state.store.find("t")!!.visibleFolders

        state.rename(dir("/Platte/A"), "A2")
        until("renamed picked folder stays visible") { visible() == listOf("/Platte/A2", "/Platte/B") }
        assertTrue(File(root, "Platte/A2/Sub/x.txt").exists())

        // Moved up out of the visible folders: becomes visible itself.
        state.move(listOf(dir("/Platte/A2/Sub")), "/Platte")
        until("moved folder added") { "/Platte/Sub" in visible() }
        assertTrue(File(root, "Platte/Sub/x.txt").exists())

        state.delete(listOf(dir("/Platte/B")))
        until("deleted picked folder removed") { "/Platte/B" !in visible() }
        assertFalse(File(root, "Platte/B").exists())
        assertEquals(listOf("/Platte/A2", "/Platte/Sub"), visible())
    }
}
