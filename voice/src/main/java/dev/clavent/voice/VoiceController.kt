package dev.clavent.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import dev.clavent.assistant.RecognizerPick
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

enum class VoiceState { IDLE, LISTENING, SPEAKING }

/** [SILENCE]: nothing was heard (Tasarım 5: hands-free talk keeps listening until 10 s of it). */
enum class VoiceError { PERMISSION, UNAVAILABLE, NETWORK, SILENCE, UNKNOWN }

/** Foreground-only STT/TTS controller. Every recognizer/TTS resource is released between uses. */
class VoiceController(context: Context) {
    private val context = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var foreground = false
    private var pendingSpeech: String? = null
    private var pendingDone: (() -> Unit)? = null
    private var hasFocus = false
    private var focusRequest: AudioFocusRequest? = null
    private var speechGeneration = 0L
    private var recognitionGeneration = 0L
    private var currentUtteranceId: String? = null
    private var held = false
    private var destroyed = false

    private var partialCallback: ((String) -> Unit)? = null
    private var finalCallback: ((String) -> Unit)? = null
    private var errorCallback: ((VoiceError) -> Unit)? = null

    private val _state = MutableStateFlow(VoiceState.IDLE)
    val state: StateFlow<VoiceState> = _state

    private val _level = MutableStateFlow(0f)

    /** Spec 2026-12-06 (round 3): the microphone's loudness 0..1 while listening, for the breathing nebula. */
    val level: StateFlow<Float> = _level

    /** Sticky for one take, including speech that began before the screen started observing it. */
    var speechDetected = false
        private set

    fun canListen(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
            SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    ) {
        onMain {
            if (destroyed) return@onMain
            if (!foreground) {
                onError(VoiceError.UNAVAILABLE)
                return@onMain
            }
            if (!canListen()) {
                val granted =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                onError(if (granted) VoiceError.UNAVAILABLE else VoiceError.PERMISSION)
                return@onMain
            }
            // Barge-in: a reply can never be spoken into an open microphone.
            stopSpeaking()
            resetListening()
            piperPreload()
            partialCallback = onPartial
            finalCallback = onFinal
            errorCallback = onError
            alternatives = emptyList()
            val generation = ++recognitionGeneration
            if (startRemoteListener(generation)) return@onMain
            startAndroidListening(generation)
        }
    }

    /** The user's stop is a cancellation, not an attempt to harvest one more partial result in the background. */
    fun stopListening() {
        cancelListening()
    }

    /**
     * Push-to-talk release: the recogniser stops recording and still delivers what it heard to onFinal (or onError).
     * Unlike [stopListening], the take is kept.
     */
    fun finishListening() {
        onMain {
            if (destroyed) return@onMain
            finishActiveListening()
        }
    }

    /** Cancels the microphone immediately; called whenever a chat screen or the whole app goes away. */
    fun cancelListening() {
        onMain {
            if (destroyed) return@onMain
            val abandoned = finalCallback != null && _state.value != VoiceState.SPEAKING
            resetListening()
            if (abandoned) piperRelease()
        }
    }

    /** A handoff to a new listen or to playback keeps the warm model. */
    private fun resetListening() {
        clearRecognitionCallbacks()
        releaseActiveListening()
        if (_state.value == VoiceState.LISTENING) _state.value = VoiceState.IDLE
    }

    /**
     * [hold]: more of the same reply follows. Audio focus and the barge-in microphone then stay on between the pieces
     * (music does not pump, the user can interrupt at any moment) until the next [speak], [endSpeech] or [stopSpeaking].
     *
     * Thread-safe because chat completion is delivered on the engine reader coroutine, not the UI thread.
     */
    fun speak(
        text: String,
        hold: Boolean = false,
        onDone: () -> Unit = {},
    ) {
        val plain = VoicePolicy.spokenText(text)
        onMain {
            if (plain.isBlank()) {
                onDone()
            } else {
                speakOnMain(plain, hold, onDone)
            }
        }
    }

    /** Approval prompts must not be rewritten by a generative voice service. */
    fun speakLocal(
        text: String,
        speaker: ReplySpeaker? = null,
        onDone: () -> Unit = {},
    ) {
        val plain = VoicePolicy.spokenText(text)
        onMain {
            if (plain.isBlank()) onDone() else speakOnMain(plain, false, onDone) { speaker }
        }
    }

    /** Nothing follows a held piece: give back audio focus and the microphone. Does nothing while a piece is spoken. */
    fun endSpeech() =
        onMain {
            if (held && pendingSpeech == null) stopSpeaking()
        }

