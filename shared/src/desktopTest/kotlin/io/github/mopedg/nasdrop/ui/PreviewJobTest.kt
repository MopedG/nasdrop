package io.github.mopedg.nasdrop.ui

import io.github.mopedg.nasdrop.core.DownloadTarget
import io.github.mopedg.nasdrop.core.FtpsSession
import io.github.mopedg.nasdrop.core.NasConnection
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.RemoteEntry
import io.github.mopedg.nasdrop.core.SecureStorage
import io.github.mopedg.nasdrop.core.TransferKind
import io.github.mopedg.nasdrop.core.TransferStatus
import io.github.mopedg.nasdrop.core.UntrustedCertificateException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Vorschauen laden" against the local test server (skipped without NASDROP_TEST_PORT/ROOT). */
class PreviewJobTest {
    private val port = System.getenv("NASDROP_TEST_PORT")?.toIntOrNull()
    private val root = System.getenv("NASDROP_TEST_ROOT")?.let(::File)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val cache: File = Files.createTempDirectory("nasdrop-previews").toFile()

    @AfterTest
    fun tearDown() {
        scope.cancel()
        cache.deleteRecursively()
    }

    @Test
    fun loadsPreviewsOfAFolderAndItsSubfolders() = runBlocking {
        if (port == null || root == null) return@runBlocking
        File(root, "Vorschau/Urlaub").mkdirs()
        ImageIO.write(BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB), "jpg", File(root, "Vorschau/a.jpg"))
        ImageIO.write(BufferedImage(400, 300, BufferedImage.TYPE_INT_RGB), "png", File(root, "Vorschau/Urlaub/b.png"))
        File(root, "Vorschau/Urlaub/notizen.txt").writeText("keine Vorschau")

        val base = NasConnection("t", "Test", "localhost", port, "nasdrop", "geheim")
        val pin = try {
            FtpsSession.open(base).close()
            null
        } catch (e: UntrustedCertificateException) {
            e.info.sha256
        }
        val saved = """{"connections":[{"id":"t","name":"Test","host":"localhost","port":$port,
            "username":"nasdrop","password":"geheim","pinnedCertSha256":"$pin"}],"selectedId":"t"}"""
        val services = object : PlatformServices {
            override val secureStorage = object : SecureStorage {
                override fun load() = saved
                override fun save(data: String) = Unit
            }
            override val cacheDir = cache
            override fun createDownloadTarget(fileName: String): DownloadTarget = error("not used")
            override fun openLocalFile(file: File, displayName: String) = Unit
        }
        val state = AppState(services, scope)
        val folder = RemoteEntry("Vorschau", "/Vorschau", isDirectory = true, size = -1, modifiedMillis = null)
        state.loadPreviews(listOf(folder))

        val done = withTimeout(60_000) {
            state.transfers.items.first { l -> l.any { it.kind == TransferKind.PREVIEWS && !it.status.isActive } }
        }.single { it.kind == TransferKind.PREVIEWS }
        assertEquals(TransferStatus.DONE, done.status, done.message)
        assertEquals(2, done.totalBytes)

        val stored = FtpsSession.open(base.copy(pinnedCertSha256 = pin)).use { s ->
            (s.list("/Vorschau") + s.list("/Vorschau/Urlaub")).filterNot { it.isDirectory }
        }
        val byName = stored.associateBy { it.name }
        assertTrue(state.thumbnails.isStored("t", byName.getValue("a.jpg")))
        assertTrue(state.thumbnails.isStored("t", byName.getValue("b.png")))
        assertFalse(state.thumbnails.isStored("t", byName.getValue("notizen.txt")))
        // The stored previews are real pictures.
        assertTrue(state.thumbnails.load("t", byName.getValue("a.jpg")) != null)
    }
}
