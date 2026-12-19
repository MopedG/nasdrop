package io.github.mopedg.nasdrop.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Runs against a local FTPS server (testserver/ftps_server.py) when NASDROP_TEST_PORT and
 * NASDROP_TEST_ROOT are set; otherwise the tests are skipped.
 */
class FtpsIntegrationTest {
    private val port = System.getenv("NASDROP_TEST_PORT")?.toIntOrNull()
    private val root = System.getenv("NASDROP_TEST_ROOT")?.let(::File)
    private lateinit var scope: CoroutineScope

    private fun base(pin: String? = null) = NasConnection(
        id = "test", name = "Test", host = "localhost", port = port ?: 0,
        username = "nasdrop", password = "geheim", pinnedCertSha256 = pin,
    )

    private fun pinned(): NasConnection {
        val e = assertFailsWith<UntrustedCertificateException> { FtpsSession.open(base()) }
        return base(e.info.sha256)
    }

    @BeforeTest
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @AfterTest
    fun tearDown() = scope.cancel()

    @Test
    fun unknownCertificateIsRejectedAndPinningWorks() {
        if (port == null) return
        val e = assertFailsWith<UntrustedCertificateException> { FtpsSession.open(base()) }
        assertEquals(64, e.info.sha256.length)
        FtpsSession.open(base(e.info.sha256)).use { it.list("/") }
        assertFailsWith<UntrustedCertificateException> { FtpsSession.open(base("00".repeat(32))) }
    }

    @Test
    fun wrongPasswordIsReported() {
        if (port == null) return
        assertFailsWith<LoginFailedException> { FtpsSession.open(pinned().copy(password = "falsch")) }
    }

    @Test
    fun browseCreateRenameDelete() {
        if (port == null) return
        FtpsSession.open(pinned()).use { s ->
            s.makeDirectory("/Ordner mit Ümläuten")
            s.upload(ByteArrayInputStream("hallo".toByteArray()), "/Ordner mit Ümläuten/a.txt", append = false) {}
            s.rename("/Ordner mit Ümläuten/a.txt", "/Ordner mit Ümläuten/b.txt")
            val list = s.list("/Ordner mit Ümläuten")
            assertEquals(listOf("b.txt"), list.map { it.name })
            assertEquals(5L, list.single().size)
            assertEquals(5L, s.sizeOrNull("/Ordner mit Ümläuten/b.txt"))
            s.delete("/Ordner mit Ümläuten/b.txt", false)
            s.delete("/Ordner mit Ümläuten", true)
            assertTrue(s.list("/").none { it.name == "Ordner mit Ümläuten" })
        }
    }

    @Test
    fun moveIntoAnotherFolderIsARename() {
        if (port == null) return
        File(root, "Quelle/Album").mkdirs()
        File(root, "Quelle/Album/bild.jpg").writeText("bild")
        File(root, "Quelle/foto.jpg").writeText("foto")
        File(root, "Ziel2").mkdirs()
        FtpsSession.open(pinned()).use { s ->
            s.rename("/Quelle/foto.jpg", "/Ziel2/foto.jpg")
            s.rename("/Quelle/Album", "/Ziel2/Album")
        }
        assertEquals("foto", File(root, "Ziel2/foto.jpg").readText())
        assertEquals("bild", File(root, "Ziel2/Album/bild.jpg").readText())
        assertEquals(0, File(root, "Quelle").list()!!.size)
    }

    @Test
    fun deletesFolderWithContents() {
        if (port == null) return
        File(root, "Weg/Unter/Tiefer").mkdirs()
        File(root, "Weg/a.txt").writeText("a")
        File(root, "Weg/Unter/b.txt").writeText("b")
        File(root, "Weg/Unter/Tiefer/.c.txt.nasdrop-part").writeText("halb")
        val files = FtpsSession.open(pinned()).use { it.deleteRecursively("/Weg") }
        assertEquals(3, files)
        assertTrue(!File(root, "Weg").exists())
    }

    @Test
    fun readHeadStopsEarlyAndKeepsTheConnectionUsable() {
        if (port == null) return
        val data = Random(3).nextBytes(5 * 1024 * 1024)
        File(root, "Kopf").mkdirs()
        File(root, "Kopf/gross.jpg").writeBytes(data)
        File(root, "Kopf/klein.jpg").writeBytes(data.copyOf(1000))
        FtpsSession.open(pinned()).use { s ->
            repeat(3) {
                assertContentEquals(data.copyOf(128 * 1024), s.readHead("/Kopf/gross.jpg", 128 * 1024))
                assertContentEquals(data.copyOf(1000), s.readHead("/Kopf/klein.jpg", 128 * 1024))
                assertEquals(listOf("gross.jpg", "klein.jpg"), s.list("/Kopf").map { it.name })
            }
        }
    }

