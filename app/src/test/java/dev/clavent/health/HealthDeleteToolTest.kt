package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.policy.Decision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** User 2026-12-06: test readings could not be removed. health_delete removes readings (and lab rows) after a yes. */
class HealthDeleteToolTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val repo = InMemoryHealthRepo()
    private val book = InMemoryHealthBook()

    private class Ctx(val answer: Boolean) : ToolContext {
        val asked = mutableListOf<String>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            asked += detail
            return answer
        }
    }

    private val tool = healthDeleteTool(repo, book, zone = zone, approvalTitle = { "Sağlık verisi sil" })

    private fun at(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()

    private fun seed() =
        runBlocking {
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-12-05T08:00"), reading = Reading(120.0, 80.0), source = "test"))
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-12-05T09:00"), reading = Reading(130.0, 85.0), source = "FitCloud"))
            repo.upsert(Measurement(metric = HealthMetric.SPO2, takenAt = at("2026-12-04T08:00"), reading = Reading(97.0), source = "test"))
            book.saveLabs(
                listOf(LabResult(takenAt = at("2026-12-03T10:00"), test = "Glukoz", valueText = "99", value = 99.0, unit = "mg/dL", low = 70.0, high = 100.0, rangeText = "70-100", source = "test")),
            )
        }

    private fun call(
        ctx: ToolContext,
        vararg args: Pair<String, Any>,
    ) = runBlocking { tool.execute(JsonObject(args.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), ctx) }

    private fun readings() = runBlocking { HealthMetric.entries.sumOf { repo.between(it, 0, Long.MAX_VALUE).size } }

    @Test
    fun itIsAHealthWriteToolThatAsksOnItsOwnCard() {
        assertEquals("health_delete", tool.name)
        assertEquals("health", tool.group)
        // 2026-12-06 report: DANGEROUS is the hardline floor (PolicyEngine denies it before any card). The tool shows its
        // own count card, so it is WRITE like budget_saving_move; SENSITIVE would ask twice.
        assertEquals(Risk.WRITE, tool.risk)
    }

    @Test
    fun thePolicyLetsItReachTheApprovalCard() {
        val engine = dev.clavent.policy.PolicyEngine(FakeGuard(), FakeApprovals())
        assertEquals(Decision.Allow, runBlocking { engine.check(tool) })
    }

    @Test
    fun deletesOnlyTheReadingsFromTheGivenSourceAfterAYes() {
        seed()
        val ctx = Ctx(true)
        val r = call(ctx, "what" to "readings", "source" to "test")
        assertEquals(Effect.CHANGED, r.effect)
        assertTrue(ctx.asked.single(), ctx.asked.single().contains("2"))
        assertEquals(1, readings())
        assertEquals("FitCloud", runBlocking { repo.latest(HealthMetric.BLOOD_PRESSURE) }!!.source)
    }

    @Test
    fun oneMetricAndADayRangeNarrowIt() {
        seed()
        call(Ctx(true), "what" to "readings", "metric" to "blood_pressure", "from" to "2026-12-05", "to" to "2026-12-05")
        assertEquals(0, runBlocking { repo.between(HealthMetric.BLOOD_PRESSURE, 0, Long.MAX_VALUE) }.size)
        assertEquals(1, runBlocking { repo.between(HealthMetric.SPO2, 0, Long.MAX_VALUE) }.size)
    }

    @Test
    fun aNoKeepsEverything() {
        seed()
        val r = call(Ctx(false), "what" to "readings")
        assertEquals(Effect.NEEDS_USER, r.effect)
        assertEquals(3, readings())
    }

    @Test
    fun nothingMatchingAsksNothing() {
        seed()
        val ctx = Ctx(true)
        val r = call(ctx, "what" to "readings", "source" to "nope")
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(ctx.asked.isEmpty())
    }

    @Test
    fun aMistypedDayDeletesNothing() {
        seed()
        val r = call(Ctx(true), "what" to "readings", "from" to "5 Aralık")
        assertEquals(Effect.FAILED, r.effect)
        assertEquals(3, readings())
    }

    @Test
    fun labRowsCanBeDeletedToo() {
        seed()
        call(Ctx(true), "what" to "labs", "source" to "test")
        assertTrue(runBlocking { book.labs() }.isEmpty())
        assertEquals(3, readings())
    }
}