    fun stopSpeaking() =
        onMain {
            if (destroyed) return@onMain
            held = false
            speechGeneration += 1
            currentUtteranceId = null
            pendingSpeech = null
            val done = pendingDone
            pendingDone = null
            runCatching { tts?.stop() }
            activePiper?.stop()
            activePiper = null
            stopBargeIn()
            abandonFocus()
            if (_state.value == VoiceState.SPEAKING) _state.value = VoiceState.IDLE
            // Invoked last: a completion handler may synchronously start the next utterance.
            done?.invoke()
        }

    fun setForeground(on: Boolean) {
        onMain {
            if (foreground == on) return@onMain
            foreground = on
            if (!on) pauseForBackground()
        }
    }

    fun shutdown() =
        onMain {
            if (destroyed) return@onMain
            handler.removeCallbacksAndMessages(null)
            foreground = false
            resetListening()
            stopSpeaking()
            releaseTts()
            piperRelease()
            destroyed = true
            _state.value = VoiceState.IDLE
        }

    private fun pauseForBackground() {
        // A listening interruption may still have a suspended reply waiting to resume.
        if (_state.value != VoiceState.IDLE || pendingSpeech != null) onSpeechCut?.invoke()
        resetListening()
        stopSpeaking()
        releaseTts()
        piperRelease()
    }

    private fun speakOnMain(
        text: String,
        hold: Boolean,
        onDone: () -> Unit,
        select: () -> ReplySpeaker? = { piper?.invoke() },
    ) {
        if (destroyed || !foreground) {
            onDone()
            return
        }
        resetListening()
        // The next piece of a held reply keeps the session; anything else starts clean.
        if (held && pendingSpeech == null) speechGeneration += 1 else stopSpeaking()
        held = hold
        pendingSpeech = text
        pendingDone = onDone
        val speaker = select()
        if (speaker == null) speakWithAndroid() else speakWithPiper(speaker, text)
    }

    /**
     * ADR-0052: when Piper is chosen and downloaded the controller hands it the text. [piperFailed] runs when it could
     * not start, and the same text is read with Android's voice: reading never goes silent.
     */
    var piper: (() -> ReplySpeaker?)? = null
    var piperFailed: () -> Unit = {}

    /** The phone took the audio away (a call, the app left the screen): drop what is queued, do not open the microphone. */
    var onSpeechCut: (() -> Unit)? = null

    /**
     * ADR-0054: voice mode sets this while it is open and "Sesle araya girme" is on. While Clavent speaks, the user's own
     * voice runs it (on the main thread); the screen hushes Clavent and opens the recogniser.
     */
    var onBargeIn: (() -> Unit)? = null
    private var bargeIn: BargeIn? = null

    private fun startBargeIn() {
        if (onBargeIn == null || bargeIn != null || !foreground || !canListen()) return
        lateinit var listener: BargeIn
        listener =
            BargeIn(context.assets) {
                handler.post { if (_state.value == VoiceState.SPEAKING && bargeIn === listener) onBargeIn?.invoke() }
            }
        bargeIn = listener
        listener.start()
    }

    private fun stopBargeIn() {
        val listener = bargeIn ?: return
        bargeIn = null
        listener.stop()
    }

    /** Warms the Piper model while the user talks (cold load is about 2 s). */
    var piperPreload: () -> Unit = {}

    /** Frees the Piper model when the app leaves the foreground. */
    var piperRelease: () -> Unit = {}
    private var activePiper: ReplySpeaker? = null

    private fun speakWithAndroid() {
        ensureTts()
        if (ttsReady) speakPending()
    }

    private fun speakWithPiper(
        speaker: ReplySpeaker,
        text: String,
    ) {
        if (!requestFocus()) {
            // A call or another recording owns the audio: the rest must not be read into it either.
            onSpeechCut?.invoke()
            finishSpeech()
            return
        }
        val generation = speechGeneration
        val utteranceId = "clavent-piper-$generation"
        currentUtteranceId = utteranceId
        activePiper = speaker
        _state.value = VoiceState.SPEAKING
        startBargeIn()
        speaker.speak(
            text,
            onStart = {},
            onDone = { spoken ->
                handler.post {
                    if (utteranceId != currentUtteranceId) return@post
                    activePiper = null
                    if (spoken) {
                        finishSpeech(utteranceId)
                    } else {
                        if (speaker is PiperSpeaker) piperFailed()
                        currentUtteranceId = null
                        speakWithAndroid()
                    }
                }
            },
        )
    }

