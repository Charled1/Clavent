package dev.clavent.tools.media

import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/** Narration audio for `video_assemble`: interleaved signed 16-bit PCM samples. */
data class PcmAudio(
    val sampleRate: Int,
    val channels: Int,
    val samples: ShortArray,
) {
    init {
        require(sampleRate > 0) { "sample rate must be positive" }
        require(channels in 1..2) { "channels must be 1 or 2" }
        require(samples.size % channels == 0) { "samples must contain whole frames" }
    }

    val frameCount: Int get() = samples.size / channels
    val durationSeconds: Double get() = frameCount.toDouble() / sampleRate

    // ShortArray has no value equality; consumers compare contents explicitly.
    override fun equals(other: Any?): Boolean =
        other is PcmAudio && sampleRate == other.sampleRate && channels == other.channels &&
            samples.contentEquals(other.samples)

    override fun hashCode(): Int {
        var result = sampleRate
        result = 31 * result + channels
        result = 31 * result + samples.contentHashCode()
        return result
    }
}

/** Narration can be produced by on-device TTS without any network or credit. */
fun interface NarrationSynthesizer {
    suspend fun synthesize(text: String): PcmAudio
}

/** Pure WAV parsing, resampling and narration text chunking for video narration. */
object VideoAudio {
    const val TARGET_SAMPLE_RATE = 44_100
    private const val CHUNK_PAUSE_SECONDS = 0.12

