package io.github.mopedg.nasdrop.ui

import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ImageCodecDesktopTest {
    private fun jpeg(w: Int, h: Int): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_RGB), "jpg", it) }.toByteArray()

    @Test
    fun shrinksAndRotates() {
        val upright = decodeImage(assertNotNull(makeThumbnail(jpeg(1600, 1200), 1, 320)))!!
        assertEquals(320, upright.width)
        assertEquals(240, upright.height)
        val rotated = decodeImage(assertNotNull(makeThumbnail(jpeg(1600, 1200), 6, 320)))!!
        assertEquals(240, rotated.width)
        assertEquals(320, rotated.height)
    }

    @Test
    fun garbageGivesNull() {
        assertNull(makeThumbnail("kein bild".toByteArray(), 1, 320))
    }
}
