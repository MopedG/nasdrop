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

    private val pin by lazy {
        try {
            FtpsSession.open(NasConnection("t", "T", "localhost", port!!, "nasdrop", "geheim")).close()
            null
        } catch (e: UntrustedCertificateException) {
            e.info.sha256
        }
    }

    private fun newState(port: Int, visible: List<String>): AppState {
        val saved = """{"connections":[{"id":"t","name":"Test","host":"localhost","port":$port,
            "username":"nasdrop","password":"geheim","pinnedCertSha256":"$pin",
            "visibleFolders":[${visible.joinToString(",") { "\"$it\"" }}]}],"selectedId":"t"}"""
        return AppState(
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
    }

    @Test
    fun renameMoveAndDeleteKeepVisibleFoldersInStep() = runBlocking {
        if (port == null || root == null) return@runBlocking
        File(root, "Platte/A/Sub").mkdirs()
        File(root, "Platte/A/Sub/x.txt").writeText("x")
        File(root, "Platte/B").mkdirs()
        File(root, "Platte/B/y.txt").writeText("y")
        val state = newState(port, listOf("/Platte/A", "/Platte/B"))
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

    @Test
    fun moveContentsEmptiesAndDeletesTheFolder() = runBlocking {
        if (port == null || root == null) return@runBlocking
        File(root, "Disk/Ziel").mkdirs()
        File(root, "Disk/Ziel/.nomedia").writeText("")
        File(root, "Disk/Alt/Unter").mkdirs()
        File(root, "Disk/Alt/Unter/u.jpg").writeText("u")
        File(root, "Disk/Alt/a.jpg").writeText("a")
        File(root, "Disk/Alt/.nomedia").writeText("")
        // Same name as the folder itself, moved up into the parent.
        File(root, "Disk/Doppelt/Doppelt").mkdirs()
        File(root, "Disk/Doppelt/Doppelt/d.txt").writeText("d")
        File(root, "Disk/Doppelt/e.txt").writeText("e")
        // A clash: the folder must stay.
        File(root, "Disk/Konflikt").mkdirs()
        File(root, "Disk/Konflikt/a.jpg").writeText("other")
        File(root, "Disk/Konflikt/k.txt").writeText("k")
        val state = newState(port, listOf("/Disk"))

        state.moveContents(dir("/Disk/Alt"), "/Disk/Ziel")
        until("Alt deleted") { !File(root, "Disk/Alt").exists() }
        assertTrue(File(root, "Disk/Ziel/a.jpg").exists())
        assertTrue(File(root, "Disk/Ziel/Unter/u.jpg").exists())

        state.moveContents(dir("/Disk/Doppelt"), "/Disk")
        until("Doppelt flattened") { File(root, "Disk/e.txt").exists() }
        until("inner folder in place") { File(root, "Disk/Doppelt/d.txt").exists() }
        assertFalse(File(root, "Disk/.Doppelt.nasdrop-move").exists())

        state.moveContents(dir("/Disk/Konflikt"), "/Disk/Ziel")
        until("k moved") { File(root, "Disk/Ziel/k.txt").exists() }
        delay(500)
        assertTrue(File(root, "Disk/Konflikt/a.jpg").exists())
        assertEquals("a", File(root, "Disk/Ziel/a.jpg").readText())
    }

    @Test
    fun lastKnownContentsShowAtOnceAndWhenOffline() = runBlocking {
        if (port == null || root == null) return@runBlocking
        File(root, "Cache/Ordner").mkdirs()
        File(root, "Cache/Ordner/bild.jpg").writeText("b")
        val online = newState(port, listOf("/Cache/Ordner"))
        until("listed") { online.entries.map { it.name } == listOf("bild.jpg") }
        until("saved") { File(cache, ".listings/t.json").exists() }

        // Next start, server unreachable: the folder shows right away, with a note.
        val offline = newState(1, listOf("/Cache/Ordner"))
        assertEquals(listOf("bild.jpg"), offline.entries.map { it.name })
        until("error noted") { offline.browseError != null }
        assertEquals(listOf("bild.jpg"), offline.entries.map { it.name })
    }
}
