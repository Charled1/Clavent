package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D.14: an old approval notification never answers a newer request that reused its id. */
class ApprovalNonceTest {
    @Test
    fun `old notification cannot answer a new request with the same id`() {
        val nonces = ActionNonce()
        val old = nonces.issue(ApprovalCenter.approvalKey(101))
        nonces.revoke(ApprovalCenter.approvalKey(101)) // the old request ended
        val fresh = nonces.issue(ApprovalCenter.approvalKey(101)) // a new request got id 101 again
        assertFalse(ApprovalCenter.mayAnswer(nonces, 101, old))
        assertTrue(ApprovalCenter.mayAnswer(nonces, 101, fresh))
        assertFalse(ApprovalCenter.mayAnswer(nonces, 101, fresh))
    }
}