    private fun ensureTts() {
        if (tts != null) return
        tts =
            TextToSpeech(context) { status ->
                val engine = tts
                if (destroyed || !foreground || status != TextToSpeech.SUCCESS || engine == null) {
                    if (engine != null) runCatching { engine.shutdown() }
                    if (tts === engine) {
                        tts = null
                        ttsReady = false
                    }
                    finishSpeech()
                    return@TextToSpeech
                }
                val preferred =
                    VoicePolicy.preferredLanguage(
                        engine.availableLanguages.orEmpty().map(Locale::toLanguageTag).toSet(),
                        Locale.getDefault().toLanguageTag(),
                    )
                if (preferred.isNotBlank()) engine.setLanguage(Locale.forLanguageTag(preferred))
                engine.setOnUtteranceProgressListener(
                    object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit

                        override fun onDone(utteranceId: String?) {
                            handler.post {
                                finishSpeech(utteranceId)
                            }
                        }

                        override fun onError(utteranceId: String?) {
                            handler.post {
                                finishSpeech(utteranceId)
                            }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(
                            utteranceId: String?,
                            errorCode: Int,
                        ) {
                            handler.post {
                                finishSpeech(utteranceId)
                            }
                        }
                    },
                )
                ttsReady = true
                if (foreground) speakPending() else releaseTts()
            }
    }

