package io.github.mopedg.nasdrop.desktop

import com.sun.jna.platform.win32.Crypt32Util
import io.github.mopedg.nasdrop.core.DownloadTarget
import io.github.mopedg.nasdrop.core.LocalSource
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.SecureStorage
import java.awt.Desktop
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.concurrent.thread

private val isWindows = System.getProperty("os.name").lowercase().contains("win")

class DesktopServices : PlatformServices {

    private val appDir: File = if (isWindows) {
        File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "NasDrop")
    } else {
        File(System.getProperty("user.home"), ".config/nasdrop")
    }.apply { mkdirs() }

    override val secureStorage: SecureStorage = FileStorage(File(appDir, "state.bin"))

    override val cacheDir: File = File(System.getProperty("java.io.tmpdir"), "nasdrop-open")

    override fun createDownloadTarget(fileName: String): DownloadTarget = FolderDownload(downloadsDir(), fileName)

    override fun openLocalFile(file: File, displayName: String) {
        thread(name = "open-file", isDaemon = true) {
            runCatching { Desktop.getDesktop().open(file) }
        }
    }

    private fun downloadsDir(): File {
        val home = System.getProperty("user.home")
        return listOf(File(home, "Downloads"), File(home, "Download")).firstOrNull { it.isDirectory } ?: File(home)
    }
}

class FileSource(private val file: File) : LocalSource {
    override val name: String = file.name
    override val size: Long = file.length()
    override val modifiedMillis: Long? = file.lastModified().takeIf { it > 0 }
    override fun open(): InputStream = file.inputStream()
}

private class FolderDownload(private val folder: File, private val fileName: String) : DownloadTarget {
    private var target: File? = null
    private val part get() = File(folder, ".$fileName.nasdrop-part")

    override val description: String get() = target?.parentFile?.path ?: folder.path

    override fun openOutput(): OutputStream = FileOutputStream(part)

    override fun complete() {
        var candidate = File(folder, fileName)
        var n = 1
        val dot = fileName.lastIndexOf('.')
        while (candidate.exists()) {
            candidate = if (dot > 0) {
                File(folder, "${fileName.substring(0, dot)} ($n)${fileName.substring(dot)}")
            } else {
                File(folder, "$fileName ($n)")
            }
            n++
        }
        if (!part.renameTo(candidate)) throw java.io.IOException("Datei konnte nicht gespeichert werden")
        target = candidate
    }

    override fun abort() {
        part.delete()
    }
}

/**
 * Windows: encrypted with DPAPI (bound to the Windows user account).
 * Other systems (development only): Base64 in a file readable only by the user.
 */
private class FileStorage(private val file: File) : SecureStorage {
    override fun load(): String? {
        if (!file.exists()) return null
        return runCatching {
            val bytes = file.readBytes()
            val plain = if (isWindows) Crypt32Util.cryptUnprotectData(bytes) else Base64.getDecoder().decode(bytes)
            String(plain, Charsets.UTF_8)
        }.getOrNull()
    }

    override fun save(data: String) {
        val plain = data.toByteArray(Charsets.UTF_8)
        val bytes = if (isWindows) Crypt32Util.cryptProtectData(plain) else Base64.getEncoder().encode(plain)
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(bytes)
        if (!isWindows) {
            runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
