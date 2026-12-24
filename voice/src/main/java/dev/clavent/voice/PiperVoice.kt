package dev.clavent.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** ADR-0052: which voice reads replies aloud. */
enum class ReadVoice {
    ANDROID,
    PIPER,
    ;

    companion object {
        fun parse(name: String?): ReadVoice = entries.firstOrNull { it.name == name } ?: ANDROID

        fun usePiper(
            choice: ReadVoice,
            ready: Boolean,
            failed: Boolean,
        ): Boolean = choice == PIPER && ready && !failed

        fun percent(
            done: Long,
            total: Long,
        ): Int = if (total <= 0) 0 else ((done * 100) / total).toInt().coerceIn(0, 100)
    }
}

/**
 * Speaks with the on-device Piper model: sherpa-onnx generates audio in chunks and each chunk goes straight to an
 * [AudioTrack], so the first words play before the whole reply is synthesised. All work runs on one thread.
 */
class PiperSpeaker(private val model: PiperModel) : ReplySpeaker {
    private val worker = PiperWorker(::unload)
    private val generation = AtomicLong(0)

    @Volatile private var tts: OfflineTts? = null

    @Volatile private var track: AudioTrack? = null

    /**
     * [onDone] gets true when the text was spoken (or stopped), false when Piper could not start at all, so the caller
     * can read it with Android's voice instead. Called on the worker thread.
     */
    override fun speak(
        text: String,
        onStart: () -> Unit,
        onDone: (spoken: Boolean) -> Unit,
    ) {
        val mine = generation.incrementAndGet()
        worker.execute {
            if (mine != generation.get()) return@execute onDone(true)
            val started = SystemClock.elapsedRealtime()
            val engine = runCatching { load() }.getOrNull()
            if (engine == null) return@execute onDone(false)
            val rate = engine.sampleRate()
            val out =
                runCatching {
                    AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        ).setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build(),
                        ).setBufferSizeInBytes(
                            AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT) * 2,
                        ).setTransferMode(AudioTrack.MODE_STREAM)
                        .build()
                }.getOrNull() ?: return@execute onDone(false)
            track = out
            val chunks = PiperChunks(out) { mine == generation.get() }
            chunks.onFirst = {
                // Only a duration: never the text (CLAUDE.md rule 6).
                Log.i(TAG, "first audio after ${SystemClock.elapsedRealtime() - started} ms")
                onStart()
            }
            val result = runCatching { engine.generateWithCallback(text, 0, 1.0f, chunks) }
            val first = chunks.frames == 0L
            val frames = chunks.frames
            if (result.isSuccess && !first) drain(out, frames, mine)
            track = null
            runCatching { out.stop() }
            out.release()
            onDone(result.isSuccess && !first || mine != generation.get())
        }
    }

    private fun drain(
        out: AudioTrack,
        frames: Long,
        mine: Long,
    ) {
        while (mine == generation.get() && (out.playbackHeadPosition.toLong() and 0xffffffffL) < frames) {
            Thread.sleep(DRAIN_POLL_MS)
            if (out.playState != AudioTrack.PLAYSTATE_PLAYING) break
        }
    }

    override fun stop() {
        generation.incrementAndGet()
        runCatching { track?.pause() }
        runCatching { track?.flush() }
    }

    /** Loads the model in the background so the next reply starts in about 300 ms instead of about 2 s. */
    fun preload() {
        worker.execute { runCatching { load() } }
    }

    /** Frees the model (about 100 MB) when the app leaves the foreground. */
    fun release() {
        stop()
        worker.release()
    }

    private fun unload() {
        val loaded = tts ?: return
        tts = null
        loaded.release()
    }

    private fun load(): OfflineTts {
        tts?.let { return it }
        val dir = model.dir
        val config =
            OfflineTtsConfig(
                model =
                    OfflineTtsModelConfig(
                        vits =
                            OfflineTtsVitsModelConfig(
                                model = File(dir, PiperCatalog.MODEL).path,
                                tokens = File(dir, PiperCatalog.TOKENS).path,
                                dataDir = File(dir, PiperCatalog.DATA_DIR).path,
                            ),
                        numThreads = 2,
                    ),
            )
        return OfflineTts(assetManager = null, config = config).also { tts = it }
    }

    private companion object {
        const val TAG = "PiperVoice"
        const val DRAIN_POLL_MS = 20L
    }
}

