package dev.clavent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** ADR-0055: saying "Clavent" opens the assistant sheet; off by default, never while Clavent itself uses the microphone. */
class WakeWordTest {
    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun `the bundled spotter is the official gigaspeech model not the mobile export that aborts in 1-13-8, pinned`() {
        val dir = File("src/main/assets/kws")
        val expected =
            mapOf(
                WakeWord.ENCODER to "1e721676515bcd42a186979733981213c66c80db680e1cc582dfedf3be76e678",
                WakeWord.DECODER to "f61ebd3eed3773a44d088d53dfae92dbb6aec4839f4dcaee2d402414741663a3",
                WakeWord.JOINER to "eae9da0c7e1e6c6a3f4cc42d167899c388f6c6701b94cb96320e4f55df79624c",
                WakeWord.TOKENS to "fd2ded4050a55d2b1578870ba8697d02371980217806b7558bd0a5cc60f3ba53",
            )
        expected.forEach { (path, hash) -> assertEquals(path, hash, sha(File(dir.parentFile, path))) }
    }

    @Test fun `every keyword line is CLAVENT or ORION spelled with tokens the model knows`() {
        val tokens = File("src/main/assets/kws/tokens.txt").readLines().map { it.substringBefore(' ') }.toSet()
        val lines = File("src/main/assets/${WakeWord.KEYWORDS}").readLines().filter { it.isNotBlank() }
        assertTrue(lines.size >= 2)
        assertTrue("the brand wake word is spotted", lines.count { it.endsWith(" @CLAVENT") } >= 2)
        lines.forEach { line ->
            assertTrue(line, line.endsWith(" @CLAVENT") || line.endsWith(" @ORION"))
            line.substringBefore(" @").split(' ').forEach { t -> assertTrue("$t in $line", t in tokens) }
        }
    }

    @Test fun `listens only when on, allowed, and Orion is not using the microphone itself`() {
        assertTrue(WakeWord.shouldListen(enabled = true, micGranted = true, surfacesOpen = 0, voiceIdle = true))
        assertFalse(WakeWord.shouldListen(enabled = false, micGranted = true, surfacesOpen = 0, voiceIdle = true))
        assertFalse(WakeWord.shouldListen(enabled = true, micGranted = false, surfacesOpen = 0, voiceIdle = true))
        assertFalse(WakeWord.shouldListen(enabled = true, micGranted = true, surfacesOpen = 1, voiceIdle = true))
        assertFalse(WakeWord.shouldListen(enabled = true, micGranted = true, surfacesOpen = 0, voiceIdle = false))
    }

    @Test fun `low-power mode pauses listening (U3)`() {
        assertFalse(
            WakeWord.shouldListen(enabled = true, micGranted = true, surfacesOpen = 0, voiceIdle = true, powerSave = true),
        )
        assertTrue(
            WakeWord.shouldListen(enabled = true, micGranted = true, surfacesOpen = 0, voiceIdle = true, powerSave = false),
        )
    }

    @Test fun `the result counts only the CLAVENT and ORION keywords`() {
        assertTrue(WakeWord.isWake("CLAVENT"))
        assertTrue(WakeWord.isWake("ORION"))
        assertFalse(WakeWord.isWake(""))
        assertFalse(WakeWord.isWake("HELLO WORLD"))
    }

    private fun main(path: String) =
        listOf(File("../voice/src/main/$path"), File("../settings/src/main/$path"), File("src/main/$path"))
            .first { it.isFile }.readText()

    @Test fun `the service is private, typed microphone, and the setting is off by default`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val service = manifest.substringAfter("android:name=\".voice.WakeWordService\"").substringBefore("/>")
        assertTrue("android:exported=\"false\"" in service)
        assertTrue("android:foregroundServiceType=\"microphone\"" in service)
        assertTrue("android.permission.FOREGROUND_SERVICE_MICROPHONE" in manifest)
        assertTrue("prefs.getBoolean(\"wakeWord\", false)" in main("java/dev/clavent/settings/AppSettings.kt"))
    }

    @Test fun `waking on the lock screen arms the owner gate like the power key`() {
        val svc = main("java/dev/clavent/voice/WakeWordService.kt")
        assertTrue("ownerGate.arm()" in svc && "isKeyguardLocked" in svc)
        assertTrue("AssistSheetActivity" in svc)
    }

    @Test fun `a run that died in native code turns the wake word off instead of crashing again`() {
        // Device check 2026-12-06: the -mobile encoder aborted in onnxruntime and START_STICKY restarted it in a loop.
        assertTrue(WakeWord.disableAfterCrash(loopWasRunning = true))
        assertFalse(WakeWord.disableAfterCrash(loopWasRunning = false))
        val svc = main("java/dev/clavent/voice/WakeWordService.kt")
        assertTrue("WakeWord.disableAfterCrash(" in svc && "setWakeWord(false)" in svc)
        val spotter = main("java/dev/clavent/voice/WakeWord.kt")
        assertTrue("onRunning(true)" in spotter && "onRunning(false)" in spotter)
    }
}
