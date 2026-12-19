package io.github.mopedg.nasdrop.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max

internal actual val canRenderPdf: Boolean = true

internal actual fun makeThumbnail(encoded: ByteArray, exifOrientation: Int, maxSize: Int): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSize && bounds.outHeight / (sample * 2) >= maxSize) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: return null
    scaleRotateEncode(bitmap, exifOrientation, maxSize)
}.getOrNull()

internal actual fun pdfThumbnail(file: File, maxSize: Int): ByteArray? = runCatching {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        val renderer = PdfRenderer(fd)
        try {
            if (renderer.pageCount == 0) return null
            val page = renderer.openPage(0)
            try {
                val scale = maxSize.toFloat() / max(page.width, page.height)
                val bitmap = Bitmap.createBitmap(
                    max(1, (page.width * scale).toInt()),
                    max(1, (page.height * scale).toInt()),
                    Bitmap.Config.ARGB_8888,
                )
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                encode(bitmap)
            } finally {
                page.close()
            }
        } finally {
            renderer.close()
        }
    }
}.getOrNull()

internal actual fun decodeImage(encoded: ByteArray): ImageBitmap? =
    runCatching { BitmapFactory.decodeByteArray(encoded, 0, encoded.size)?.asImageBitmap() }.getOrNull()

private fun scaleRotateEncode(src: Bitmap, orientation: Int, maxSize: Int): ByteArray {
    val scale = minOf(1f, maxSize.toFloat() / max(src.width, src.height))
    val matrix = Matrix().apply {
        postScale(scale, scale)
        when (orientation) {
            3 -> postRotate(180f)
            6 -> postRotate(90f)
            8 -> postRotate(270f)
        }
    }
    return encode(Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true))
}

private fun encode(bitmap: Bitmap): ByteArray =
    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 82, it) }.toByteArray()
