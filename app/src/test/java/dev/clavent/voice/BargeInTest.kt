package dev.clavent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** ADR-0054: while Clavent speaks in voice mode, the user's own voice (not Clavent's echo) makes it stop and listen. */
class BargeInTest {
    // 512 samples at 16 kHz = 32 ms per frame.
    private fun detector() = BargeInDetector(frameMs = 32, warmupMs = 500, needMs = 320, threshold = 0.6f)

    private fun BargeInDetector.feedAll(
        prob: Float,
        frames: Int,
    ): Boolean = (1..frames).map { feed(prob) }.any { it }

    @Test fun `steady speech after the warm-up triggers once`() {
        val d = detector()
        assertFalse(d.feedAll(0f, 16)) // 512 ms of quiet
        assertFalse(d.feedAll(0.9f, 9)) // 288 ms: not yet
        assertTrue(d.feed(0.9f)) // 320 ms
        assertFalse(d.feedAll(0.9f, 20)) // only once
    }

    @Test fun `speech inside the warm-up never counts (the start of Orion's own voice)`() {
        val d = detector()
        assertFalse(d.feedAll(0.95f, 15)) // 480 ms, all inside the warm-up
        assertFalse(d.feedAll(0.95f, 9)) // counting starts only after it
        assertTrue(d.feed(0.95f))
    }

    @Test fun `a short burst or a dip resets the count`() {
        val d = detector()
        d.feedAll(0f, 16)
        assertFalse(d.feedAll(0.9f, 8))
        assertFalse(d.feed(0.2f))
        assertFalse(d.feedAll(0.9f, 9))
        assertTrue(d.feed(0.9f))
    }

    @Test fun `quiet or uncertain sound never triggers`() {
        val d = detector()
        assertFalse(d.feedAll(0.55f, 200))
    }

    @Test fun `the bundled VAD model is the pinned Silero int8 file`() {
        val model = File("src/main/assets/${BargeIn.VAD_MODEL}")
        val sha = MessageDigest.getInstance("SHA-256").digest(model.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("c36d490aff5ab924ca6c7aeec4d8f6bd3d22db6fa17611b9c5b17eae58ac3a20", sha)
    }

    private fun src(path: String) =
        File("../voice/src/main/java/dev/clavent/$path")
            .let { if (it.isFile) it else File("src/main/java/dev/clavent/$path") }.readText()

    @Test fun `the controller listens for barge-in only while speaking, and stops it before the recogniser`() {
        val c = src("voice/VoiceController.kt")
        assertTrue("var onBargeIn" in c && "startBargeIn()" in c && "stopBargeIn()" in c)
        val listen = c.substringAfter("fun startListening(").substringBefore("fun stopListening")
        assertTrue("stopSpeaking()" in listen) // stopSpeaking stops the barge-in microphone first
        val stop = c.substringAfter("fun stopSpeaking()").substringBefore("fun setForeground")
        assertTrue("stopBargeIn()" in stop)
    }

    @Test fun `voice mode hands barge-in to the controller only when the setting is on, and clears it on close`() {
        val s = src("assistant/VoiceModeScreen.kt")
        assertTrue("voice.onBargeIn = if (bargeIn && started)" in s)
        assertTrue("voice.onBargeIn = null" in s)
    }
}
