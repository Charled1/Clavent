package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkModePolicyTest {
    @Test fun `ask mode disables safe auto approval`() {
        assertFalse(WorkModePolicy.autoActive(WorkMode.ASK))
    }

    @Test fun `autonomous mode enables safe auto approval`() {
        assertTrue(WorkModePolicy.autoActive(WorkMode.AUTONOMOUS))
    }

    @Test fun `entering ask always turns full approval off`() {
        assertFalse(WorkModePolicy.enter(WorkMode.ASK, false))
        assertFalse(WorkModePolicy.enter(WorkMode.ASK, true))
    }

    @Test fun `entering autonomous never enables full approval`() {
        assertFalse(WorkModePolicy.enter(WorkMode.AUTONOMOUS, false))
        assertTrue(WorkModePolicy.enter(WorkMode.AUTONOMOUS, true))
    }
}
