package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0045: lifestyle goals Clavent suggests; they change only when the user accepts (user decision). */
class HealthGoalsTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private val now = at("2026-12-05T10:00")

    @Test
    fun `water is weight times 35 ml, steps a little above the average, sleep seven hours`() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            assertNull(GoalMath.suggest(HealthMetric.WATER, repo, now, zone))
            repo.upsert(Measurement(metric = HealthMetric.WEIGHT, takenAt = at("2026-12-04T08:00"), reading = Reading(80.0), source = "x"))
            assertEquals(2750.0, GoalMath.suggest(HealthMetric.WATER, repo, now, zone)) // 80 × 35 = 2800 → nearest 250 below
            repo.upsert(Measurement(metric = HealthMetric.STEPS, takenAt = at("2026-12-03T22:00"), reading = Reading(4000.0), source = "x"))
            repo.upsert(Measurement(metric = HealthMetric.STEPS, takenAt = at("2026-12-04T22:00"), reading = Reading(6000.0), source = "x"))
            assertEquals(5500.0, GoalMath.suggest(HealthMetric.STEPS, repo, now, zone)) // average 5000 + 500
            // This morning's few steps are no day yet.
            repo.upsert(Measurement(metric = HealthMetric.STEPS, takenAt = at("2026-12-05T09:00"), reading = Reading(300.0), source = "x"))
            assertEquals(5500.0, GoalMath.suggest(HealthMetric.STEPS, repo, now, zone))
            assertEquals(420.0, GoalMath.suggest(HealthMetric.SLEEP, repo, now, zone))
            assertNull(GoalMath.suggest(HealthMetric.PULSE, repo, now, zone))
        }

    @Test
    fun `a proposal waits for the user, accepting makes it the goal`() {
        val prefs = MemoryHealthPrefs()
        prefs.setProposal(HealthMetric.SLEEP, 420.0)
        assertNull(prefs.goal(HealthMetric.SLEEP))
        prefs.accept(HealthMetric.SLEEP, 450.0)
        assertEquals(450.0, prefs.goal(HealthMetric.SLEEP))
        assertNull(prefs.proposal(HealthMetric.SLEEP))
    }

    @Test
    fun `the tool proposes and never sets the goal itself`() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            val prefs = MemoryHealthPrefs()
            val tool = goalTools(repo, prefs, clock = { now }, zone = zone, modelMayRead = { true }).single()
            assertEquals(Risk.WRITE, tool.risk)
            val ctx =
                object : ToolContext {
                    override suspend fun requestApproval(
                        title: String,
                        detail: String,
                    ) = true
                }
            val r = tool.execute(JsonObject(mapOf("metric" to JsonPrimitive("sleep"))), ctx)
            assertEquals(r.text, Effect.CHANGED, r.effect)
            assertEquals(420.0, prefs.proposal(HealthMetric.SLEEP))
            assertNull(prefs.goal(HealthMetric.SLEEP))
            assertTrue(r.text, r.text.contains("Today"))
            assertEquals(Effect.FAILED, tool.execute(JsonObject(mapOf("metric" to JsonPrimitive("pulse"))), ctx).effect)
        }
}
