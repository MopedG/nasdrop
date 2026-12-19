package io.github.mopedg.nasdrop.core

/** What we need from a JPEG's EXIF block: the embedded preview picture and the rotation. */
class ExifInfo(val thumbnail: ByteArray?, val orientation: Int)

/**
 * Minimal EXIF reader. Phone cameras store a small JPEG preview (IFD1) and the orientation (IFD0)
 * in the APP1 segment at the very start of the file, so the first ~128 KB are enough.
 * Works on truncated data; never throws.
 */
object Exif {
    const val ORIENTATION_NORMAL = 1

    fun parse(jpeg: ByteArray): ExifInfo {
        val none = ExifInfo(null, ORIENTATION_NORMAL)
        if (jpeg.size < 4 || jpeg.u8(0) != 0xFF || jpeg.u8(1) != 0xD8) return none
        var pos = 2
        while (pos + 4 <= jpeg.size) {
            if (jpeg.u8(pos) != 0xFF) return none
            val marker = jpeg.u8(pos + 1)
            if (marker == 0xFF) {
                pos++ // fill byte
                continue
            }
            if (marker == 0xDA || marker == 0xD9) return none // image data starts: no EXIF before it
            val length = (jpeg.u8(pos + 2) shl 8) or jpeg.u8(pos + 3)
            if (length < 2) return none
            val start = pos + 4
            val end = minOf(pos + 2 + length, jpeg.size)
            if (marker == 0xE1 && start + 6 <= end && String(jpeg, start, 6, Charsets.ISO_8859_1) == "Exif\u0000\u0000") {
                return runCatching { parseTiff(jpeg, start + 6, end) }.getOrDefault(none)
            }
            pos += 2 + length
        }
        return none
    }

    private fun parseTiff(b: ByteArray, tiff: Int, limit: Int): ExifInfo {
        val little = when (String(b, tiff, 2, Charsets.ISO_8859_1)) {
            "II" -> true
            "MM" -> false
            else -> return ExifInfo(null, ORIENTATION_NORMAL)
        }

        fun at(offset: Int, size: Int): Int {
            val p = tiff + offset
            if (offset < 0 || p + size > limit) throw IndexOutOfBoundsException()
            return p
        }

        fun u16(offset: Int): Int {
            val p = at(offset, 2)
            return if (little) b.u8(p) or (b.u8(p + 1) shl 8) else (b.u8(p) shl 8) or b.u8(p + 1)
        }

        fun u32(offset: Int): Long {
            val p = at(offset, 4)
            val v = if (little) {
                b.u8(p).toLong() or (b.u8(p + 1).toLong() shl 8) or (b.u8(p + 2).toLong() shl 16) or (b.u8(p + 3).toLong() shl 24)
            } else {
                (b.u8(p).toLong() shl 24) or (b.u8(p + 1).toLong() shl 16) or (b.u8(p + 2).toLong() shl 8) or b.u8(p + 3).toLong()
            }
            return v
        }

        val ifd0 = u32(4).toInt()
        val count0 = u16(ifd0)
        var orientation = ORIENTATION_NORMAL
        for (i in 0 until count0) {
            val entry = ifd0 + 2 + i * 12
            if (u16(entry) == 0x0112) orientation = u16(entry + 8)
        }
        if (orientation !in 1..8) orientation = ORIENTATION_NORMAL

        val thumbnail = runCatching {
            val ifd1 = u32(ifd0 + 2 + count0 * 12).toInt()
            if (ifd1 <= 0) return@runCatching null
            var offset = -1L
            var length = -1L
            for (i in 0 until u16(ifd1)) {
                val entry = ifd1 + 2 + i * 12
                when (u16(entry)) {
                    0x0201 -> offset = u32(entry + 8)
                    0x0202 -> length = u32(entry + 8)
                }
            }
            if (offset <= 0 || length <= 0 || length > Int.MAX_VALUE) return@runCatching null
            val p = at(offset.toInt(), length.toInt())
            if (b.u8(p) != 0xFF || b.u8(p + 1) != 0xD8) return@runCatching null
            b.copyOfRange(p, p + length.toInt())
        }.getOrNull()

        return ExifInfo(thumbnail, orientation)
    }

    private fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
}
