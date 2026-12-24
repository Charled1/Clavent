package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenCode audit P0.1: after Stop, the dsh chat sent its internal wrap-up prompt as a user bubble, restarted the engine
 * for it and showed "Thinking…" after "Stopped." (forever when the engine did not answer). Stop now means stop on dsh;
 * the next message resumes the session. Legacy engines keep the M-10 wrap-up.
 */
class StopPolicyTest {
    @Test
    fun `a stopped dsh turn gets no wrap-up turn`() {
        assertFalse(wrapsUpAfterStop(dsh = true, hadActivity = true))
        assertFalse(wrapsUpAfterStop(dsh = true, hadActivity = false))
    }

    /** G1/D5: a stopped turn announces nothing, and its streamed text is never replayed by the next turn. */
    @Test
    fun `stopped turns produce no reply`() {
        assertEquals("", turnReply(doneText = "partial", lastReplyText = "partial", stopped = true))
        assertEquals("", turnReply(doneText = null, lastReplyText = "stale", stopped = true))
    }

    @Test
    fun `unstopped turns keep the done-text and last-reply fallbacks`() {
        assertEquals("done", turnReply(doneText = "done", lastReplyText = "streamed", stopped = false))
        assertEquals("streamed", turnReply(doneText = null, lastReplyText = "streamed", stopped = false))
        assertEquals("", turnReply(doneText = null, lastReplyText = null, stopped = false))
    }

    @Test
    fun `legacy engines keep the wrap-up only after activity`() {
        assertTrue(wrapsUpAfterStop(dsh = false, hadActivity = true))
        assertFalse(wrapsUpAfterStop(dsh = false, hadActivity = false))
    }
}