    @Test
    fun hiddenFilesAreHiddenButDeletedWithTheFolder() {
        if (port == null) return
        for (mlsd in listOf(true, false)) {
            File(root, "Versteckt/Unter").mkdirs()
            File(root, "Versteckt/.nomedia").writeText("")
            File(root, "Versteckt/Unter/.DS_Store").writeText("x")
            File(root, "Versteckt/foto.jpg").writeText("y")
            FtpsSession.open(pinned(), useMlsd = mlsd).use { s ->
                assertEquals(listOf("Unter", "foto.jpg"), s.list("/Versteckt").map { it.name }, "mlsd=$mlsd")
                assertEquals(3, s.list("/Versteckt", includeHidden = true).size, "mlsd=$mlsd")
                assertEquals(3, s.deleteRecursively("/Versteckt"))
            }
            assertTrue(!File(root, "Versteckt").exists(), "mlsd=$mlsd")
        }
    }

    @Test
    fun failedDeleteNamesThePath() {
        if (port == null) return
        val e = assertFailsWith<DeleteFailedException> {
            FtpsSession.open(pinned()).use { it.deleteRecursively("/gibt-es-nicht") }
        }
        assertEquals("/gibt-es-nicht", e.path)
    }

    @Test
    fun stuckServerTimesOutOnceAndOtherConnectionsKeepWorking() = runBlocking {
        if (port == null || System.getenv("NASDROP_TEST_HANG") == null) return@runBlocking
        File(root, "Klemmt/Unter").mkdirs()
        File(root, "Klemmt/Unter/haengt.txt").writeText("x")
        val connection = pinned()

        val started = System.currentTimeMillis()
        val e = assertFailsWith<IOException> {
            FtpsSession.open(connection, replyTimeoutMs = 2_000).use { it.deleteRecursively("/Klemmt") }
        }
        val waited = System.currentTimeMillis() - started
        assertTrue(e is java.net.SocketTimeoutException || e.cause is java.net.SocketTimeoutException, e.toString())
        assertTrue(waited < 10_000, "waited $waited ms")

        // Browsing on another connection still works.
        val client = NasClient(connection, replyTimeoutMs = 2_000)
        assertTrue(client.list("/").any { it.name == "Klemmt" })
        client.close()
    }

    @Test
    fun uploadResumesAfterConnectionLossAndAvoidsNameClash() = runBlocking {
        if (port == null) return@runBlocking
        val connection = pinned()
        val data = Random(1).nextBytes(3 * 1024 * 1024 + 17)
        File(root, "Upload").mkdirs()
        File(root, "Upload/video.mp4").writeText("schon da")

        var opens = 0
        val flaky = object : LocalSource {
            override val name = "video.mp4"
            override val size = data.size.toLong()
            override fun open(): InputStream {
                opens++
                // First attempt dies after 1 MB, like a dropped mobile connection.
                return if (opens == 1) FailingStream(data, failAfter = 1024 * 1024) else ByteArrayInputStream(data)
            }
        }
        val manager = TransferManager(scope, FakeServices(), { connection }) {}
        manager.enqueueUploads(connection.id, "/Upload", listOf(flaky))
        val done = withTimeout(60_000) { manager.items.first { l -> l.isNotEmpty() && l.none { it.status.isActive } } }

        assertEquals(TransferStatus.DONE, done.single().status, done.single().message)
        assertEquals("video (1).mp4", done.single().name)
        assertContentEquals(data, File(root, "Upload/video (1).mp4").readBytes())
        assertEquals("schon da", File(root, "Upload/video.mp4").readText())
        assertTrue(File(root, "Upload").list()!!.none { it.endsWith(FtpsSession.PART_SUFFIX) })
        assertEquals(2, opens)
    }

