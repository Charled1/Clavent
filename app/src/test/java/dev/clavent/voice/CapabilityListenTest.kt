package dev.clavent.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP 3b-3: a remote speech-to-text take records on the phone and ends on its own — after
 * speech plus a quiet tail, at the length cap, or as silence when nothing was said — and ships as
 * a plain WAV the provider can transcribe.
 */
class CapabilityListenTest {
    @Test fun `a take ends after speech and the quiet tail`() {
        assertTrue(VoiceVad.ended(speechSeen = true, quietMs = VoiceFlow.SEND_MS, elapsedMs = 5_000L))
        assertFalse(VoiceVad.ended(speechSeen = true, quietMs = VoiceFlow.SEND_MS - 1, elapsedMs = 5_000L))
    }

    @Test fun `a take with no speech at all ends as silence`() {
        assertTrue(VoiceVad.silent(speechSeen = false, elapsedMs = VoiceFlow.HANDS_FREE_SILENCE_MS))
        assertFalse(VoiceVad.silent(speechSeen = false, elapsedMs = VoiceFlow.HANDS_FREE_SILENCE_MS - 1))
        assertFalse(VoiceVad.silent(speechSeen = true, elapsedMs = VoiceFlow.HANDS_FREE_SILENCE_MS))
    }

    @Test fun `no take runs past the length cap`() {
        assertTrue(VoiceVad.ended(speechSeen = true, quietMs = 0L, elapsedMs = VoiceVad.MAX_MS))
        assertFalse(VoiceVad.ended(speechSeen = true, quietMs = 0L, elapsedMs = VoiceVad.MAX_MS - 1))
    }

    @Test fun `speech level is the loudest sample of a chunk`() {
        assertEquals(0f, VoiceVad.level(shortArrayOf()))
        assertEquals(0.5f, VoiceVad.level(shortArrayOf(0, 16_384, -100)), 0.0001f)
        assertEquals(1f, VoiceVad.level(shortArrayOf(-32_768)), 0.0001f)
    }

    @Test fun `recorded pcm is wrapped as a wav with a matching header`() {
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0)
        val wav = WavFiles.wav(pcm, WavFiles.RATE)

        assertEquals(WavFiles.HEADER_BYTES + pcm.size, wav.size)
        assertArrayEquals(byteArrayOf(82, 73, 70, 70), wav.copyOfRange(0, 4)) // RIFF
        assertArrayEquals(byteArrayOf(87, 65, 86, 69), wav.copyOfRange(8, 12)) // WAVE
        assertArrayEquals(pcm, wav.copyOfRange(WavFiles.HEADER_BYTES, wav.size))
    }

    @Test fun `the probe take is a short silent wav`() {
        val wav = WavFiles.silent(WavFiles.RATE, 250)
        assertEquals(WavFiles.HEADER_BYTES + WavFiles.RATE * 2 * 250 / 1_000, wav.size)
        assertTrue(wav.copyOfRange(WavFiles.HEADER_BYTES, wav.size).all { it == 0.toByte() })
    }
}
