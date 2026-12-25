package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit C.12 KPI: results that claim a change without proof. */
class ClaimCountsTest {
    @Test
    fun `counts changed verified and unverified`() {
        val c =
            claimCounts(
                listOf(
                    "x\n\neffect: CHANGED, verification: VERIFIED",
                    "y\n\neffect: CHANGED",
                    "z\n\neffect: SWITCHED_APP, verification: CONTRADICTED",
                    "w\n\neffect: UNKNOWN",
                    "v\n\neffect: NO_CHANGE",
                    "raw text",
                ),
            )
        assertEquals(ClaimCounts(changed = 3, verified = 1, unverified = 1, contradicted = 1, unknown = 1), c)
    }

    private fun evidence(vararg results: Triple<String, String, Boolean>) =
        ToolEvidence().apply { results.forEach { (name, text, isError) -> record(name, text, isError) } }

    private val doubt = Triple("radio_set", "on\n\neffect: CHANGED, verification: UNVERIFIED", false)

    @Test
    fun `the agent's own check settles what was in doubt before it`() {
        val confirmed = Triple("task_done", "Task closed as done (on).\n\nself-check: confirmed", false)
        val failed = Triple("web_fetch", "Error: blocked", true)
        val after = evidence(doubt, failed, confirmed)
        assertEquals(false, after.needsCheck)
        assertEquals(SelfCheck(null), after.selfCheck)
        assertEquals("a new doubt is not covered", true, evidence(confirmed, doubt).needsCheck)
        val silent = Triple("task_done", "Task closed as done (on).", false)
        assertEquals("no answer, no settling", true, evidence(doubt, silent).needsCheck)
        assertEquals("a refused closing", true, evidence(doubt, confirmed.copy(third = true)).needsCheck)
        val posing = confirmed.copy(first = "screen_read")
        assertEquals("only the engine's closing counts", true, evidence(doubt, posing).needsCheck)
    }

    @Test
    fun `what the agent could not confirm stays open in its own words`() {
        val said = Triple("task_done", "Task closed.\n\nself-check: unconfirmed: Wi-Fi gerçekten açık mı", false)
        assertEquals(true, evidence(doubt, said).needsCheck)
        assertEquals("Wi-Fi gerçekten açık mı", evidence(doubt, said).selfCheck?.unconfirmed)
        assertEquals("the agent may doubt more than the footers do", true, evidence(said).needsCheck)
    }

    @Test
    fun `a call refused after the closing changed nothing`() {
        val confirmed = Triple("task_done", "Task closed.\n\nself-check: confirmed", false)
        val refused = Triple("screen_tap", "Error: closed as done with task_done", true)
        assertEquals(false, evidence(confirmed, refused).needsCheck)
    }

    @Test
    fun `a reading that failed is settled by a later reading and by nothing else`() {
        val refused = Triple("read", "The call to \"read\" was not run", true)
        val file = Triple("mcp__phone__file_read", "1;2\n\neffect: NO_CHANGE", false)
        val done = Triple("radio_set", "on\n\neffect: CHANGED, verification: VERIFIED", false)
        assertEquals("another way to the same file", false, evidence(refused, file).needsCheck)
        assertEquals("another page", false, evidence(Triple("web_fetch", "Error: blocked", true), Triple("web_search", "three hits", false)).needsCheck)
        assertEquals("nothing was read", true, evidence(refused).needsCheck)
        assertEquals("the reading before it is no answer", true, evidence(file, refused).needsCheck)
        assertEquals("an action reads nothing", true, evidence(refused, done).needsCheck)
        val tap = Triple("mcp__phone__screen_tap", "no such button\n\neffect: FAILED", true)
        assertEquals("an action that failed is not made good by looking", true, evidence(tap, file).needsCheck)
    }

    @Test
    fun `uses the last effect line`() {
        val c = claimCounts(listOf("screen says\neffect: CHANGED\nmore\n\neffect: NO_CHANGE"))
        assertEquals(ClaimCounts(0, 0, 0, 0, 0), c)
    }

    @Test
    fun `clipped result keeps its effect line`() {
        val long = "a".repeat(5000) + "\n\neffect: CHANGED, verification: VERIFIED"
        val clipped = clipToolResult(long, 4000)
        assertTrue(clipped.length <= 4000)
        assertTrue(clipped.endsWith("effect: CHANGED, verification: VERIFIED"))
        assertEquals("short\n\neffect: CHANGED", clipToolResult("short\n\neffect: CHANGED", 4000))
        assertEquals("b".repeat(4000), clipToolResult("b".repeat(4500), 4000))
    }
}
