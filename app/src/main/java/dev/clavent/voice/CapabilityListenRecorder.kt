package dev.clavent.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

/**
 * ROADMAP 3b-3: one remote speech-to-text take. Records 16 kHz mono PCM on its own thread, ends the take on
 * the voice rhythm ([VoiceVad]: speech plus the quiet tail, the cap, or silence), and hands the WAV to
 * [transcribe] — the provider the user picked for the speech-to-text capability. Audio exists only in memory
 * and is never logged.
 */
class CapabilityListenRecorder(
    private val scope: CoroutineScope,
    private val transcribe: suspend (ByteArray) -> String?,
) : RemoteListener {
    @Volatile private var running = false

    @Volatile private var finishRequested = false

    @Volatile private var cancelled = false

    @Volatile private var record: AudioRecord? = null

    private var onLevel: ((Float) -> Unit)? = null
    private var onFinal: ((String) -> Unit)? = null
    private var onError: ((VoiceError) -> Unit)? = null

    override fun start(
        onLevel: (Float) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    ) {
        this.onLevel = onLevel
        this.onFinal = onFinal
        this.onError = onError
        running = true
        finishRequested = false
        cancelled = false
        Thread({ loop() }, "remote-listen").start()
    }

    /** Push-to-talk release: the take ends now and is transcribed (or reported as silence). */
    override fun finish() {
        finishRequested = true
    }

    override fun cancel() {
        cancelled = true
        running = false
        runCatching { record?.stop() }
    }

    @SuppressLint("MissingPermission") // The controller only starts this after RECORD_AUDIO is granted.
    private fun loop() {
        var rec: AudioRecord? = null
        var exitError: VoiceError? = null
        try {
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec =
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(min, CHUNK * BUFFER_MULTIPLIER),
                )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                exitError = VoiceError.UNAVAILABLE
            } else {
                record = rec
                if (!cancelled) {
                    rec.startRecording()
                    exitError = recordLoop(rec)
                }
            }
        } catch (_: Exception) {
            if (!cancelled) exitError = VoiceError.UNAVAILABLE
        } finally {
            record = null
            runCatching { rec?.stop() }
            rec?.release()
            running = false
        }
        exitError?.let { if (!cancelled) fail(it) }
    }

    private fun recordLoop(rec: AudioRecord): VoiceError? {
        val pcm = ByteArrayOutputStream()
        val buffer = ShortArray(CHUNK)
        val startedMs = System.currentTimeMillis()
        var speechSeen = false
        var lastSpeechMs = startedMs
        var done = false
        var silent = false
        while (shouldRecord(done, silent)) {
            val read = rec.read(buffer, 0, CHUNK)
            if (read <= 0) {
                done = true
            } else {
                val level = VoiceVad.level(buffer.copyOf(read))
                onLevel?.invoke(level)
                val now = System.currentTimeMillis()
                if (level > VoiceVad.SPEECH_LEVEL) {
                    speechSeen = true
                    lastSpeechMs = now
                }
                writeSamples(pcm, buffer, read)
                val elapsed = now - startedMs
                silent = VoiceVad.silent(speechSeen, elapsed)
                if (!silent && (finishRequested || VoiceVad.ended(speechSeen, now - lastSpeechMs, elapsed))) {
                    done = true
                }
            }
        }
        return when {
            cancelled -> null
            silent -> VoiceError.SILENCE
            !speechSeen -> VoiceError.SILENCE
            else -> {
                val wav = WavFiles.wav(pcm.toByteArray(), RATE)
                scope.launch { deliver(wav) }
                null
            }
        }
    }

    private fun shouldRecord(
        done: Boolean,
        silent: Boolean,
    ): Boolean = running && !cancelled && !done && !silent

    private fun writeSamples(
        pcm: ByteArrayOutputStream,
        buffer: ShortArray,
        read: Int,
    ) {
        for (index in 0 until read) {
            val sample = buffer[index].toInt()
            pcm.write(sample and BYTE_MASK)
            pcm.write(sample shr BYTE_SHIFT)
        }
    }

    private suspend fun deliver(wav: ByteArray) {
        val text =
            try {
                transcribe(wav)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        if (cancelled) return
        if (text == null) onError?.invoke(VoiceError.NETWORK) else onFinal?.invoke(text)
    }

    private fun fail(error: VoiceError) {
        if (!cancelled) onError?.invoke(error)
    }

    private companion object {
        const val RATE = WavFiles.RATE
        const val CHUNK = 1_600 // 100 ms
        const val BUFFER_MULTIPLIER = 4
        const val BYTE_MASK = 0xff
        const val BYTE_SHIFT = 8
    }
}
