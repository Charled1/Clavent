package dev.clavent.tools.media

import kotlin.math.ceil
import kotlin.math.round

/**
 * Pure frame math for `video_assemble` (ADR-0056 P3): NV12 conversion,
 * even-dimension fitting and the presentation-time plan. No Android types,
 * so the host tests cover exactly what the encoder is fed.
 */
object VideoFrames {
    /**
     * Largest size inside [maxWidth] x [maxHeight] keeping the aspect ratio.
     * Both sides are rounded DOWN to a multiple of 16 and clamped to at
     * least 160x128: several hardware AVC encoders (MediaTek included)
     * reject smaller or unaligned sizes at configure time with an empty
     * IllegalArgumentException (min resolution 160x128, alignment 16x8).
     */
    fun targetSize(
        width: Int,
        height: Int,
        maxWidth: Int = 1280,
        maxHeight: Int = 720,
    ): Pair<Int, Int> {
        require(width > 0 && height > 0) { "source size must be positive" }
        val scale = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height, 1f)
        val w = maxOf(160, (width * scale).toInt() / 16 * 16)
        val h = maxOf(128, (height * scale).toInt() / 16 * 16)
        return w to h
    }

    /**
     * Presentation plan: for every input frame [repeats] entries of
     * (source index, presentation time in microseconds) at [fps].
     */
    fun plan(
        inputCount: Int,
        secondsPerImage: Double,
        fps: Int = 30,
        minimumDurationSeconds: Double = 0.0,
    ): List<Pair<Int, Long>> {
        require(inputCount > 0) { "inputCount must be positive" }
        require(secondsPerImage > 0.0 && secondsPerImage.isFinite()) { "secondsPerImage must be positive" }
        require(fps in 1..60) { "fps must be within 1..60" }
        require(minimumDurationSeconds >= 0.0 && minimumDurationSeconds.isFinite()) {
            "minimum duration must be a finite, non-negative number"
        }
        val repeats = maxOf(1, round(secondsPerImage * fps).toInt())
        val baseFrames = inputCount.toLong() * repeats
        val neededFrames = ceil(minimumDurationSeconds * fps - 1e-9).toLong().coerceAtLeast(0)
        val extraFrames = (neededFrames - baseFrames).coerceAtLeast(0)
        require(extraFrames <= Int.MAX_VALUE) { "minimum duration is too long" }
        var frameIndex = 0L
        return (0 until inputCount).flatMap { index ->
            val count = repeats + if (index == inputCount - 1) extraFrames.toInt() else 0
            val start = frameIndex
            frameIndex += count
            (0 until count).map { repeat -> index to (start + repeat) * 1_000_000L / fps }
        }
    }

    /**
     * ARGB pixels -> NV12 bytes (BT.601 limited range): the full Y plane,
     * then interleaved Cb/Cr subsampled 2x2 from the block's top-left pixel.
     */
    fun toNv12(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): ByteArray {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "width and height must be positive and even"
        }
        require(pixels.size >= width * height) { "pixels are fewer than width*height" }
        val out = ByteArray(width * height * 3 / 2)

        fun clamp(v: Int): Byte = v.coerceIn(0, 255).toByte()

        fun yOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
        }

        fun cbOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
        }

        fun crOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                out[row + x] = clamp(yOf(pixels[row + x]))
            }
        }
        var uv = width * height
        for (y in 0 until height step 2) {
            val row = y * width
            for (x in 0 until width step 2) {
                val p = pixels[row + x]
                out[uv++] = clamp(cbOf(p))
                out[uv++] = clamp(crOf(p))
            }
        }
        return out
    }

    /** ARGB pixels -> I420 bytes (Y plane, then U plane, then V plane). */
    fun toI420(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): ByteArray {
        require(width > 0 && height > 0 && width % 2 == 0 && height % 2 == 0) {
            "width and height must be positive and even"
        }
        require(pixels.size >= width * height) { "pixels are fewer than width*height" }
        val out = ByteArray(width * height * 3 / 2)

        fun clamp(v: Int): Byte = v.coerceIn(0, 255).toByte()

        fun yOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
        }

        fun cbOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
        }

        fun crOf(argb: Int): Int {
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            return ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                out[row + x] = clamp(yOf(pixels[row + x]))
            }
        }
        var uIndex = width * height
        var vIndex = uIndex + width * height / 4
        for (y in 0 until height step 2) {
            val row = y * width
            for (x in 0 until width step 2) {
                val p = pixels[row + x]
                out[uIndex++] = clamp(cbOf(p))
                out[vIndex++] = clamp(crOf(p))
            }
        }
        return out
    }
}
