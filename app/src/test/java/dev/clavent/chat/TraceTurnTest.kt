package dev.clavent.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenCode audit P1.11: a message steered into a running turn started a second trace and orphaned the first, which then
 * counted up from its start ("21285s"). One trace per turn: a steer joins the open one.
 */
class TraceTurnTest {
    @Test
    fun `a steer joins the open trace, a new turn opens one`() {
        assertTrue(opensTrace(openTrace = null))
        assertFalse(opensTrace(openTrace = "r-1"))
    }
}
