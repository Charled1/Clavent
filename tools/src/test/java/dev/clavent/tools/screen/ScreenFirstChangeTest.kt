package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0097: a step inside a series moves on at the first change, and gives a slow screen a fair chance to show one. */
class ScreenFirstChangeTest {
    private fun read(
        fingerprint: Int,
        pkg: String = "a",
    ) = ScreenSession.Read(pkg, emptyList(), emptyList(), emptyList(), fingerprint, 1)

    private fun run(
        changeAt: Long,
        after: ScreenSession.Read,
    ): Pair<Effect, Long> {
        var clock = 0L
        val before = read(1)
        val got =
            runBlocking {
                ScreenSession.firstChange(before, settle = { clock += 120 }, read = { if (clock >= changeAt) after else read(1) }, clock = { clock })
            }
        return ScreenSession.effectOf(before, got) to clock
    }

    @Test fun `goes on as soon as the screen differs`() {
        assertEquals(Effect.CHANGED to 120L, run(0, read(2)))
        assertEquals(Effect.CHANGED to 720L, run(700, read(2)))
        assertEquals(Effect.SWITCHED_APP to 120L, run(0, read(1, "b")))
    }

    @Test fun `a screen that never changes is reported after the limit, not waited for forever`() {
        val (effect, took) = run(Long.MAX_VALUE, read(2))
        assertEquals(Effect.NO_CHANGE, effect)
        assertTrue("$took", took in ScreenSession.STEP_CHANGE_MS..ScreenSession.STEP_CHANGE_MS + 120)
    }
}
