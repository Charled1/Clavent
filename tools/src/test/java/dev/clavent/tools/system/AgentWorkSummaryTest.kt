package dev.clavent.tools.system

import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.AgentWork
import dev.clavent.mcp.WorkOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What `doctor` tells the agent about its own work (ADR-0084). */
class AgentWorkSummaryTest {
    private val now = 1_766_200_000_000L

    private fun work(
        id: String,
        outcome: WorkOutcome,
        why: String? = null,
        failed: Int = 0,
    ) = AgentWork(id, now - 1_000, false, "acme", "big", outcome, why, ms = 42_000, calls = 10, failed = failed)

    @Test fun `the agent gets the same numbers as the Diagnostics page`() {
        val report =
            AgentReport.of(
                listOf(
                    work("a-1", WorkOutcome.OK, failed = 1),
                    work("b-1", WorkOutcome.OK),
                    work("c-1", WorkOutcome.FAILED, "loop", failed = 2),
                    work("d-1", WorkOutcome.USER),
                ),
                now,
            )
        assertEquals(
            """{"days":30,"jobs":3,"finished_cleanly":2,"not_confirmed":0,"not_finished":1,""" +
                """"ended_by_user_not_counted":1,""" +
                """"why_not_finished":{"loop":1},"jobs_with_a_failed_step":2,"of_those_finished_cleanly":1,""" +
                """"wasted_calls_per_100":10,"median_seconds":42,"models":[{"model":"acme/big","jobs":3,""" +
                """"finished_cleanly_percent":67,"median_seconds":42}],""" +
                """"last_7_days_vs_4_weeks_before":"too little work to compare"}""",
            agentWorkJson(report).toString(),
        )
    }

    @Test fun `it also hears where its thinking time goes`() {
        val job = work("a-1", WorkOutcome.OK).copy(thinkMs = 30_000, steps = 5, tokens = 2_000, outTokens = 1_000, cachedTokens = 900)
        val said = agentWorkJson(AgentReport.of(listOf(job), now)).toString()
        val turns =
            """"median_model_turns":5,"seconds_per_model_turn":6,"tokens_written_per_model_turn":200,"input_from_cache_percent":90"""
        assertTrue(said, said.contains(turns))
    }

    @Test fun `nothing is said before there is work`() {
        assertNull(agentWorkJson(AgentReport.of(emptyList(), now)))
    }
}
