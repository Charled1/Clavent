package dev.clavent.assistant

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * ADR-0053: the platform requires an assistant to name a recognizer, and choosing Clavent can make it the phone's
 * default. It forwards to a real recognizer (Google first) so other apps and Clavent's own microphone keep working.
 */
class ClaventRecognitionService : RecognitionService() {
    private var inner: SpeechRecognizer? = null

    override fun onStartListening(
        intent: Intent,
        callback: Callback,
    ) {
        val target = RecognizerPick.component(this)
        if (target == null) {
            callback.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
            return
        }
        inner?.destroy()
        inner =
            SpeechRecognizer.createSpeechRecognizer(this, target).apply {
                setRecognitionListener(
                    object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = runCatching { callback.readyForSpeech(params ?: Bundle()) }.let { }

                        override fun onBeginningOfSpeech() = runCatching { callback.beginningOfSpeech() }.let { }

                        override fun onRmsChanged(rmsdB: Float) = runCatching { callback.rmsChanged(rmsdB) }.let { }

                        override fun onBufferReceived(buffer: ByteArray?) = runCatching { callback.bufferReceived(buffer ?: ByteArray(0)) }.let { }

                        override fun onEndOfSpeech() = runCatching { callback.endOfSpeech() }.let { }

                        override fun onError(error: Int) = runCatching { callback.error(error) }.let { }

                        override fun onResults(results: Bundle?) = runCatching { callback.results(results ?: Bundle()) }.let { }

                        override fun onPartialResults(partialResults: Bundle?) = runCatching { callback.partialResults(partialResults ?: Bundle()) }.let { }

                        override fun onEvent(
                            eventType: Int,
                            params: Bundle?,
                        ) = Unit
                    },
                )
                startListening(intent)
            }
    }

    override fun onStopListening(callback: Callback) {
        inner?.stopListening()
    }

    override fun onCancel(callback: Callback) {
        inner?.cancel()
    }

    override fun onDestroy() {
        inner?.destroy()
        inner = null
        super.onDestroy()
    }
}
