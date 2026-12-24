package dev.clavent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasarım 5 · ses: 1.5 s ring before a spoken message goes; hands-free ends on "tamam Clavent" or 10 s of silence. */
class VoiceFlowTest {
    @Test fun theRingFillsInOneAndAHalfSeconds() {
        assertEquals(0f, VoiceFlow.ring(0), 0.001f)
        assertEquals(0.5f, VoiceFlow.ring(750), 0.001f)
        assertEquals(1f, VoiceFlow.ring(1500), 0.001f)
        assertEquals(1f, VoiceFlow.ring(9000), 0.001f)
    }

    @Test fun tamamOrionEndsTheTalkAndWhatCameBeforeIsStillSent() {
        assertEquals(VoiceFlow.Heard("yarın hava nasıl", true), VoiceFlow.heard("yarın hava nasıl tamam Orion"))
        assertEquals(VoiceFlow.Heard("", true), VoiceFlow.heard("Tamam, Orion."))
        assertEquals(VoiceFlow.Heard("tamam", false), VoiceFlow.heard("tamam"))
        assertEquals(VoiceFlow.Heard("tamam orion'a sor", false), VoiceFlow.heard("tamam orion'a sor"))
    }

    @Test fun tamamClaventEndsTheTalkInTheSpellingsSpeechRecognitionGives() {
        assertEquals(VoiceFlow.Heard("yarın hava nasıl", true), VoiceFlow.heard("yarın hava nasıl tamam Clavent"))
        assertEquals(VoiceFlow.Heard("", true), VoiceFlow.heard("Tamam, Klavent."))
        assertEquals(VoiceFlow.Heard("", true), VoiceFlow.heard("tamam kla vent"))
        assertEquals(VoiceFlow.Heard("tamam clavent'e sor", false), VoiceFlow.heard("tamam clavent'e sor"))
    }

    @Test fun silenceEndsHandsFreeOnlyAfterTenSeconds() {
        assertFalse(VoiceFlow.silenceEnds(listeningForMs = 5_000))
        assertTrue(VoiceFlow.silenceEnds(listeningForMs = 10_000))
    }
}
