package dev.clavent.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** G0/S3: exported entry activities honor only allowlisted extras from outside. */
class EntryIntentsTest {
    private val voiceAction = QuickChatActivity.ACTION_VOICE

    @Test fun `external intents cannot inject prompt context or voice`() {
        assertNull(EntryIntents.quickPrompt(internalEntry = false, prompt = "injected"))
        assertNull(EntryIntents.quickContext(internalEntry = false, context = "screen text"))
        assertFalse(EntryIntents.quickVoice(internalEntry = false, voiceExtra = true, action = null, voiceAction = voiceAction))
        assertFalse(
            EntryIntents.quickVoice(
                internalEntry = false,
                voiceExtra = true,
                action = "android.intent.action.SEND",
                voiceAction = voiceAction,
            ),
        )
    }

    @Test fun `internal intents keep prompt context and voice`() {
        assertEquals("typed", EntryIntents.quickPrompt(internalEntry = true, prompt = "typed"))
        assertEquals("ctx", EntryIntents.quickContext(internalEntry = true, context = "ctx"))
        assertTrue(EntryIntents.quickVoice(internalEntry = true, voiceExtra = true, action = null, voiceAction = voiceAction))
        assertFalse(EntryIntents.quickVoice(internalEntry = true, voiceExtra = false, action = null, voiceAction = voiceAction))
    }

    @Test fun `voice shortcut action is honored without the internal marker`() {
        assertTrue(EntryIntents.quickVoice(internalEntry = false, voiceExtra = false, action = voiceAction, voiceAction = voiceAction))
    }

    @Test fun `context is capped`() {
        val capped = EntryIntents.quickContext(internalEntry = true, context = "x".repeat(5_000))
        assertEquals(EntryIntents.MAX_CONTEXT_CHARS, capped!!.length)
    }

    @Test fun `proposal ids are shape-checked`() {
        assertEquals("p1_AB-2", EntryIntents.proposalId("p1_AB-2"))
        assertNull(EntryIntents.proposalId(null))
        assertNull(EntryIntents.proposalId("  "))
        assertNull(EntryIntents.proposalId("a/b"))
        assertNull(EntryIntents.proposalId("x".repeat(65)))
    }
}
