package io.github.mopedg.nasdrop.android

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import io.github.mopedg.nasdrop.core.DownloadTarget
import io.github.mopedg.nasdrop.core.LocalSource
import io.github.mopedg.nasdrop.core.PlatformServices
import io.github.mopedg.nasdrop.core.SecureStorage
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidServices(private val context: Context) : PlatformServices {

    override val secureStorage: SecureStorage = KeystoreStorage(File(context.filesDir, "state.bin"))

    override val cacheDir: File = File(context.cacheDir, "open")

    override val thumbnailDir: File = File(context.cacheDir, "thumbs")
    override val listingDir: File = File(context.cacheDir, "listings")

    override fun createDownloadTarget(fileName: String): DownloadTarget = MediaStoreDownload(context, fileName)

    override fun openLocalFile(file: File, displayName: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val mime = mimeTypeOf(displayName)
        // No createChooser: that dialog never offers "Immer", so the user would have to pick an app
        // every time. The plain intent opens the default app, or asks once with "Nur diesmal/Immer".
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if ((mime.startsWith("image/") || mime.startsWith("video/")) && !hasDefaultApp(view)) {
            galleryPackage(view)?.let { view.setPackage(it) }
        }
        ContextCompat.getMainExecutor(context).execute {
            try {
                context.startActivity(view)
            } catch (_: Exception) {
                Toast.makeText(context, "Keine App zum Öffnen von „$displayName“ gefunden.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** True if the user already picked an app with "Immer" for this kind of file. */
    private fun hasDefaultApp(view: Intent): Boolean {
        val resolved = context.packageManager.resolveActivity(view, PackageManager.MATCH_DEFAULT_ONLY) ?: return false
        // Without a default the system's "open with" dialog (package "android") is returned.
        return resolved.activityInfo.packageName != "android"
    }

    /** The phone's own gallery app, if it can show this file. */
    private fun galleryPackage(view: Intent): String? {
        val pm = context.packageManager
        val gallery = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        val pkg = pm.resolveActivity(gallery, 0)?.activityInfo?.packageName ?: return null
        if (pkg == "android") return null
        val canShow = pm.queryIntentActivities(Intent(view).setPackage(pkg), 0).isNotEmpty()
        return if (canShow) pkg else null
    }

    override fun onTransfersActiveChanged(active: Boolean) {
        if (active) TransferService.start(context)
    }
}

fun mimeTypeOf(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
}

/** A file picked or shared on Android, read through the ContentResolver. */
class UriSource(
    private val context: Context,
    private val uri: Uri,
    override val name: String,
    override val size: Long,
    override val modifiedMillis: Long? = null,
) : LocalSource {
    override fun open(): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw IOException("Datei „$name“ kann nicht gelesen werden")

    companion object {
        fun from(context: Context, uri: Uri): UriSource {
            var name: String? = null
            var size = -1L
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                    ?.use { c ->
                        if (c.moveToFirst()) {
                            val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val s = c.getColumnIndex(OpenableColumns.SIZE)
                            if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                            if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                        }
                    }
            }
            return UriSource(context, uri, (name ?: fallbackName(context, uri)).replace('/', '_'), size, dateOf(context, uri))
        }

        /**
         * When the photo was taken, else when the file was last changed. Which column exists depends on
         * the app that shared the file (photo picker, gallery, file manager), so each is tried alone.
         */
        private fun dateOf(context: Context, uri: Uri): Long? {
            fun read(column: String, scale: Long): Long? = runCatching {
                context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { c ->
                    val i = c.getColumnIndex(column)
                    if (c.moveToFirst() && i >= 0 && !c.isNull(i)) c.getLong(i) * scale else null
                }
            }.getOrNull()?.takeIf { it > 0 }
            return read(MediaStore.MediaColumns.DATE_TAKEN, 1)
                ?: read(DocumentsContract.Document.COLUMN_LAST_MODIFIED, 1)
                ?: read(MediaStore.MediaColumns.DATE_MODIFIED, 1000)
        }

        /** Used when the sharing app does not tell us the file name, e.g. "NasDrop_20261213_144210_123.jpg". */
        private fun fallbackName(context: Context, uri: Uri): String {
            val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", java.util.Locale.ROOT).format(java.util.Date())
            return "NasDrop_$stamp" + (ext?.let { ".$it" } ?: "")
        }
    }
}

/** Saves into the public "Download/NasDrop" folder, visible in the Files app. */
private class MediaStoreDownload(private val context: Context, private val fileName: String) : DownloadTarget {
    private var uri: Uri? = null

    override val description = "Downloads/NasDrop"

    override fun openOutput(): OutputStream {
        val resolver = context.contentResolver
        val target = uri ?: resolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeTypeOf(fileName))
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NasDrop")
                put(MediaStore.Downloads.IS_PENDING, 1)
            },
        ) ?: throw IOException("Download-Ordner nicht verfügbar")
        uri = target
        return resolver.openOutputStream(target, "wt") ?: throw IOException("Download-Ordner nicht beschreibbar")
    }

    override fun complete() {
        val target = uri ?: return
        context.contentResolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    }

    override fun abort() {
        uri?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        uri = null
    }
}

/** AES-GCM with a key that never leaves the Android Keystore. File layout: 12 byte IV + ciphertext. */
private class KeystoreStorage(private val file: File) : SecureStorage {

    override fun load(): String? {
        if (!file.exists()) return null
        return runCatching {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_SIZE))
            String(cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE), Charsets.UTF_8)
        }.getOrNull()
    }

    override fun save(data: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.iv + cipher.doFinal(data.toByteArray(Charsets.UTF_8))
        val tmp = File(file.path + ".tmp")
        tmp.writeBytes(encrypted)
        if (!tmp.renameTo(file)) {
            file.writeBytes(encrypted)
            tmp.delete()
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "nasdrop-state"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
