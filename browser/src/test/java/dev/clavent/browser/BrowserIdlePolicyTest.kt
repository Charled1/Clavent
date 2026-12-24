package dev.clavent.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 2-minute safety net: an agent-opened browser no turn is driving finishes itself only
 * while backgrounded and idle.
 */
class BrowserIdlePolicyTest {
    private fun shouldFinish(
        agentOpened: Boolean = true,
        pausedByUser: Boolean = false,
        backgrounded: Boolean = true,
        idleMs: Long = BrowserIdlePolicy.IDLE_LIMIT_MS,
        otherTurnActive: Boolean = false,
    ) =
        BrowserIdlePolicy.shouldFinish(
            BrowserIdlePolicy.IdleCheck(agentOpened, pausedByUser, backgrounded, idleMs, otherTurnActive),
        )

    @Test fun finishesWhenAgentOpenedBackgroundedAndIdlePastTheLimit() {
        assertTrue(shouldFinish())
        assertTrue(shouldFinish(idleMs = BrowserIdlePolicy.IDLE_LIMIT_MS + 1))
    }

    @Test fun staysOpenWhileTheUserOpenedIt() {
        assertFalse(shouldFinish(agentOpened = false))
    }

    @Test fun staysOpenWhileTheUserHasTakenThePageOver() {
        assertFalse(shouldFinish(pausedByUser = true))
    }

    @Test fun staysOpenWhileTheUserIsLookingAtIt() {
        assertFalse(shouldFinish(backgrounded = false))
    }

    @Test fun staysOpenBeforeTheIdleLimit() {
        assertFalse(shouldFinish(idleMs = BrowserIdlePolicy.IDLE_LIMIT_MS - 1))
        assertFalse(shouldFinish(idleMs = 0))
    }

    @Test fun staysOpenWhileAnotherTurnIsStillDrivingIt() {
        assertFalse(shouldFinish(otherTurnActive = true))
    }

    @Test fun respectsTheConfiguredIdleLimit() {
        // Settings › Agent limits: a longer idle budget keeps the page past the old 2 minutes…
        val limitMs = 10 * BrowserIdlePolicy.MINUTE_MS
        fun check(idleMs: Long) =
            BrowserIdlePolicy.IdleCheck(
                agentOpened = true,
                pausedByUser = false,
                backgrounded = true,
                idleMs = idleMs,
                otherTurnActive = false,
                idleLimitMs = limitMs,
            )

        assertFalse(BrowserIdlePolicy.shouldFinish(check(BrowserIdlePolicy.IDLE_LIMIT_MS + 1)))
        // …and finishes once the configured limit itself is passed.
        assertTrue(BrowserIdlePolicy.shouldFinish(check(limitMs)))
    }
}
