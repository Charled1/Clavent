package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tasarım turu 5 (onay sayfası): "Bu sohbette 10 dk tekrar sorma" covers message and screen approvals only; money and
 * lock always ask, with a fingerprint (or the phone's own PIN).
 */
class ApprovalQuietTest {
    private var now = 1_000_000L
    private val quiet = ApprovalQuiet { now }

    @Test fun `nothing is quiet until the user asks for it`() {
        assertFalse(quiet.covers(ApprovalKind.MESSAGE))
        assertFalse(quiet.covers(ApprovalKind.SCREEN))
    }

    @Test fun `ten quiet minutes cover message and screen, never money, lock, system or other`() {
        quiet.start()
        assertTrue(quiet.covers(ApprovalKind.MESSAGE))
        assertTrue(quiet.covers(ApprovalKind.SCREEN))
        listOf(ApprovalKind.MONEY, ApprovalKind.LOCK, ApprovalKind.SYSTEM, ApprovalKind.OTHER).forEach { assertFalse(quiet.covers(it)) }
        now += 10 * 60_000L - 1
        assertTrue(quiet.covers(ApprovalKind.MESSAGE))
        now += 1
        assertFalse(quiet.covers(ApprovalKind.MESSAGE))
    }

    @Test fun `remaining time counts down from the full window for the settings row`() {
        assertEquals(0L, quiet.remainingMs())
        quiet.start()
        assertEquals(ApprovalQuiet.WINDOW_MS, quiet.remainingMs())
        now += 3 * 60_000L
        assertEquals(ApprovalQuiet.WINDOW_MS - 3 * 60_000L, quiet.remainingMs())
        now += ApprovalQuiet.WINDOW_MS
        assertEquals(0L, quiet.remainingMs())
        quiet.start()
        quiet.clear()
        assertEquals(0L, quiet.remainingMs())
    }

    @Test fun `switching chats ends the quiet window`() {
        quiet.start()
        quiet.clear()
        assertFalse(quiet.covers(ApprovalKind.SCREEN))
    }

    @Test fun `a card that must always ask is never skipped by the window`() {
        quiet.start()
        assertFalse(ApprovalCenter.quietSkips(quiet, ApprovalKind.MESSAGE, alwaysAsk = true))
        assertTrue(ApprovalCenter.quietSkips(quiet, ApprovalKind.MESSAGE, alwaysAsk = false))
    }

    @Test fun `a default-derived outward screen card is skipped by the quiet window, a stored ask is not`() {
        quiet.start()
        // Default-derived outward asks (no stored rule) go through the normal path: the user's own
        // "10 dk sorma" tick covers them. An explicit stored ASK rule is AlwaysAsk and still shows.
        assertTrue(ApprovalCenter.quietSkips(quiet, ApprovalKind.SCREEN, alwaysAsk = false))
        assertFalse(ApprovalCenter.quietSkips(quiet, ApprovalKind.SCREEN, alwaysAsk = true))
    }

    private fun outwardVerdict(
        verdict: TaskCalls.Verdict,
        outward: Boolean,
        fullActive: Boolean,
        hasGrant: Boolean,
    ): TaskCalls.Verdict = ApprovalCenter.outwardVerdict(verdict, outward, fullActive, hasGrant)

    @Test fun `outward verdict asks under auto, passes under full approval and task grants`() {
        val approve = TaskCalls.Verdict.APPROVE
        val ask = TaskCalls.Verdict.ASK
        // Auto mode (APPROVE came from auto): outward must show its card.
        assertEquals(ask, outwardVerdict(approve, outward = true, fullActive = false, hasGrant = false))
        // Full approval ON: no card, outward included.
        assertEquals(approve, outwardVerdict(approve, outward = true, fullActive = true, hasGrant = false))
        // A task grant keeps deciding as before.
        assertEquals(approve, outwardVerdict(approve, outward = true, fullActive = false, hasGrant = true))
        // Non-outward and non-APPROVE verdicts are untouched.
        assertEquals(approve, outwardVerdict(approve, outward = false, fullActive = false, hasGrant = false))
        assertEquals(ask, outwardVerdict(ask, outward = true, fullActive = false, hasGrant = false))
    }

    @Test fun `money and lock need a fingerprint, the others a tap`() {
        assertTrue(ApprovalLook.needsBiometric(ApprovalKind.MONEY))
        assertTrue(ApprovalLook.needsBiometric(ApprovalKind.LOCK))
        listOf(ApprovalKind.MESSAGE, ApprovalKind.SCREEN, ApprovalKind.SYSTEM, ApprovalKind.OTHER)
            .forEach { assertFalse(ApprovalLook.needsBiometric(it)) }
        assertTrue(ApprovalLook.quietable(ApprovalKind.MESSAGE))
        assertFalse(ApprovalLook.quietable(ApprovalKind.MONEY))
    }
}