    private fun speakPending() {
        val text = pendingSpeech ?: return
        if (!foreground || !ttsReady) return
        if (!requestFocus()) {
            // A call or another recording owns the audio: the rest must not be read into it either.
            onSpeechCut?.invoke()
            finishSpeech()
            return
        }
        val generation = speechGeneration
        val utteranceId = "clavent-reply-$generation"
        currentUtteranceId = utteranceId
        _state.value = VoiceState.SPEAKING
        startBargeIn()
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId) ?: TextToSpeech.ERROR
        if (result == TextToSpeech.ERROR) finishSpeech(utteranceId)
    }

    private fun finishSpeech(utteranceId: String? = null) {
        if (utteranceId != null && utteranceId != currentUtteranceId) return
        val keep = held && utteranceId != null
        currentUtteranceId = null
        pendingSpeech = null
        val done = pendingDone
        pendingDone = null
        if (!keep) {
            held = false
            stopBargeIn()
            abandonFocus()
            if (_state.value == VoiceState.SPEAKING) _state.value = VoiceState.IDLE
        }
        done?.invoke()
    }

    private fun releaseTts() {
        held = false
        speechGeneration += 1
        currentUtteranceId = null
        pendingSpeech = null
        val done = pendingDone
        pendingDone = null
        val engine = tts
        tts = null
        ttsReady = false
        runCatching { engine?.stop() }
        runCatching { engine?.shutdown() }
        activePiper?.stop()
        activePiper = null
        stopBargeIn()
        abandonFocus()
        if (_state.value == VoiceState.SPEAKING) _state.value = VoiceState.IDLE
        done?.invoke()
    }

    private fun listenerFor(generation: Long) =
        object : RecognitionListener {
            private fun current() = generation == recognitionGeneration && !destroyed

            override fun onReadyForSpeech(params: Bundle?) {
                if (current()) _state.value = VoiceState.LISTENING
            }

            override fun onBeginningOfSpeech() {
                if (current()) speechDetected = true
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (current()) _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() = Unit

            override fun onPartialResults(partialResults: Bundle?) {
                if (!current()) return
                val text = firstResult(partialResults)
                if (text.isNotBlank()) speechDetected = true
                partialCallback?.invoke(text)
            }

            override fun onResults(results: Bundle?) {
                if (!current()) return
                val text = firstResult(results)
                alternatives = otherResults(results)
                val callback = finalCallback
                if (text.isBlank()) piperRelease()
                clearRecognitionCallbacks()
                releaseRecognizer()
                _state.value = VoiceState.IDLE
                callback?.invoke(text)
            }

            override fun onError(error: Int) {
                if (!current()) return
                val callback = errorCallback
                clearRecognitionCallbacks()
                releaseRecognizer()
                _state.value = VoiceState.IDLE
                piperRelease()
                callback?.invoke(mapSpeechError(error))
            }

            override fun onEvent(
                eventType: Int,
                params: Bundle?,
            ) = Unit
        }

    private fun clearRecognitionCallbacks() {
        // Invalidate late results before cancelling/releasing the recognizer can call back.
        recognitionGeneration += 1
        speechDetected = false
        _level.value = 0f
        partialCallback = null
        finalCallback = null
        errorCallback = null
    }

    private fun releaseRecognizer() {
        val engine = recognizer ?: return
        recognizer = null
        runCatching { engine.cancel() }
        runCatching { engine.destroy() }
    }

    private fun requestFocus(): Boolean {
        if (audioManager == null || hasFocus) return true
        val request =
            focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener { change ->
                    handler.post {
                        if (hasFocus &&
                            (
                                change == AudioManager.AUDIOFOCUS_LOSS ||
                                    change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                            )
                        ) {
                            onSpeechCut?.invoke()
                            stopSpeaking()
                        }
                    }
                }
                .build().also { focusRequest = it }
        hasFocus = audioManager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasFocus
    }

    private fun abandonFocus() {
        if (!hasFocus) return
        focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        hasFocus = false
    }

    /** What else the last take may have been, likeliest first; empty when the recogniser was sure or gave one guess. */
    var alternatives: List<String> = emptyList()
        private set

    /** Names the user is likely to say (apps); recognisers that know the hint listen for them. */
    var likelyWords: () -> List<String> = { emptyList() }

    private fun otherResults(bundle: Bundle?): List<String> = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.distinct().drop(1)

    private fun firstResult(bundle: Bundle?): String {
        return bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
    }

    private fun mapSpeechError(error: Int): VoiceError =
        when (error) {
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> VoiceError.PERMISSION
            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> VoiceError.NETWORK
            SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
            -> VoiceError.UNAVAILABLE
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH -> VoiceError.SILENCE
            else -> VoiceError.UNKNOWN
        }

    private inline fun onMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post { block() }
    }

    /**
     * ROADMAP 3b-3: a picked remote speech-to-text listener, wired by the app; null = Android recognition.
     * When it reports anything but silence the same take falls back to Android recognition below.
     */
    var remoteListenerProvider: (() -> RemoteListener?)? = null
    private var remoteListener: RemoteListener? = null

    private fun createRecognizer(): SpeechRecognizer = SpeechRecognizer.createSpeechRecognizer(context, RecognizerPick.bypass(context))

    private fun startRemoteListener(generation: Long): Boolean {
        val listener = remoteListenerProvider?.invoke() ?: return false
        remoteListener = listener
        _state.value = VoiceState.LISTENING
        listener.start(
            onLevel = { level ->
                onMain {
                    if (generation != recognitionGeneration || destroyed) return@onMain
                    if (level > VoiceVad.SPEECH_LEVEL) speechDetected = true
                    _level.value = level
                }
            },
            // The recorder calls from its own thread; SpeechRecognizer and the screen's state need the main one.
            onFinal = { text -> onMain { deliverRemoteText(generation, text) } },
            onError = { error -> onMain { deliverRemoteError(generation, error) } },
        )
        return true
    }

    private fun finishActiveListening() {
        val listener = remoteListener
        if (listener != null) listener.finish() else runCatching { recognizer?.stopListening() }
    }

    private fun releaseActiveListening() {
        remoteListener?.cancel()
        remoteListener = null
        releaseRecognizer()
    }

    private fun deliverRemoteText(
        generation: Long,
        text: String,
    ) {
        if (generation != recognitionGeneration || destroyed) return
        val callback = finalCallback
        if (text.isBlank()) piperRelease()
        clearRecognitionCallbacks()
        remoteListener = null
        _state.value = VoiceState.IDLE
        callback?.invoke(text)
    }

    private fun deliverRemoteError(
        generation: Long,
        error: VoiceError,
    ) {
        if (generation != recognitionGeneration || destroyed) return
        remoteListener = null
        if (error == VoiceError.SILENCE) {
            val callback = errorCallback
            clearRecognitionCallbacks()
            _state.value = VoiceState.IDLE
            piperRelease()
            callback?.invoke(error)
        } else {
            // The remote path failed (offline, timeout, provider error): Android recognition takes over.
            // Keep the callbacks but retire the remote listener's token before starting Android.
            _level.value = 0f
            speechDetected = false
            startAndroidListening(++recognitionGeneration)
        }
    }

    private fun startAndroidListening(generation: Long) {
        // Kept before the callbacks are cleared: a take that cannot start must still report back.
        val onError = errorCallback
        val engine =
            runCatching { createRecognizer() }.getOrElse { failure ->
                clearRecognitionCallbacks()
                _state.value = VoiceState.IDLE
                piperRelease()
                onError?.invoke(if (failure is SecurityException) VoiceError.PERMISSION else VoiceError.UNKNOWN)
                return
            }
        recognizer = engine
        engine.setRecognitionListener(listenerFor(generation))
        _state.value = VoiceState.LISTENING
        runCatching { engine.startListening(recognitionIntent()) }.onFailure { failure ->
            if (generation != recognitionGeneration || destroyed) return@onFailure
            clearRecognitionCallbacks()
            releaseRecognizer()
            _state.value = VoiceState.IDLE
            piperRelease()
            onError?.invoke(if (failure is SecurityException) VoiceError.PERMISSION else VoiceError.UNKNOWN)
        }
    }

    private val maxGuesses = 5

    private fun recognitionIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, maxGuesses)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val words = likelyWords()
                if (words.isNotEmpty()) putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, ArrayList(words))
            }
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, VoiceFlow.SEND_MS)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, VoiceFlow.SEND_MS)
        }
}
