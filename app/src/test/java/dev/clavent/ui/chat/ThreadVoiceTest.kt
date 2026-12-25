package dev.clavent.ui.chat

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadVoiceTest {
    @Test fun returningToTextPreservesTypedAndUnsentSpeechWithoutSending() {
        assertEquals("typed speech", voiceDraftText("typed", " speech "))
        assertEquals("typed ", voiceDraftText("typed ", null))
        assertEquals("speech", voiceDraftText("", "speech"))
        val source = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        val keyboard = source.substringAfter("onKeyboard = {").substringBefore("},")
        assertTrue("pendingSince = null" in keyboard && "app.voice.cancelListening()" in keyboard)
        assertFalse("send(" in keyboard)
    }

    @Test fun voiceAndTextUseTheSameTurnWithTheSameContextAndAttachments() {
        val source = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        val composer = source.substringAfter("fun ChatComposer(")
        assertTrue("ThreadVoice(" in composer && "app.chat.send(" in composer)
        assertTrue("speak = voice" in composer && "prefix + body + Attachments.note(attached)" in composer)
        assertFalse("app.chat.newChat(" in composer)
    }
}
