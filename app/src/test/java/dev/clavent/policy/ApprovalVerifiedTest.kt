package dev.clavent.policy

import dev.clavent.ui.ApprovalKind
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasarım 5 güven: money and lock are allowed only after the fingerprint (or PIN); the bubble or shade alone cannot. */
class ApprovalVerifiedTest {
    @Test
    fun `money is not allowed without the fingerprint`() {
        assertFalse(ApprovalCenter.accepts(ApprovalKind.MONEY, allow = true, verified = false))
        assertFalse(ApprovalCenter.accepts(ApprovalKind.LOCK, allow = true, verified = false))
    }

    @Test
    fun `money is allowed after the fingerprint`() {
        assertTrue(ApprovalCenter.accepts(ApprovalKind.MONEY, allow = true, verified = true))
    }

    @Test
    fun `deny always goes through`() {
        assertTrue(ApprovalCenter.accepts(ApprovalKind.MONEY, allow = false, verified = false))
    }

    @Test
    fun `a message approval needs no fingerprint`() {
        assertTrue(ApprovalCenter.accepts(ApprovalKind.MESSAGE, allow = true, verified = false))
    }
}
