package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0099: only the user's tap writes water, once per question. */
class WaterDeskTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 23)
    private var now = at(13, 30)
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()
    private val desk = WaterDesk(repo, prefs, MemoryWaterStore(), { now }, { zone })

    private fun at(
        h: Int,
        m: Int = 0,
    ) = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = error("the switch asks nothing")
        }

    private suspend fun rows() = repo.between(HealthMetric.WATER, 0, Long.MAX_VALUE)

    @Test
    fun `asking writes nothing, a tap writes once`() =
        runBlocking {
            val due = desk.look()!!.dueAt
            assertEquals(0, rows().size)
            desk.drank(due, 2)
            now += 5 * MINUTE_MS
            desk.drank(due, 2)
            assertEquals(listOf(500.0), rows().map { it.reading.v1 })
            assertNull(desk.look())
        }

    @Test
    fun `none answers the question without a record`() =
        runBlocking {
            desk.drank(desk.look()!!.dueAt, 0)
            assertEquals(0, rows().size)
            assertNull(desk.look())
        }

    @Test
    fun `the evening answer adds only what is missing, marked as filled in later`() =
        runBlocking {
            now = at(9)
            desk.add(3)
            now = at(21, 20)
            val ask = desk.look() as WaterAsk.Day
            assertEquals(3, ask.glasses)
            assertEquals(ask, desk.day(ask.dueAt))
            desk.closeDay(ask.dueAt, 6)
            assertEquals(listOf(750.0 to HealthToday.MANUAL, 750.0 to WaterPlan.DAY_FILL), rows().map { it.reading.v1 to it.source })
            assertNull(desk.look())
            assertNull(desk.day(ask.dueAt))
        }

    @Test
    fun `what is written stays when it is right or the number is lower`() =
        runBlocking {
            now = at(9)
            desk.add(3)
            now = at(21, 20)
            desk.closeDay(desk.look()!!.dueAt, null)
            assertEquals(1, rows().size)
            now += 86_400_000L
            desk.closeDay(desk.look()!!.dueAt, 0)
            assertEquals(1, rows().size)
        }

    @Test
    fun `yesterday's evening question writes nothing into today`() =
        runBlocking {
            now = at(21, 20)
            val due = desk.look()!!.dueAt
            now += 12 * 3_600_000L
            assertNull(desk.day(due))
            desk.closeDay(due, 6)
            assertEquals(0, rows().size)
        }

    @Test
    fun `the switch and tracking silence it`() =
        runBlocking {
            prefs.setWaterAsk(false)
            assertNull(desk.look())
            assertEquals(today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), desk.nextWake())
            prefs.setWaterAsk(true)
            prefs.setTracked(HealthMetric.WATER, false)
            assertNull(desk.look())
            assertNull(desk.nextWake())
            assertNull(desk.today())
            assertFalse(desk.add())
            assertEquals(0, rows().size)
        }

    @Test
    fun `today counts from midnight and knows the last record`() =
        runBlocking {
            now = at(1) - 2 * 3_600_000L
            desk.add()
            now = at(8)
            assertEquals(WaterToday(0.0, null, null), desk.today())
            desk.add()
            prefs.accept(HealthMetric.WATER, 2000.0)
            assertEquals(WaterToday(250.0, 2000.0, at(8)), desk.today())
        }

    @Test
    fun `the tool reads and switches`() =
        runBlocking {
            val tool = waterTools(repo, prefs, { now }, zone) { true }.single()
            val read = tool.execute(JsonObject(emptyMap()), ctx)
            assertTrue(read.text, read.text.contains("13:30, 17:30") && read.effect == Effect.NO_CHANGE)
            val off = tool.execute(JsonObject(mapOf("enabled" to JsonPrimitive(false))), ctx)
            assertEquals(Effect.CHANGED, off.effect)
            assertFalse(prefs.waterAsk())
        }
}
