package dev.clavent.engine

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class TurnTeamTest {
    private var now = 0L
    private val team = TurnTeam({ now }, 2, 3)
    private val a = TurnTeam.Member("a", DshRoute.DEFAULT, setOf("read"))
    private val b = a.copy(id = "b")

    private fun note(
        text: String? = null,
        version: Int = 0,
    ) = buildJsonObject {
        put("key", "report")
        if (text != null) put("body", text)
        put("version", version)
    }

    @Test fun answersStayInsideTheirTurnAndPermissionSet() {
        assertEquals("NO_CHANGE", team.exchange(a, note("source?")).effect)
        assertTrue("source?" in team.exchange(b, note()).output)
        assertEquals("FAILED", team.exchange(b, note("stale")).effect)
        assertEquals("NO_CHANGE", team.exchange(b, note("verified", 1)).effect)
        val log = team.exchange(a, note()).output
        assertTrue("source?" in log && "verified" in log && "stale" !in log)
        assertEquals("FAILED", team.exchange(b, note("verified", 2)).effect)
        assertEquals("FAILED", team.exchange(b.copy(tools = emptySet()), note()).effect)
        assertFalse("verified" in TurnTeam().exchange(a, note()).output)
        now = 301_000_000_000L
        assertEquals("FAILED", team.exchange(a, note()).effect)
    }

    @Test fun moneyLimitsKeepOneSpecialistFromSpendingTheOthersAllowance() {
        val budget = TurnTeam(caps = mapOf("a" to 10, "b" to 50), teamCents = 30)
        assertTrue(budget.reserve("a"))
        assertTrue(budget.reserve("b"))
        budget.charge("a", 0.10)
        assertFalse(budget.reserve("a"))
        assertTrue(budget.reserve("b"))
        budget.charge("b", 0.20)
        assertFalse(budget.reserve("b"))
        assertEquals(0.30, budget.cost()!!, 0.00001)
        val noPrice = TurnTeam(caps = mapOf("a" to 10))
        noPrice.charge("a", null)
        assertFalse(noPrice.reserve("a"))
        assertTrue(noPrice.reserve("b"))
        assertNull(noPrice.cost())
    }

    @Test fun requestCeilingsAreSeparateAndShared() {
        assertTrue(team.reserve("a"))
        assertTrue(team.reserve("a"))
        assertFalse(team.reserve("a"))
        assertTrue(team.reserve("b"))
        assertFalse(team.reserve("b"))
    }

    @Test fun simpleWorkDoesNotSuggestAGroup() {
        val members = listOf("arastirmaci", "yazar").map { SubagentTemplateDef(it, it, instructions = "") }
        assertNull(TurnTeam.suggest("write a note", members))
        assertNotNull(TurnTeam.suggest("research then write a report", members))
    }

    @Test fun reviewerAcceptsOnlyClosedEvidenceValues() {
        assertTrue("doubt" in TurnTeam.reviewInput(true, "doubt"))
        assertTrue(runCatching { TurnTeam.reviewInput(true, "private customer record") }.isFailure)
    }
}
