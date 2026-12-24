package dev.clavent.automation

import org.junit.Test

class RunResultTest {
    @Test fun only_structural_outcomes_require_attention() {
        val routine = RunResult(true, "notify_user approval failed", null)
        org.junit.Assert.assertFalse(routine.needsAttention)
        org.junit.Assert.assertTrue(routine.copy(ok = false).needsAttention)
        org.junit.Assert.assertTrue(routine.copy(notifyCalled = true).needsAttention)
        org.junit.Assert.assertTrue(routine.copy(approvalRequested = true).needsAttention)
        org.junit.Assert.assertTrue(routine.copy(attention = true).needsAttention)
    }
}
