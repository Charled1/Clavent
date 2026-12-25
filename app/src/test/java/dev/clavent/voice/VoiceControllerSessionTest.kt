package dev.clavent.voice

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer
import kotlin.concurrent.thread

/** Voice dialogue 2026-12-17: a reply spoken in pieces is one session, and a failed remote take never goes silent. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class VoiceControllerSessionTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val audio = app.getSystemService(AudioManager::class.java)

    private class FakeSpeaker : ReplySpeaker {
        val said = ArrayList<String>()
        var done: (Boolean) -> Unit = {}

        override fun speak(
            text: String,
            onStart: () -> Unit,
            onDone: (spoken: Boolean) -> Unit,
        ) {
            said += text
            done = onDone
        }

        override fun stop() = Unit
    }

    private val speaker = FakeSpeaker()
    private val voice =
        VoiceController(app).also {
            it.piper = { speaker }
            it.setForeground(true)
        }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun pieceEnds() {
        speaker.done(true)
        idle()
    }

    @Test fun `audio focus stays between the pieces of a held reply and goes back at the end`() {
        var ended = 0
        voice.speak("Bir.", hold = true) { ended++ }
        pieceEnds()
        assertEquals(1, ended)
        assertEquals(VoiceState.SPEAKING, voice.state.value)
        assertNull(shadowOf(audio).lastAbandonedAudioFocusRequest)

        voice.speak("İki.", hold = true) { ended++ }
        voice.endSpeech() // a piece is being spoken: nothing is cut
        assertEquals(VoiceState.SPEAKING, voice.state.value)
        pieceEnds()
        assertEquals(listOf("Bir.", "İki."), speaker.said)
        assertEquals(2, ended)

        voice.endSpeech()
        assertEquals(VoiceState.IDLE, voice.state.value)
        assertNotNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    @Test fun `a plain reply still gives everything back by itself`() {
        voice.speak("Bir.")
        pieceEnds()
        assertEquals(VoiceState.IDLE, voice.state.value)
        assertNotNull(shadowOf(audio).lastAbandonedAudioFocusRequest)
    }

    @Test fun `a call that takes the audio is reported before the piece ends`() {
        val events = ArrayList<String>()
        voice.onSpeechCut = { events += "cut" }
        voice.speak("Bir.", hold = true) { events += "done" }
        shadowOf(audio).lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        idle()
        assertEquals(listOf("cut", "done"), events)
        assertEquals(VoiceState.IDLE, voice.state.value)
    }

    @Test fun `a reply refused audio focus is reported too`() {
        shadowOf(audio).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val events = ArrayList<String>()
        voice.onSpeechCut = { events += "cut" }
        voice.speak("Bir.", hold = true) { events += "done" }
        assertEquals(listOf("cut", "done"), events)
        assertTrue(speaker.said.isEmpty())
    }

    private fun enableRecognition() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognition = ComponentName(app.packageName, "Recognition")
        shadowOf(app.packageManager).addServiceIfNotPresent(recognition)
        shadowOf(app.packageManager).addIntentFilterForService(recognition, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    @Test fun `leaving during an interruption discards the suspended reply before the microphone closes`() {
        enableRecognition()
        var cutAt: VoiceState? = null
        voice.onSpeechCut = { cutAt = voice.state.value }
        voice.startListening({}, {}, {})
        voice.setForeground(false)
        assertEquals(VoiceState.LISTENING, cutAt)
        assertEquals(VoiceState.IDLE, voice.state.value)
    }

    @Test fun `Android partial words survive an empty update until the take ends`() {
        enableRecognition()
        voice.startListening({}, {}, {})
        idle()
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        recognizer.triggerOnPartialResults(
            Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("bir dakika"))
            },
        )
        recognizer.triggerOnPartialResults(Bundle())
        assertTrue(voice.speechDetected)
        recognizer.triggerOnResults(Bundle())
        assertEquals(false, voice.speechDetected)
    }

    @Test fun `a brief remote onset survives quiet and a previous take cannot interrupt the next one`() {
        enableRecognition()
        var level: (Float) -> Unit = {}
        voice.remoteListenerProvider = {
            object : RemoteListener {
                override fun start(
                    onLevel: (Float) -> Unit,
                    onFinal: (String) -> Unit,
                    onError: (VoiceError) -> Unit,
                ) {
                    level = onLevel
                }

                override fun finish() = Unit

                override fun cancel() = Unit
            }
        }
        voice.startListening({}, {}, {})
        level(0.01f)
        assertEquals(false, voice.speechDetected)
        level(0.5f)
        level(0f)
        assertTrue(voice.speechDetected)
        val stale = level
        voice.startListening({}, {}, {})
        stale(0.8f)
        assertEquals(false, voice.speechDetected)
        level(0.8f)
        assertTrue(voice.speechDetected)
        voice.cancelListening()
        assertEquals(false, voice.speechDetected)
    }

    @Test fun `remote results reach the screen on the main thread, whichever thread the recorder uses`() {
        enableRecognition()
        var report: (VoiceError) -> Unit = {}
        voice.remoteListenerProvider = {
            object : RemoteListener {
                override fun start(
                    onLevel: (Float) -> Unit,
                    onFinal: (String) -> Unit,
                    onError: (VoiceError) -> Unit,
                ) {
                    report = onError
                }

                override fun finish() = Unit

                override fun cancel() = Unit
            }
        }
        var on: Thread? = null
        var error: VoiceError? = null
        voice.startListening({}, {}, {
            on = Thread.currentThread()
            error = it
        })
        assertEquals(VoiceState.LISTENING, voice.state.value)
        thread { report(VoiceError.SILENCE) }.join()
        idle()
        assertEquals(VoiceError.SILENCE, error)
        assertEquals(Looper.getMainLooper().thread, on)
    }
}
