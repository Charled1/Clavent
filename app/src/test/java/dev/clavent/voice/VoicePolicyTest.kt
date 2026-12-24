package dev.clavent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePolicyTest {
    @Test fun stripsMarkdownAndCodeButKeepsWords() {
        val text = VoicePolicy.spokenText("**Merhaba** `dünya`\n\n```kotlin\nval x = 1\n```\n[Bağlantı](https://example.com)")
        assertEquals("Merhaba dünya Bağlantı", text)
    }

    @Test fun boundsVeryLongReplies() {
        assertEquals(VoicePolicy.MAX_SPEECH_CHARS, VoicePolicy.spokenText("x".repeat(5_000)).length)
        assertTrue(VoicePolicy.spokenText("   \n ").isEmpty())
    }

    @Test fun prefersTurkishThenTheDeviceDefaultOnly() {
        assertEquals("tr-TR", VoicePolicy.preferredLanguage(setOf("en-US", "tr-TR"), "en-US"))
        assertEquals("tr", VoicePolicy.preferredLanguage(setOf("en-US", "tr"), "en-US"))
        assertEquals("en-US", VoicePolicy.preferredLanguage(setOf("en-US"), "en-US"))
        assertEquals("", VoicePolicy.preferredLanguage(setOf("en-US"), "de-DE"))
        assertEquals("", VoicePolicy.preferredLanguage(emptySet(), "en-US"))
    }
}
