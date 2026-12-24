package dev.clavent.owntool

import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.health.healthTools
import dev.clavent.invest.fundPricesTool
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.own.OwnToolFormats
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** A tool written by night is tried on these forms (ADR-0109), so they must be what the phone's own tools answer. */
class OwnToolAnswersTest {
    private object Asks : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = true
    }

    private fun PhoneTool.answer(vararg args: Pair<String, String>): String =
        OwnToolFormats.plain(runBlocking { execute(JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }), Asks) }.text)

    @Test fun `the fund's form is the fund tool's own`() {
        val prices = listOf("23" to "0.400000", "24" to "0.400100", "25" to "0.400200").map { (day, price) -> LocalDate.parse("2026-11-$day") to BigDecimal(price) }
        assertEquals(OwnToolFormats.ANSWERS["fund_prices"], fundPricesTool({ _, _ -> prices }).answer("code" to "ZQX"))
    }

    @Test fun `the health forms are the health tool's own, with readings and without`() {
        val zone = ZoneId.of("Europe/Istanbul")
        val now = LocalDateTime.parse("2026-12-22T10:00").atZone(zone).toInstant().toEpochMilli()
        val prefs = MemoryHealthPrefs()
        val kept = setOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.STEPS)
        HealthMetric.entries.forEach { prefs.setTracked(it, it in kept) }
        val tools = healthTools(InMemoryHealthRepo(), prefs, clock = { now }, zone = zone, modelMayRead = { true }, approvalTitle = { "" })
        val record = tools.first { it.name == "health_record" }
        val query = tools.first { it.name == "health_query" }
        record.answer("metric" to "blood_pressure", "value" to "120/78", "source" to "manual", "time" to "2026-12-21T09:00")
        record.answer("metric" to "blood_pressure", "value" to "122/80", "source" to "manual", "time" to "2026-12-22T09:00")
        assertEquals(OwnToolFormats.ANSWERS["health_query"], query.answer())
        assertEquals(OwnToolFormats.EMPTY["health_query"], query.answer("metric" to "steps"))
    }
}
