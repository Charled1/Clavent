package dev.clavent.ui.settings

import dev.clavent.chat.SkillDrafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** C-3: the chat "open draft" handoff is consumed once, keyed by its request id — never stale. */
class SkillDraftHandoffTest {
    private val draft = SkillDrafts.Draft("my-skill", "desc", "body", "abc123")
    private val drafts = listOf(draft)

    @Test fun `offered draft previews once and is then consumed`() {
        val handoff = SkillDraftHandoff()
        handoff.offer("my-skill")
        assertEquals(draft, draftPreviewFor(handoff, drafts))
        assertNull("a consumed request must not reopen", draftPreviewFor(handoff, drafts))
        assertNull(handoff.take(handoff.request?.id ?: -1))
    }

    @Test fun `a stale request id cannot consume a newer offer`() {
        val handoff = SkillDraftHandoff()
        handoff.offer("my-skill")
        val staleId = handoff.request!!.id
        handoff.offer("my-skill")
        assertNull(handoff.take(staleId))
        assertEquals(draft, draftPreviewFor(handoff, drafts))
    }

    @Test fun `a newer offer replaces the pending one`() {
        val handoff = SkillDraftHandoff()
        handoff.offer("gone")
        handoff.offer("my-skill")
        assertEquals(draft, draftPreviewFor(handoff, drafts))
    }

    @Test fun `no offer and unknown draft preview nothing`() {
        val handoff = SkillDraftHandoff()
        assertNull(draftPreviewFor(handoff, drafts))
        handoff.offer("unknown")
        assertNull(draftPreviewFor(handoff, drafts))
        assertNull("consumed even when the draft is gone", draftPreviewFor(handoff, drafts))
    }

    @Test fun `request ids increase per offer`() {
        val handoff = SkillDraftHandoff()
        handoff.offer("a")
        val first = handoff.request!!.id
        handoff.offer("b")
        assertTrue(handoff.request!!.id > first)
    }
}