    /** Parses a PCM16 WAV file (the format Android TTS `synthesizeToFile` writes). */
    fun parseWav(bytes: ByteArray): PcmAudio {
        require(bytes.size >= 44) { "not a WAV file" }

        fun ascii(
            offset: Int,
            length: Int,
        ): String = String(bytes, offset, length, Charsets.US_ASCII)

        fun u16(offset: Int): Int = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

        fun u32(offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)

        require(ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE") { "not a WAV file" }
        var format: Int? = null
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataStart = -1
        var dataSize = 0

        var offset = 12
        while (offset + 8 <= bytes.size) {
            val id = ascii(offset, 4)
            val chunkSize = u32(offset + 4)
            require(chunkSize >= 0) { "invalid WAV chunk size" }
            val chunkStart = offset + 8
            require(chunkStart.toLong() + chunkSize <= bytes.size) { "truncated WAV file" }
            when (id) {
                "fmt " -> {
                    require(chunkSize >= 16) { "invalid WAV fmt chunk" }
                    format = u16(chunkStart)
                    channels = u16(chunkStart + 2)
                    sampleRate = u32(chunkStart + 4)
                    bitsPerSample = u16(chunkStart + 14)
                }
                "data" -> {
                    dataStart = chunkStart
                    dataSize = chunkSize
                }
            }
            offset = chunkStart + chunkSize + (chunkSize % 2)
        }
        require(format == 1) { "only PCM WAV narration is supported" }
        require(channels in 1..2) { "narration WAV must be mono or stereo" }
        require(sampleRate in 8_000..48_000) { "unsupported narration sample rate" }
        require(bitsPerSample == 16) { "only 16-bit PCM WAV narration is supported" }
        require(dataStart >= 0) { "WAV narration has no data chunk" }

        val frameBytes = channels * 2
        val frames = dataSize / frameBytes
        val samples = ShortArray(frames * channels)
        for (i in samples.indices) {
            val at = dataStart + i * 2
            val lo = bytes[at].toInt() and 0xFF
            val hi = bytes[at + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort()
        }
        return PcmAudio(sampleRate, channels, samples)
    }

    /** Linear-interpolation resampling; duration is preserved up to rounding. */
    fun resample(
        audio: PcmAudio,
        targetSampleRate: Int,
    ): PcmAudio {
        require(targetSampleRate > 0) { "target sample rate must be positive" }
        if (audio.sampleRate == targetSampleRate) return audio.copy(samples = audio.samples.copyOf())
        if (audio.frameCount == 0) return PcmAudio(targetSampleRate, audio.channels, ShortArray(0))
        val outFrames =
            (((audio.frameCount.toLong() * targetSampleRate) + audio.sampleRate / 2) / audio.sampleRate)
                .coerceAtLeast(1).toInt()
        val out = ShortArray(outFrames * audio.channels)
        for (frame in 0 until outFrames) {
            val position = frame.toDouble() * audio.sampleRate / targetSampleRate
            val first = floor(position).toInt().coerceIn(0, audio.frameCount - 1)
            val second = min(first + 1, audio.frameCount - 1)
            val fraction = position - first
            for (channel in 0 until audio.channels) {
                val a = audio.samples[first * audio.channels + channel].toDouble()
                val b = audio.samples[second * audio.channels + channel].toDouble()
                out[frame * audio.channels + channel] = (a + (b - a) * fraction).roundToInt().toShort()
            }
        }
        return PcmAudio(targetSampleRate, audio.channels, out)
    }

    /** Canonical narration form used by the AAC encoder: mono at 44.1 kHz. */
    fun toMono44100(audio: PcmAudio): PcmAudio {
        val resampled = resample(audio, TARGET_SAMPLE_RATE)
        if (resampled.channels == 1) return resampled
        val out = ShortArray(resampled.frameCount)
        for (frame in 0 until resampled.frameCount) {
            val sum = resampled.samples[frame * 2].toInt() + resampled.samples[frame * 2 + 1].toInt()
            out[frame] = (sum / 2).toShort()
        }
        return PcmAudio(TARGET_SAMPLE_RATE, 1, out)
    }

    /** Joins narration segments as mono 44.1 kHz PCM with a short pause between segments. */
    fun concatMono44100(parts: List<PcmAudio>): PcmAudio {
        require(parts.isNotEmpty()) { "no narration audio to join" }
        val monoParts = parts.map { toMono44100(it) }
        val pause = (TARGET_SAMPLE_RATE * CHUNK_PAUSE_SECONDS).roundToInt()
        val total = monoParts.sumOf { it.frameCount } + pause * (monoParts.size - 1)
        val out = ShortArray(total)
        var at = 0
        monoParts.forEachIndexed { index, part ->
            part.samples.copyInto(out, at)
            at += part.frameCount
            if (index < monoParts.lastIndex) at += pause
        }
        return PcmAudio(TARGET_SAMPLE_RATE, 1, out)
    }

    /**
     * Splits narration into TTS-sized pieces: whole sentences when they fit,
     * otherwise hard splits (preferring a word boundary) at [maxChars].
     */
    fun narrationChunks(
        text: String,
        maxChars: Int = 180,
    ): List<String> {
        require(maxChars > 0) { "maxChars must be positive" }
        val normalized = text.replace(Regex("\\s+"), " ").trim()
        if (normalized.isEmpty()) return emptyList()
        val sentences =
            Regex("[^.!?]+(?:[.!?]+|$)").findAll(normalized).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val pieces = sentences.ifEmpty { listOf(normalized) }

        val out = mutableListOf<String>()
        var current = ""

        fun flush() {
            if (current.isNotEmpty()) out += current
            current = ""
        }

        fun add(piece: String) {
            if (current.isEmpty()) {
                current = piece
            } else if (current.length + 1 + piece.length <= maxChars) {
                current += " $piece"
            } else {
                flush()
                current = piece
            }
        }

        for (piece in pieces) {
            if (piece.length <= maxChars) {
                add(piece)
                continue
            }
            flush()
            var rest = piece
            while (rest.length > maxChars) {
                val window = rest.substring(0, maxChars)
                val cut = window.lastIndexOf(' ').takeIf { it > 0 } ?: maxChars
                out += rest.substring(0, cut).trimEnd()
                rest = rest.substring(cut).trimStart()
            }
            if (rest.isNotEmpty()) current = rest
        }
        flush()
        return out
    }
}
