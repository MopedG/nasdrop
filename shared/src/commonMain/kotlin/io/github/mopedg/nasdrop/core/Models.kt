package io.github.mopedg.nasdrop.core

import kotlinx.serialization.Serializable
import java.io.InputStream
import java.io.OutputStream

/** One FRITZ!Box (or other FTPS server) the user has added. */
@Serializable
data class NasConnection(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = 21,
    val username: String,
    val password: String,
    /** SHA-256 of a self-signed certificate the user confirmed ("trust on first use"). */
    val pinnedCertSha256: String? = null,
    /** Folders shown in the app; empty = the whole drive. See [FolderScope]. */
    val visibleFolders: List<String> = emptyList(),
) {
    val scope: FolderScope get() = FolderScope(visibleFolders)
}

@Serializable
data class RemoteEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    val modifiedMillis: Long?,
)

/** A local file that should be uploaded (a content Uri on Android, a File on desktop). */
interface LocalSource {
    val name: String

    /** Size in bytes, or -1 if unknown. */
    val size: Long

    /** When the file was taken or last changed; kept on the drive if the server allows it. */
    val modifiedMillis: Long? get() = null
    fun open(): InputStream
}

/** Where a downloaded file is written to. May be opened again after [abort] for a retry. */
interface DownloadTarget {
    /** Human readable location, e.g. "Downloads/NasDrop". */
    val description: String
    fun openOutput(): OutputStream
    fun complete()
    fun abort()
}

/** Things the shared code needs from the platform it runs on. */
interface PlatformServices {
    val secureStorage: SecureStorage
    val cacheDir: java.io.File

    /** Small preview pictures; may be deleted by the system at any time. */
    val thumbnailDir: java.io.File get() = java.io.File(cacheDir.parentFile ?: cacheDir, "nasdrop-thumbs")

    /** Last known folder contents, shown while a folder loads; may be deleted by the system. */
    val listingDir: java.io.File get() = java.io.File(cacheDir, ".listings")
    fun createDownloadTarget(fileName: String): DownloadTarget
    fun openLocalFile(file: java.io.File, displayName: String)
    fun onTransfersActiveChanged(active: Boolean) {}
}

/** Stores a small string encrypted with a platform key (Android Keystore, Windows DPAPI). */
interface SecureStorage {
    fun load(): String?
    fun save(data: String)
}
