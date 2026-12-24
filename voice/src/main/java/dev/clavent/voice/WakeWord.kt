package dev.clavent.voice

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/** ADR-0055: the "Clavent" wake word (old "Orion" kept): bundled model, when to listen, what counts as a wake. */
object WakeWord {
    const val ENCODER = "kws/encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val DECODER = "kws/decoder-epoch-12-avg-2-chunk-16-left-64.onnx"
    const val JOINER = "kws/joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx"
    const val TOKENS = "kws/tokens.txt"
    const val KEYWORDS = "kws/keywords.txt"
    private val KEYWORDS_HEARD = setOf("CLAVENT", "ORION")

    /**
     * Never while Clavent's own sheet or voice mode is open, its recogniser/voice uses the microphone,
     * or the device is in low-power mode (U3): battery saver is the user's explicit "spare the
     * battery" signal, and an always-on microphone is exactly what it asks to stop.
     */
    fun shouldListen(
        enabled: Boolean,
        micGranted: Boolean,
        surfacesOpen: Int,
        voiceIdle: Boolean,
        powerSave: Boolean = false,
    ): Boolean = enabled && micGranted && surfacesOpen == 0 && voiceIdle && !powerSave

    fun isWake(keyword: String): Boolean = keyword.trim() in KEYWORDS_HEARD

    /**
     * A native abort cannot be caught: the spotter marks its start-up as running and clears the mark once decoding has
     * gone on for a while. A mark still set at the next start means that run died, so the wake word turns itself off.
     */
    fun disableAfterCrash(loopWasRunning: Boolean): Boolean = loopWasRunning
}

/** Reads the microphone at 16 kHz and runs [onWake] (on its own thread) each time "Clavent" is spotted. */
class WakeWordSpotter(
    private val assets: AssetManager,
    private val onWake: () -> Unit,
    private val onRunning: (Boolean) -> Unit = {},
) {
    @Volatile private var running = false
    private var thread: Thread? = null

    @Volatile private var record: AudioRecord? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "wake-word").also { it.start() }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { record?.stop() }
        thread?.join(STOP_JOIN_MS)
        thread = null
    }

    @SuppressLint("MissingPermission") // The service only starts this after RECORD_AUDIO is granted.
    private fun loop() {
        var spotter: KeywordSpotter? = null
        var rec: AudioRecord? = null
        try {
            onRunning(true)
            spotter =
                KeywordSpotter(
                    assets,
                    KeywordSpotterConfig(
                        featConfig = FeatureConfig(sampleRate = RATE, featureDim = 80),
                        modelConfig =
                            OnlineModelConfig(
                                transducer = OnlineTransducerModelConfig(encoder = WakeWord.ENCODER, decoder = WakeWord.DECODER, joiner = WakeWord.JOINER),
                                tokens = WakeWord.TOKENS,
                                numThreads = 1,
                                modelType = "zipformer2",
                            ),
                        keywordsFile = WakeWord.KEYWORDS,
                    ),
                )
            val stream = spotter.createStream("")
            val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
            if (rec.state != AudioRecord.STATE_INITIALIZED) return
            record = rec
            if (!running) return
            rec.startRecording()
            val pcm = ShortArray(CHUNK)
            val samples = FloatArray(CHUNK)
            var chunks = 0
            while (running) {
                if (++chunks == HEALTHY_CHUNKS) onRunning(false)
                val n = rec.read(pcm, 0, CHUNK)
                if (n <= 0) break
                for (i in 0 until n) samples[i] = pcm[i] / 32768f
                stream.acceptWaveform(if (n == CHUNK) samples else samples.copyOf(n), RATE)
                while (running && spotter.isReady(stream)) {
                    spotter.decode(stream)
                    if (WakeWord.isWake(spotter.getResult(stream).keyword)) {
                        spotter.reset(stream)
                        onWake()
                    }
                }
            }
            stream.release()
        } catch (error: Throwable) {
            // Only the type: no audio, no text (CLAUDE.md rule 6).
            Log.w(TAG, "wake word off: ${error.javaClass.simpleName}")
        } finally {
            record = null
            runCatching { rec?.stop() }
            rec?.release()
            spotter?.release()
            running = false
            onRunning(false)
        }
    }

    private companion object {
        const val TAG = "WakeWord"
        const val RATE = 16_000
        const val CHUNK = 1_600 // 100 ms
        const val STOP_JOIN_MS = 300L
        const val HEALTHY_CHUNKS = 30 // 3 s of audio decoded without dying
    }
}
