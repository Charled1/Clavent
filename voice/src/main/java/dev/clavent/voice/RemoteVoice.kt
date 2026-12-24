package dev.clavent.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * A reply-reading voice the controller can fall back from: Piper, or a remote speech provider picked for the
 * read-aloud capability (ROADMAP 3b-3). [onDone] receives true when the text was spoken, false when this
 * voice could not speak it and the next one should try (Android's voice last).
 */
interface ReplySpeaker {
    fun speak(
        text: String,
        onStart: () -> Unit,
        onDone: (spoken: Boolean) -> Unit,
    )

    fun stop()
}

/**
 * A remote speech-to-text take (ROADMAP 3b-3): records on the phone, then hands the audio to the provider the
 * app wired. [finish] ends the take early (push-to-talk release); [cancel] discards it without a callback.
 * The controller falls back to Android recognition when this reports an error other than silence.
 */
interface RemoteListener {
    fun start(
        onLevel: (Float) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    )

    fun finish()

    fun cancel()
}

/** When a remote take ends by itself: after speech plus the quiet tail, at the cap, or as pure silence. */
object VoiceVad {
    const val MAX_MS = 60_000L
    const val SPEECH_LEVEL = 0.03f
    private const val MAX_SAMPLE = 32_768f

    /** The loudest sample of a chunk as a 0..1 level (0 for an empty chunk). */
    fun level(samples: ShortArray): Float {
        var peak = 0
        for (sample in samples) {
            val magnitude = abs(sample.toInt())
            if (magnitude > peak) peak = magnitude
        }
        return peak / MAX_SAMPLE
    }

    /** A take that caught speech ends once it has been quiet for the usual send tail, or at the cap. */
    fun ended(
        speechSeen: Boolean,
        quietMs: Long,
        elapsedMs: Long,
    ): Boolean = elapsedMs >= MAX_MS || (speechSeen && quietMs >= VoiceFlow.SEND_MS)

    /** A take that never caught speech is silence once the hands-free window has passed. */
    fun silent(
        speechSeen: Boolean,
        elapsedMs: Long,
    ): Boolean = !speechSeen && elapsedMs >= VoiceFlow.HANDS_FREE_SILENCE_MS
}

/** Plain WAV wrapping for recorded PCM and for the short silent probe take. */
object WavFiles {
    const val RATE = 16_000
    const val HEADER_BYTES = 44
    private const val FMT_CHUNK_SIZE = 16
    private const val RIFF_HEADER_SIZE = 36
    private const val WAVE_FORMAT_PCM = 1
    private const val CHANNELS = 1
    private const val BITS_PER_SAMPLE = 16
    private const val BITS_PER_BYTE = 8
    private const val MILLIS_PER_SECOND = 1_000

    /** The 16-bit mono PCM bytes as a WAV file at [sampleRate]. */
    fun wav(
        pcm: ByteArray,
        sampleRate: Int,
    ): ByteArray {
        val bytesPerSample = BITS_PER_SAMPLE / BITS_PER_BYTE
        val buffer = ByteBuffer.allocate(HEADER_BYTES + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(RIFF_HEADER_SIZE + pcm.size)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(FMT_CHUNK_SIZE)
        buffer.putShort(WAVE_FORMAT_PCM.toShort())
        buffer.putShort(CHANNELS.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(sampleRate * CHANNELS * bytesPerSample)
        buffer.putShort((CHANNELS * bytesPerSample).toShort())
        buffer.putShort(BITS_PER_SAMPLE.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(pcm.size)
        buffer.put(pcm)
        return buffer.array()
    }

    /** [durationMs] of silence as a WAV file (the transcription probe's take). */
    fun silent(
        sampleRate: Int,
        durationMs: Int,
    ): ByteArray {
        val samples = sampleRate * durationMs / MILLIS_PER_SECOND
        val bytes = samples * CHANNELS * BITS_PER_SAMPLE / BITS_PER_BYTE
        return wav(ByteArray(bytes), sampleRate)
    }
}
