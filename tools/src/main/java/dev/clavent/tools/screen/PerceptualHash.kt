package dev.clavent.tools.screen

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Average-hash perceptual fingerprint of a screenshot (ADR-0056 B1): the image is
 * reduced to an 8x8 grid of block-average luminances; a block sets its bit when it
 * is at least the mean luminance. Two hashes are "the same" when their bits differ
 * in at most [MAX_DISTANCE] positions **and** their mean luminances are within
 * [MAX_MEAN_LUMINANCE_DIFF] — the luminance guard stops solid black and solid white
 * (both all-ones hashes) from comparing equal.
 */
object PerceptualHash {
    /** Perceptual hash bits plus the mean luminance (0..255) it was taken at. */
    data class Hash(
        val bits: ULong,
        val meanLuminance: Int,
    )

    const val MAX_DISTANCE = 6
    const val MAX_MEAN_LUMINANCE_DIFF = 8

    private const val CELLS = 8
    private const val SAMPLE_SIZE = 64

    /** Hashes ARGB [pixels] of [width]x[height] by 8x8 block-average luminance. */
    fun fromPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
    ): Hash {
        require(width >= CELLS && height >= CELLS) { "image too small for a perceptual hash" }
        require(pixels.size >= width * height) { "pixels are fewer than width*height" }
        val sums = LongArray(CELLS * CELLS)
        val counts = IntArray(CELLS * CELLS)
        for (y in 0 until height) {
            val cellY = y * CELLS / height
            val row = y * width
            for (x in 0 until width) {
                val cell = cellY * CELLS + (x * CELLS / width)
                sums[cell] += luminance(pixels[row + x])
                counts[cell]++
            }
        }
        val averages = DoubleArray(CELLS * CELLS) { sums[it].toDouble() / counts[it] }
        val mean = averages.average()
        var bits = 0uL
        for (index in averages.indices) {
            if (averages[index] >= mean) bits = bits or (1uL shl index)
        }
        return Hash(bits, mean.roundToInt())
    }

    /** Hamming distance between two hashes' bits (0..64). */
    fun distance(
        a: Hash,
        b: Hash,
    ): Int = java.lang.Long.bitCount((a.bits xor b.bits).toLong())

    /** True when the two images are perceptually the same (see class doc). */
    fun isSame(
        a: Hash,
        b: Hash,
    ): Boolean =
        distance(a, b) <= MAX_DISTANCE &&
            abs(a.meanLuminance - b.meanLuminance) <= MAX_MEAN_LUMINANCE_DIFF

    /** Hashes a bitmap via a 64x64 downscale. The caller keeps ownership of [bitmap]. */
    fun hashOf(bitmap: Bitmap): Hash {
        val scaled = Bitmap.createScaledBitmap(bitmap, SAMPLE_SIZE, SAMPLE_SIZE, true)
        try {
            val pixels = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
            scaled.getPixels(pixels, 0, SAMPLE_SIZE, 0, 0, SAMPLE_SIZE, SAMPLE_SIZE)
            return fromPixels(pixels, SAMPLE_SIZE, SAMPLE_SIZE)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
    }

    private fun luminance(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
