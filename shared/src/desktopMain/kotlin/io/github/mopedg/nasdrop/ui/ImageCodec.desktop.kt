package io.github.mopedg.nasdrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

internal actual val canRenderPdf: Boolean = false

internal actual fun makeThumbnail(encoded: ByteArray, exifOrientation: Int, maxSize: Int): ByteArray? = runCatching {
    val image = Image.makeFromEncoded(encoded)
    val scale = minOf(1f, maxSize.toFloat() / max(image.width, image.height))
    val w = (image.width * scale).roundToInt().coerceAtLeast(1)
    val h = (image.height * scale).roundToInt().coerceAtLeast(1)
    val sideways = exifOrientation == 6 || exifOrientation == 8
    val outW = if (sideways) h else w
    val outH = if (sideways) w else h
    val surface = Surface.makeRasterN32Premul(outW, outH)
    val canvas = surface.canvas
    when (exifOrientation) {
        3 -> { canvas.translate(outW.toFloat(), outH.toFloat()); canvas.rotate(180f) }
        6 -> { canvas.translate(outW.toFloat(), 0f); canvas.rotate(90f) }
        8 -> { canvas.translate(0f, outH.toFloat()); canvas.rotate(270f) }
    }
    canvas.drawImageRect(image, Rect.makeWH(w.toFloat(), h.toFloat()))
    surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, 82)?.bytes
}.getOrNull()

internal actual fun pdfThumbnail(file: File, maxSize: Int): ByteArray? = null

internal actual fun decodeImage(encoded: ByteArray): ImageBitmap? =
    runCatching { Image.makeFromEncoded(encoded).toComposeImageBitmap() }.getOrNull()
