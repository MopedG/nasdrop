package io.github.mopedg.nasdrop.core

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExifTest {
    private val thumb = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte())

    /** JPEG start + APP1/EXIF with orientation in IFD0 and an embedded thumbnail in IFD1. */
    private fun jpeg(little: Boolean, orientation: Int, withThumb: Boolean = true): ByteArray {
        val t = ByteArrayOutputStream()
        fun u16(v: Int) = if (little) { t.write(v and 0xFF); t.write(v shr 8 and 0xFF) } else { t.write(v shr 8 and 0xFF); t.write(v and 0xFF) }
        fun u32(v: Int) = if (little) { u16(v and 0xFFFF); u16(v ushr 16) } else { u16(v ushr 16); u16(v and 0xFFFF) }
        t.write((if (little) "II" else "MM").toByteArray()); u16(42); u32(8)
        // IFD0 at 8: 1 entry
        u16(1); u16(0x0112); u16(3); u32(1); u16(orientation); u16(0)
        val ifd1 = 8 + 2 + 12 + 4
        u32(if (withThumb) ifd1 else 0)
        // IFD1: 2 entries, then thumbnail data
        val data = ifd1 + 2 + 2 * 12 + 4
        u16(2)
        u16(0x0201); u16(4); u32(1); u32(data)
        u16(0x0202); u16(4); u32(1); u32(thumb.size)
        u32(0)
        t.write(thumb)
        val tiff = t.toByteArray()

        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0)) // tiny APP0 before APP1
        val len = 2 + 6 + tiff.size
        out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()))
        out.write("Exif\u0000\u0000".toByteArray(Charsets.ISO_8859_1))
        out.write(tiff)
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0, 2))
        out.write(ByteArray(1000))
        return out.toByteArray()
    }

    @Test
    fun readsThumbnailAndOrientationLittleEndian() {
        val info = Exif.parse(jpeg(little = true, orientation = 6))
        assertEquals(6, info.orientation)
        assertContentEquals(thumb, info.thumbnail)
    }

    @Test
    fun readsBigEndian() {
        val info = Exif.parse(jpeg(little = false, orientation = 8))
        assertEquals(8, info.orientation)
        assertContentEquals(thumb, info.thumbnail)
    }

    @Test
    fun noThumbnail() {
        val info = Exif.parse(jpeg(little = true, orientation = 3, withThumb = false))
        assertEquals(3, info.orientation)
        assertNull(info.thumbnail)
    }

    @Test
    fun truncatedOrBrokenInputNeverThrows() {
        val full = jpeg(little = true, orientation = 6)
        for (n in 0..full.size step 7) Exif.parse(full.copyOf(n))
        assertNull(Exif.parse(full.copyOf(60)).thumbnail)
        assertNull(Exif.parse(ByteArray(500) { 0xFF.toByte() }).thumbnail)
        assertNull(Exif.parse("kein jpeg".toByteArray()).thumbnail)
    }
}
