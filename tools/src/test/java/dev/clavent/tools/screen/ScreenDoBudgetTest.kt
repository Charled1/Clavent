package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A4/A5 step budget: a bubble "do this" turn may change the screen at most 3 times, reads never count. */
class ScreenDoBudgetTest {
    @After fun reset() = ScreenDoBudget.disarm()

    @Test fun `unarmed writes are never counted`() {
        ScreenDoBudget.disarm()
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
        assertFalse(ScreenDoBudget.isArmed)
        assertEquals(0, ScreenDoBudget.taken)
    }

    @Test fun `armed budget admits three writes and blocks the fourth without running it`() {
        ScreenDoBudget.arm()
        var ran = 0
        val results =
            runBlocking {
                List(4) {
                    budgeted(Risk.WRITE) {
                        ran++
                        ToolResult("done", Effect.CHANGED)
                    }
                }
            }
        assertEquals(3, ran)
        assertEquals(3, ScreenDoBudget.taken)
        assertEquals(Effect.NEEDS_USER, results.last().effect)
        assertTrue(results.last().text.contains("not done"))
    }

    @Test fun `reads never count against the budget`() {
        ScreenDoBudget.arm()
        repeat(5) { assertTrue(ScreenDoBudget.admit(Risk.READ)) }
        assertEquals(0, ScreenDoBudget.taken)
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
    }

    @Test fun `a one-step budget is the single-step case`() {
        ScreenDoBudget.arm(maxSteps = 1)
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
        assertFalse(ScreenDoBudget.admit(Risk.WRITE))
    }

    @Test fun `disarm and re-arm reset the count`() {
        ScreenDoBudget.arm()
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
        ScreenDoBudget.disarm()
        assertTrue(ScreenDoBudget.admit(Risk.WRITE))
        ScreenDoBudget.arm()
        assertEquals(0, ScreenDoBudget.taken)
        assertEquals(ScreenDoBudget.MAX_STEPS, ScreenDoBudget.stepLimit)
    }
}
