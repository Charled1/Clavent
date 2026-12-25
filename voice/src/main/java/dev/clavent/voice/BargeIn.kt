package dev.clavent.voice

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * ADR-0054: decides from per-frame speech probabilities whether the user is talking over Clavent. The first [warmupMs]
 * never count (the start of Clavent's own voice, before echo cancelling settles); then [needMs] of unbroken speech at or
 * above [threshold] triggers, once.
 */
class BargeInDetector(
    private val frameMs: Int,
    private val warmupMs: Int,
    private val needMs: Int,
    private val threshold: Float,
) {
    private var elapsedMs = 0
    private var speechMs = 0
    private var fired = false

    fun feed(probability: Float): Boolean {
        elapsedMs += frameMs
        if (fired || elapsedMs <= warmupMs) return false
        speechMs = if (probability >= threshold) speechMs + frameMs else 0
        if (speechMs >= needMs) {
            fired = true
            return true
        }
        return false
    }
}

/**
 * Listens while Clavent speaks: echo-cancelled 16 kHz microphone audio goes through Silero VAD frame by frame and
 * [onSpeech] runs once when [BargeInDetector] triggers. Foreground voice mode only (ADR-0032 still holds).
 */
class BargeIn(
    private val assets: AssetManager,
    private val onSpeech: () -> Unit,
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    @Volatile private var record: AudioRecord? = null

    @SuppressLint("MissingPermission") // The controller only starts this after canListen() (RECORD_AUDIO granted).
    fun start() {
        if (running) return
        running = true
        thread =
            Thread({ loop() }, "barge-in").also { it.start() }
    }

    /** Stops the microphone before the recogniser opens it (joins the loop briefly). */
    fun stop() {
        if (!running) return
        running = false
        runCatching { record?.stop() }
        thread?.join(STOP_JOIN_MS)
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        var vad: Vad? = null
        var rec: AudioRecord? = null
        var aec: AcousticEchoCanceler? = null
        var ns: NoiseSuppressor? = null
        try {
            vad = Vad(assets, VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = VAD_MODEL, windowSize = WINDOW), sampleRate = RATE, numThreads = 1))
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec =
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, WINDOW * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) return
            if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
            if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
            record = rec
            if (!running) return
            rec.startRecording()
            val detector = BargeInDetector(frameMs = WINDOW * 1000 / RATE, warmupMs = WARMUP_MS, needMs = NEED_MS, threshold = THRESHOLD)
            val pcm = ShortArray(WINDOW)
            val samples = FloatArray(WINDOW)
            while (running) {
                var filled = 0
                while (running && filled < WINDOW) {
                    val n = rec.read(pcm, filled, WINDOW - filled)
                    if (n <= 0) break
                    filled += n
                }
                if (!running || filled < WINDOW) break
                for (i in 0 until WINDOW) samples[i] = pcm[i] / 32768f
                if (detector.feed(vad.compute(samples))) {
                    running = false
                    onSpeech()
                }
            }
        } catch (error: Throwable) {
            // Only the type: no audio, no text (CLAUDE.md rule 6).
            Log.w(TAG, "barge-in off: ${error.javaClass.simpleName}")
        } finally {
            record = null
            runCatching { rec?.stop() }
            rec?.release()
            aec?.release()
            ns?.release()
            vad?.release()
            running = false
        }
    }

    companion object {
        const val VAD_MODEL = "silero_vad.int8.onnx"
        private const val TAG = "BargeIn"
        private const val RATE = 16_000
        private const val WINDOW = 512
        private const val WARMUP_MS = 500
        private const val NEED_MS = 320
        private const val THRESHOLD = 0.6f
        private const val STOP_JOIN_MS = 300L
    }
}
