package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Orion report 2026-12-05 C2: `go=false blocks=R1: …; R7b: …` in one line was hard to relay; a summary first, then one finding per line. */
class GateTextTest {
    private fun gate(
        blocks: List<Finding> = emptyList(),
        warnings: List<Finding> = emptyList(),
    ) = GateResult(go = blocks.isEmpty(), blocks = blocks, warnings = warnings, oks = emptyList(), sizing = null)

    @Test
    fun refusedGateLeadsWithAPlainSummaryAndListsEachRuleOnItsOwnLine() {
        val text =
            gateText(
                gate(
                    blocks = listOf(Finding("R1", "risk above 1% of equity"), Finding("R7b", "stop distance makes the size too small")),
                    warnings = listOf(Finding("R9", "funding is high")),
                ),
            )
        val lines = text.lines()
        assertEquals("Not allowed: 2 rules block this trade (R1, R7b). Tell the user in one sentence; the details are below.", lines[0])
        assertTrue(lines.contains("- R1: risk above 1% of equity"))
        assertTrue(lines.contains("- R7b: stop distance makes the size too small"))
        assertTrue(lines.contains("Warnings:"))
        assertTrue(lines.contains("- R9: funding is high"))
        assertTrue(lines.contains("go=false"))
    }

    @Test
    fun allowedGateSaysSoAndKeepsWarnings() {
        val text = gateText(gate(warnings = listOf(Finding("R9", "funding is high"))))
        assertEquals("Allowed: no rule blocks this trade.", text.lines()[0])
        assertTrue(text.contains("- R9: funding is high"))
        assertTrue(text.lines().contains("go=true"))
    }

    @Test
    fun oneBlockingRuleIsSingular() {
        assertTrue(gateText(gate(blocks = listOf(Finding("R4", "take-profit too far")))).startsWith("Not allowed: 1 rule blocks this trade (R4)."))
    }
}