/**
 * Receives sherpa-onnx audio chunks. A named class, not a lambda: the native library looks up
 * `invoke([F)Ljava/lang/Integer;` on the object's class, which a compiled lambda does not have (device check 2026-12-06).
 */
class PiperChunks(
    private val out: AudioTrack,
    private val current: () -> Boolean,
) : (FloatArray) -> Int {
    @Volatile var frames = 0L
        private set
    var onFirst: () -> Unit = {}

    override fun invoke(samples: FloatArray): Int {
        if (!current()) return 0
        if (frames == 0L) {
            out.play()
            onFirst()
        }
        out.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
        frames += samples.size
        return if (current()) 1 else 0
    }
}

/** Download state of the Piper voice for Settings › Konuşma. */
sealed interface PiperState {
    data object Missing : PiperState

    data class Downloading(val percent: Int) : PiperState

    data object Ready : PiperState

    data object Failed : PiperState
}

/** The app's Piper voice: download, delete, and the speaker the [VoiceController] uses when Piper is chosen. */
class PiperVoice(
    filesDir: File,
    private val scope: CoroutineScope,
    private val choice: () -> ReadVoice,
) {
    val model = PiperModel(File(filesDir, "tts/${PiperCatalog.VOICE_ID}"))
    val imports = PiperImports(File(filesDir, "tts/imports"))
    private val _selected = MutableStateFlow(imports.selected())
    val selected: StateFlow<ImportedVoice?> = _selected
    private var speaker = makeSpeaker()

    private fun makeSpeaker() = PiperSpeaker(_selected.value?.let { PiperModel(imports.folder(it)) } ?: model)

    fun select(voice: ImportedVoice?) {
        if (voice == _selected.value) return
        imports.select(voice)
        speaker.release()
        _selected.value = voice
        speaker = makeSpeaker()
        loadFailed = false
    }

    private var job: Job? = null

    @Volatile private var loadFailed = false

    private val _state = MutableStateFlow(if (model.ready()) PiperState.Ready else PiperState.Missing)
    val state: StateFlow<PiperState> = _state

    /** The speaker when Piper should read now; null means Android's voice. */
    fun speakerIfChosen(): PiperSpeaker? =
        speaker.takeIf {
            ReadVoice.usePiper(choice(), _selected.value != null || _state.value == PiperState.Ready, loadFailed)
        }

    /** Piper could not start (missing native library on this ABI, damaged model): Android reads until the next download. */
    fun markFailed() {
        loadFailed = true
    }

    /** Warms the model while the user talks, only when Piper is the chosen, working voice. */
    fun preload() {
        speakerIfChosen()?.let { speaker.preload() }
    }

    fun download() {
        if (job?.isActive == true || model.ready()) {
            if (model.ready()) _state.value = PiperState.Ready
            return
        }
        loadFailed = false
        _state.value = PiperState.Downloading(ReadVoice.percent(model.bytesPresent(), PiperCatalog.TOTAL_BYTES))
        job =
            scope.launch {
                val ok =
                    model.download(PiperCatalog.BASE_URL) { done, total ->
                        _state.value = PiperState.Downloading(ReadVoice.percent(done, total))
                    }
                _state.value = if (ok) PiperState.Ready else PiperState.Failed
            }
    }

    fun delete() {
        job?.cancel()
        if (_selected.value == null) speaker.release()
        model.delete()
        loadFailed = false
        _state.value = PiperState.Missing
    }

    fun release() = speaker.release()
}
