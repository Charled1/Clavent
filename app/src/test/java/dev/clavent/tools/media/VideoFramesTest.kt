package dev.clavent.tools.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Pure frame math of `video_assemble` (ADR-0056 P3). */
class VideoFramesTest {
    @Test
    fun targetSizeCapsAndKeepsEven() {
        assertEquals(1280 to 640, VideoFrames.targetSize(2000, 1000))
        assertEquals(640 to 480, VideoFrames.targetSize(640, 480))
        assertEquals(640 to 480, VideoFrames.targetSize(641, 481))
        assertEquals(160 to 128, VideoFrames.targetSize(1, 1))
        // 120 rounds down to 112, then clamps to the 128 encoder minimum.
        assertEquals(160 to 128, VideoFrames.targetSize(160, 120))
    }

    @Test
    fun planRepeatsEachImagePerSecond() {
        val plan = VideoFrames.plan(inputCount = 3, secondsPerImage = 1.0, fps = 30)
        assertEquals(90, plan.size)
        assertEquals(0 to 0L, plan.first())
        assertEquals(1 to 1_000_000L, plan[30])
        assertEquals(2 to 2_966_666L, plan.last())
    }

    @Test
    fun planHalfSecondRepeatsFifteenFrames() {
        val plan = VideoFrames.plan(inputCount = 2, secondsPerImage = 0.5, fps = 30)
        assertEquals(30, plan.size)
        assertEquals(1 to 500_000L, plan[15])
    }

    @Test
    fun planWithMinimumDurationHoldsLastImage() {
        val plan = VideoFrames.plan(inputCount = 2, secondsPerImage = 0.5, fps = 30, minimumDurationSeconds = 1.2)
        assertEquals(36, plan.size)
        assertEquals(0 to 0L, plan.first())
        assertEquals(1 to 500_000L, plan[15])
        assertEquals(1 to 1_166_666L, plan.last())
    }

    @Test
    fun planRejectsBadInput() {
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.plan(0, 1.0) }
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.plan(1, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.plan(1, 1.0, fps = 0) }
    }

    private fun solid(
        argb: Int,
        count: Int = 4,
    ) = IntArray(count) { argb }

    @Test
    fun nv12RedPixelValues() {
        val out = VideoFrames.toNv12(solid(0xFFFF0000.toInt()), 2, 2)
        assertEquals(6, out.size)
        assertArrayEquals(byteArrayOf(82, 82, 82, 82, 90, -16), out) // Cr 240 as signed byte
    }

    @Test
    fun nv12BlackAndWhite() {
        val black = VideoFrames.toNv12(solid(0xFF000000.toInt()), 2, 2)
        assertArrayEquals(byteArrayOf(16, 16, 16, 16, -128, -128), black)
        val white = VideoFrames.toNv12(solid(0xFFFFFFFF.toInt()), 2, 2)
        assertArrayEquals(byteArrayOf(235.toByte(), 235.toByte(), 235.toByte(), 235.toByte(), -128, -128), white)
    }

    @Test
    fun i420SeparatesChromaPlanes() {
        val out = VideoFrames.toI420(solid(0xFFFF0000.toInt()), 2, 2)
        // Y plane (82 x4), then U plane (90), then V plane (240 as signed byte).
        assertArrayEquals(byteArrayOf(82, 82, 82, 82, 90, -16), out)
    }

    @Test
    fun conversionRejectsOddSizeAndShortPixels() {
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.toNv12(solid(0, 3), 3, 1) }
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.toNv12(solid(0, 2), 2, 2) }
        assertThrows(IllegalArgumentException::class.java) { VideoFrames.toI420(solid(0, 4), 2, 3) }
    }
}
