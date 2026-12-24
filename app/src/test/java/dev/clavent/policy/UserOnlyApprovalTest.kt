package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A UserOnly card (ADR-0042 unmarked password field) is answered by the user even inside a task grant or full mode. */
class UserOnlyApprovalTest {
    @Test fun userOnlyAlwaysAsksEvenWithATaskGrant() {
        assertTrue(ApprovalCenter.mustAsk(userOnly = true, alwaysAsk = false, hasGrant = true))
        assertTrue(ApprovalCenter.mustAsk(userOnly = true, alwaysAsk = false, hasGrant = false))
    }

    @Test fun alwaysAskKeepsItsOldMeaning() {
        assertTrue(ApprovalCenter.mustAsk(userOnly = false, alwaysAsk = true, hasGrant = false))
        assertFalse(ApprovalCenter.mustAsk(userOnly = false, alwaysAsk = true, hasGrant = true))
        assertFalse(ApprovalCenter.mustAsk(userOnly = false, alwaysAsk = false, hasGrant = false))
    }
}
