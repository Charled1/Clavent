package dev.clavent.tools.media

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Pure WAV/PCM helpers behind `video_assemble` narration (ADR-0056 P3). */
class VideoAudioTest {
    private fun wav(
        channels: Int,
        sampleRate: Int,
        bits: Int = 16,
        samples: ShortArray,
    ): ByteArray {
        val dataBytes = samples.size * (bits / 8)
        val buffer = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataBytes)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * channels * bits / 8)
        buffer.putShort((channels * bits / 8).toShort())
        buffer.putShort(bits.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes)
        if (bits == 16) samples.forEach { buffer.putShort(it) } else repeat(samples.size) { buffer.put(it.toByte()) }
        return buffer.array()
    }

    @Test
    fun parseWavReadsMonoPcm16() {
        val audio = VideoAudio.parseWav(wav(1, 8_000, samples = shortArrayOf(0, 1_000, -1_000, 32_767)))
        assertEquals(8_000, audio.sampleRate)
        assertEquals(1, audio.channels)
        assertArrayEquals(shortArrayOf(0, 1_000, -1_000, 32_767), audio.samples)
        assertEquals(4, audio.frameCount)
        assertEquals(0.0005, audio.durationSeconds, 0.000001)
    }

    @Test
    fun parseWavRejectsUnsupportedAndTruncated() {
        assertThrows(IllegalArgumentException::class.java) {
            VideoAudio.parseWav(wav(1, 8_000, bits = 8, samples = shortArrayOf(1, 2)))
        }
        assertThrows(IllegalArgumentException::class.java) { VideoAudio.parseWav(byteArrayOf(1, 2, 3)) }
        val truncated = wav(1, 8_000, samples = shortArrayOf(7)).copyOf(20)
        assertThrows(IllegalArgumentException::class.java) { VideoAudio.parseWav(truncated) }
    }

    @Test
    fun resampleUsesLinearInterpolationAndPreservesDuration() {
        val source = PcmAudio(8_000, 1, shortArrayOf(0, 1_000, -1_000, 32_767))
        val out = VideoAudio.resample(source, 44_100)
        assertEquals(44_100, out.sampleRate)
        assertEquals(22, out.frameCount)
        assertEquals(0, out.samples[0].toInt())
        assertEquals(32_767, out.samples.last().toInt())
        assertEquals(source.durationSeconds, out.durationSeconds, 0.001)
    }

    @Test
    fun toMono44100DownmixesStereo() {
        val stereo = PcmAudio(44_100, 2, shortArrayOf(1_000, 3_000, -2_000, 2_000))
        val mono = VideoAudio.toMono44100(stereo)
        assertEquals(1, mono.channels)
        assertArrayEquals(shortArrayOf(2_000, 0), mono.samples)
    }

    @Test
    fun concatMono44100InsertsPauseBetweenParts() {
        val parts =
            listOf(
                PcmAudio(44_100, 1, shortArrayOf(1, 2)),
                PcmAudio(44_100, 1, shortArrayOf(3)),
            )
        val joined = VideoAudio.concatMono44100(parts)
        val pause = (44_100 * 0.12).roundToInt()
        assertEquals(2 + pause + 1, joined.frameCount)
        assertEquals(1, joined.samples[0].toInt())
        assertEquals(2, joined.samples[1].toInt())
        assertEquals(0, joined.samples[2].toInt())
        assertEquals(3, joined.samples.last().toInt())
    }

    @Test
    fun narrationChunksPackSentencesAndHardSplitLongWords() {
        val sentences = VideoAudio.narrationChunks("Bir iki üç. Dört beş altı yedi.", maxChars = 20)
        assertTrue(sentences.toString(), sentences.all { it.length <= 20 })
        assertEquals(listOf("Bir iki üç.", "Dört beş altı yedi."), sentences)

        val hard = VideoAudio.narrationChunks("abcdefghijklmnopqrstuvw", maxChars = 10)
        assertEquals(listOf("abcdefghij", "klmnopqrst", "uvw"), hard)
    }
}
