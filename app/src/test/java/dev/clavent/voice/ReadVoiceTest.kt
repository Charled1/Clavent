package dev.clavent.voice

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ADR-0052: Piper reads only when chosen, complete and loadable; otherwise Android's voice reads, never silence. */
class ReadVoiceTest {
    @Test fun `Android voice is the default`() {
        assertEquals(ReadVoice.ANDROID, ReadVoice.parse(null))
        assertEquals(ReadVoice.ANDROID, ReadVoice.parse("nonsense"))
        assertEquals(ReadVoice.PIPER, ReadVoice.parse("PIPER"))
    }

    @Test fun `Piper reads only when chosen, downloaded and not failed`() {
        assertTrue(ReadVoice.usePiper(ReadVoice.PIPER, ready = true, failed = false))
        assertFalse(ReadVoice.usePiper(ReadVoice.ANDROID, ready = true, failed = false))
        assertFalse(ReadVoice.usePiper(ReadVoice.PIPER, ready = false, failed = false))
        assertFalse(ReadVoice.usePiper(ReadVoice.PIPER, ready = true, failed = true))
    }

    @Test fun `percent of a download`() {
        assertEquals(0, ReadVoice.percent(0, 0))
        assertEquals(50, ReadVoice.percent(50, 100))
        assertEquals(100, ReadVoice.percent(100, 100))
    }

    private fun src(path: String) =
        File("../voice/src/main/java/dev/clavent/$path")
            .let { if (it.isFile) it else File("src/main/java/dev/clavent/$path") }.readText()

    @Test fun `the controller falls back to Android TTS when Piper cannot speak`() {
        val controller = src("voice/VoiceController.kt")
        assertTrue("piper fallback", "speakWithAndroid" in controller && "piper?.invoke()" in controller)
        assertTrue("stop stops piper too", "activePiper?.stop()" in controller)
    }

    @Test fun `release keeps sherpa-onnx classes the native library reads by name`() {
        // Device check 2026-12-06: R8 renamed the config fields and newFromFile aborted with "fid == null".
        val rules = File("proguard-rules.pro").readText()
        assertTrue("-keep class com.k2fsa.sherpa.onnx.** { *; }" in rules)
    }

    @Test fun `the AAR still carries espeak-ng so Piper can turn Turkish text into phonemes`() {
        // Device check 2026-12-06: sherpa-onnx 2.x dropped espeak-ng ("phoneme_codepoints is empty"); 1.13.8 is the last with it.
        val gradle = File("build.gradle.kts").readText()
        assertTrue("libs/sherpa-onnx-1.13.8-static.aar" in gradle)
        assertFalse("sherpa-onnx-2." in gradle)
    }

    @Test fun `audio chunks reach a named callback class the native library can call by signature`() {
        // Device check 2026-12-06: a lambda had no invoke([F)Ljava/lang/Integer; and generateWithCallback aborted.
        val piper = src("voice/PiperVoice.kt")
        assertTrue("class PiperChunks" in piper && "override fun invoke(samples: FloatArray): Int" in piper)
        assertTrue("generateWithCallback(text, 0, 1.0f, chunks)" in piper)
    }

    @Test fun `opening the microphone warms the Piper model so the first reply starts fast`() {
        // Device check 2026-12-06: cold first voice 2257 ms (model load), warm 294 ms.
        val controller = src("voice/VoiceController.kt")
        val listen = controller.substringAfter("fun startListening(").substringBefore("fun stopListening")
        assertTrue("piperPreload()" in listen)
        val piper = src("voice/PiperVoice.kt")
        assertTrue("fun preload()" in piper && "speaker.preload()" in piper)
        assertTrue("voice.piperPreload = { piperVoice.preload() }" in sourceText("src/main/java/dev/clavent/ClaventApp.kt"))
    }
}
