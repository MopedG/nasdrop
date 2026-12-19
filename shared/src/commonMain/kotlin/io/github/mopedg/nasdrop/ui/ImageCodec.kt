package io.github.mopedg.nasdrop.ui

import androidx.compose.ui.graphics.ImageBitmap
import java.io.File

/** Whether this platform can draw the first page of a PDF (Android yes, desktop not yet). */
internal expect val canRenderPdf: Boolean

/**
 * Decodes an image, applies the EXIF rotation, shrinks it to fit [maxSize] pixels and encodes it
 * as a small JPEG. Null if the format can't be decoded here (e.g. HEIC on desktop).
 */
internal expect fun makeThumbnail(encoded: ByteArray, exifOrientation: Int, maxSize: Int): ByteArray?

/** First page of a PDF as a small JPEG, or null. */
internal expect fun pdfThumbnail(file: File, maxSize: Int): ByteArray?

internal expect fun decodeImage(encoded: ByteArray): ImageBitmap?
