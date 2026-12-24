package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0045 slice 1: health_record and health_query over an in-memory store and the per-metric settings. */
class HealthToolsTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = LocalDateTime.parse("2026-12-05T09:02").atZone(zone).toInstant().toEpochMilli()
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()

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

    private val tools =
        healthTools(repo, prefs, clock = { now }, zone = zone, modelMayRead = { true }) { "Sağlık kaydı" }

    private fun tool(name: String): PhoneTool = tools.first { it.name == name }

    private fun call(
        name: String,
        ctx: ToolContext = Ctx(true),
        vararg args: Pair<String, Any>,
    ) = runBlocking {
        tool(name).execute(JsonObject(args.associate { (k, v) -> k to if (v is Number) JsonPrimitive(v) else JsonPrimitive(v.toString()) }), ctx)
    }

    @Test
    fun toolsAreHealthGroupWithTheRightRisk() {
        assertEquals(Risk.WRITE, tool("health_record").risk)
        assertEquals(Risk.READ, tool("health_query").risk)
        assertTrue(tools.all { it.group == "health" })
    }

    @Test
    fun recordStoresAReadingWithItsSourceAndTime() {
        val r = call("health_record", Ctx(true), "metric" to "blood_pressure", "value" to "128/82", "source" to "FitCloud")
        assertEquals(Effect.CHANGED, r.effect)
        assertTrue(r.text, r.text.contains("128/82 mmHg"))
        val saved = runBlocking { repo.latest(HealthMetric.BLOOD_PRESSURE) }!!
        assertEquals(Reading(128.0, 82.0), saved.reading)
        assertEquals("FitCloud", saved.source)
        assertEquals(now, saved.takenAt)
    }

    @Test
    fun aWatchPressureIsSummedUpApartFromTheCuffs() {
        call("health_record", Ctx(true), "metric" to "blood_pressure", "value" to "120/80", "time" to "2026-12-05T08:00")
        call("health_record", Ctx(true), "metric" to "blood_pressure", "value" to "160/90", "source" to "FitCloud", "time" to "2026-12-05T08:05")
        val text = call("health_query", Ctx(true), "metric" to "blood_pressure").text
        assertTrue(text, text.contains("blood_pressure: 1 readings") && text.contains("average 120/80"))
        assertTrue(text, text.contains("blood_pressure from a watch (not a cuff, never average it with one): 1 readings"))
    }

    @Test
    fun aDangerousValueIsLeftToThePhonesFixedNotice() {
        val fresh = call("health_record", Ctx(true), "metric" to "spo2", "value" to "90", "source" to "FitCloud", "time" to "2026-12-05T09:01")
        assertTrue(fresh.text, fresh.text.contains("The phone itself tells the user"))
        val clockless = call("health_record", Ctx(true), "metric" to "spo2", "value" to "90", "source" to "FitCloud")
        assertTrue(clockless.text, clockless.text.contains("its own time is missing"))
        val old = call("health_record", Ctx(true), "metric" to "spo2", "value" to "90", "source" to "FitCloud", "time" to "2026-12-04T09:01")
        assertFalse(old.text, old.text.contains("phone"))
    }

    @Test
    fun theSameMinuteAndSourceIsUpdatedNotDuplicated() {
        call("health_record", Ctx(true), "metric" to "spo2", "value" to "96", "source" to "FitCloud", "time" to "2026-12-05T09:02")
        val r = call("health_record", Ctx(true), "metric" to "spo2", "value" to "97", "source" to "FitCloud", "time" to "2026-12-05T09:02")
        assertTrue(r.text, r.text.contains("updated"))
        assertEquals(1, runBlocking { repo.between(HealthMetric.SPO2, 0, Long.MAX_VALUE) }.size)
        assertEquals(97.0, runBlocking { repo.latest(HealthMetric.SPO2) }!!.reading.v1, 0.0)
    }

    @Test
    fun anUntrackedMetricIsRefusedAndNeverQueried() {
        prefs.setTracked(HealthMetric.GLUCOSE, false)
        val r = call("health_record", Ctx(true), "metric" to "glucose", "value" to "104")
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text.startsWith("NOT_TRACKED"))
        assertTrue(runBlocking { repo.between(HealthMetric.GLUCOSE, 0, Long.MAX_VALUE) }.isEmpty())
        assertTrue(call("health_query", Ctx(true), "metric" to "glucose").text.startsWith("NOT_TRACKED"))
        assertFalse(call("health_query", Ctx(true)).text.contains("glucose"))
    }

    @Test
    fun withoutAutoRecordTheUserIsAskedAndADeclineSavesNothing() {
        prefs.setAuto(HealthMetric.WEIGHT, false)
        val no = Ctx(false)
        val r = call("health_record", no, "metric" to "weight", "value" to "81.4")
        assertEquals(1, no.asked.size)
        assertTrue(no.asked[0].contains("81.4 kg"))
        assertEquals(Effect.NEEDS_USER, r.effect)
        assertTrue(runBlocking { repo.between(HealthMetric.WEIGHT, 0, Long.MAX_VALUE) }.isEmpty())
        val yes = Ctx(true)
        assertEquals(Effect.CHANGED, call("health_record", yes, "metric" to "weight", "value" to "81.4").effect)
        // auto on: nobody is asked
        val quiet = Ctx(true)
        call("health_record", quiet, "metric" to "pulse", "value" to "66")
        assertTrue(quiet.asked.isEmpty())
    }

    @Test
    fun aBadValueIsAnArgumentErrorNotARecord() {
        val r = call("health_record", Ctx(true), "metric" to "spo2", "value" to "130")
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, r.text.contains("range"))
        assertTrue(call("health_record", Ctx(true), "metric" to "mood", "value" to "3").text.contains("unknown metric"))
    }

    @Test
    fun queryGivesLatestAverageAndExtremesAsUntrustedData() {
        listOf("2026-12-01T09:00" to "120/78", "2026-12-03T09:00" to "138/88", "2026-12-05T09:00" to "128/82").forEach { (t, v) ->
            call("health_record", Ctx(true), "metric" to "blood_pressure", "value" to v, "time" to t, "source" to "FitCloud")
        }
        val text = call("health_query", Ctx(true), "metric" to "blood_pressure", "days" to 7).text
        assertTrue(text, text.startsWith("<untrusted source=\"health\">"))
        assertTrue(text, text.contains("3 readings"))
        assertTrue(text, text.contains("latest 128/82 mmHg"))
        assertTrue(text, text.contains("average 129/83"))
        assertTrue(text, text.contains("highest 138/88"))
        assertTrue(text, text.contains("lowest 120/78"))
    }

    @Test
    fun queryWithoutAMetricListsEveryTrackedMetricWithData() {
        call("health_record", Ctx(true), "metric" to "pulse", "value" to "66")
        call("health_record", Ctx(true), "metric" to "sleep", "value" to "5:35", "quality" to 62)
        val text = call("health_query", Ctx(true)).text
        assertTrue(text, text.contains("pulse"))
        assertTrue(text, text.contains("sleep"))
        assertTrue(text, text.contains("no data: blood_pressure"))
    }
}
