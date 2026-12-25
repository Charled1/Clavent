package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1: average-hash perceptual sameness for screenshot dedup (ADR-0056). */
class PerceptualHashTest {
    private fun solid(
        gray: Int,
        width: Int = 64,
        height: Int = 64,
    ): IntArray {
        val argb = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        return IntArray(width * height) { argb }
    }

    private fun split(
        splitX: Int,
        width: Int = 64,
        height: Int = 64,
    ): IntArray =
        IntArray(width * height) { index ->
            val x = index % width
            val gray = if (x < splitX) 0 else 255
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }

    private fun hash(
        pixels: IntArray,
        width: Int = 64,
        height: Int = 64,
    ) = PerceptualHash.fromPixels(pixels, width, height)

    @Test fun `identical images hash equal and are the same`() {
        val a = hash(solid(90))
        val b = hash(solid(90))
        assertEquals(a, b)
        assertEquals(0, PerceptualHash.distance(a, b))
        assertTrue(PerceptualHash.isSame(a, b))
    }

    @Test fun `solid black and solid white differ by mean luminance`() {
        val black = hash(solid(0))
        val white = hash(solid(255))
        assertEquals(0, black.meanLuminance)
        assertEquals(255, white.meanLuminance)
        assertFalse(PerceptualHash.isSame(black, white))
    }

    @Test fun `mean luminance tolerance is eight steps`() {
        assertTrue(PerceptualHash.isSame(hash(solid(128)), hash(solid(136))))
        assertFalse(PerceptualHash.isSame(hash(solid(128)), hash(solid(137))))
    }

    @Test fun `one pixel column shift stays perceptually the same`() {
        val a = hash(split(32))
        val b = hash(split(33))
        assertTrue(PerceptualHash.isSame(a, b))
    }

    @Test fun `inverted pattern is not the same`() {
        val a = hash(split(32))
        val inverted = hash(split(32).map { pixel -> pixel xor 0xFFFFFF }.toIntArray())
        assertEquals(64, PerceptualHash.distance(a, inverted))
        assertFalse(PerceptualHash.isSame(a, inverted))
    }

    @Test fun `bad geometry is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { PerceptualHash.fromPixels(IntArray(7 * 64), 7, 64) }
        assertThrows(IllegalArgumentException::class.java) { PerceptualHash.fromPixels(IntArray(10), 64, 64) }
    }
}