    @Test
    fun bigDeleteSurvivesDroppedConnectionsAndRunsNextToUploads() = runBlocking {
        if (port == null) return@runBlocking
        val connection = pinned()
        for (sub in listOf("A", "B", "C")) {
            File(root, "Abbruch/$sub").mkdirs()
            repeat(40) { File(root, "Abbruch/$sub/bild$it.jpg").writeText("x") }
        }
        File(root, "Abbruch/.nomedia").writeText("")
        File(root, "Zweiter").mkdirs()
        File(root, "Zweiter/a.txt").writeText("a")
        File(root, "Ziel").mkdirs()

        val manager = TransferManager(scope, FakeServices(), { connection }) {}
        val entries = FtpsSession.open(connection).use { s -> s.list("/") }
        manager.enqueueDelete(connection.id, entries.single { it.name == "Abbruch" })
        // A second delete is queued behind the first; deleting it twice is refused.
        assertTrue(manager.enqueueDelete(connection.id, entries.single { it.name == "Zweiter" }))
        assertTrue(!manager.enqueueDelete(connection.id, entries.single { it.name == "Zweiter" }))
        // Uploads don't wait for the deletes.
        manager.enqueueUploads(connection.id, "/Ziel", listOf(bytesSource("neu.txt", "hallo".toByteArray())))

        val uploadDone = withTimeout(30_000) {
            manager.items.first { l -> l.any { it.kind == TransferKind.UPLOAD && it.status == TransferStatus.DONE } }
        }
        assertTrue(uploadDone.any { it.kind == TransferKind.DELETE && it.status.isActive }, "upload waited for the deletes")

        val done = withTimeout(120_000) { manager.items.first { l -> l.none { it.status.isActive } } }
        val deletes = done.filter { it.kind == TransferKind.DELETE }
        deletes.forEach { assertEquals(TransferStatus.DONE, it.status, it.message) }
        // 120 pictures + .nomedia; files whose confirmation was lost with the connection count too.
        assertEquals(121, deletes.first { it.name == "Abbruch" }.filesDeleted)
        assertTrue(!File(root, "Abbruch").exists())
        assertTrue(!File(root, "Zweiter").exists())
        assertEquals("hallo", File(root, "Ziel/neu.txt").readText())
    }

    @Test
    fun uploadKeepsTheFileDate() = runBlocking {
        if (port == null) return@runBlocking
        val connection = pinned()
        File(root, "Datum").mkdirs()
        val taken = 1_623_758_400_000L // 15.06.2021 12:00 UTC
        val manager = TransferManager(scope, FakeServices(), { connection }) {}
        val photo = object : LocalSource {
            override val name = "foto.jpg"
            override val size = 3L
            override val modifiedMillis = taken
            override fun open(): InputStream = ByteArrayInputStream("abc".toByteArray())
        }
        manager.enqueueUploads(connection.id, "/Datum", listOf(photo))
        withTimeout(30_000) { manager.items.first { l -> l.any { it.status == TransferStatus.DONE } } }
        assertEquals(taken, File(root, "Datum/foto.jpg").lastModified())
        val listed = FtpsSession.open(connection).use { it.list("/Datum") }.single()
        assertEquals(taken, listed.modifiedMillis)
    }

    private fun bytesSource(name: String, data: ByteArray) = object : LocalSource {
        override val name = name
        override val size = data.size.toLong()
        override fun open(): InputStream = ByteArrayInputStream(data)
    }

    @Test
    fun downloadWritesTarget() = runBlocking {
        if (port == null) return@runBlocking
        val connection = pinned()
        val data = Random(2).nextBytes(2 * 1024 * 1024)
        File(root, "Dokumente").mkdirs()
        File(root, "Dokumente/rechnung.pdf").writeBytes(data)

        val target = MemoryTarget()
        val services = FakeServices(target)
        val manager = TransferManager(scope, services, { connection }) {}
        val entry = FtpsSession.open(connection).use { s -> s.list("/Dokumente").single() }
        manager.enqueueDownload(connection.id, entry)
        val done = withTimeout(60_000) { manager.items.first { l -> l.isNotEmpty() && l.none { it.status.isActive } } }

        assertEquals(TransferStatus.DONE, done.single().status, done.single().message)
        assertTrue(target.completed)
        assertContentEquals(data, target.bytes.toByteArray())
    }

    private class FailingStream(data: ByteArray, private val failAfter: Int) : InputStream() {
        private val inner = ByteArrayInputStream(data)
        private var read = 0
        override fun read(): Int = check(1).let { inner.read().also { if (it >= 0) read++ } }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check(len)
            val n = inner.read(b, off, minOf(len, failAfter - read))
            if (n > 0) read += n
            return n
        }

        private fun check(len: Int) {
            if (read >= failAfter && len > 0) throw IOException("Verbindung verloren (simuliert)")
        }
    }

    private class MemoryTarget : DownloadTarget {
        var bytes = ByteArrayOutputStream()
        var completed = false
        override val description = "Speicher"
        override fun openOutput(): OutputStream = ByteArrayOutputStream().also { bytes = it }
        override fun complete() {
            completed = true
        }

        override fun abort() = Unit
    }

    private class FakeServices(private val target: DownloadTarget = MemoryTarget()) : PlatformServices {
        override val secureStorage = object : SecureStorage {
            override fun load(): String? = null
            override fun save(data: String) = Unit
        }
        override val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "nasdrop-test-cache")
        override fun createDownloadTarget(fileName: String) = target
        override fun openLocalFile(file: File, displayName: String) = Unit
    }
}
