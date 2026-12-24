package dev.clavent.health

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0113 slice 3: the measuring week, what it asks and who may change it. */
class CuffWeekTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val monday = LocalDate.of(2026, 12, 21)
    private var now = at(monday, 7)
    private val repo = InMemoryHealthRepo()
    private val prefs = MemoryHealthPrefs()
    private val store = MemoryWeekStore()
    private val desk = WeekDesk(repo, prefs, store, { now }, zone)

    private fun at(
        day: LocalDate,
        hour: Int,
        minute: Int = 0,
    ) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun row(
        at: Long,
        high: Double,
        low: Double,
        source: String = "manual",
    ) = Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at, reading = Reading(high, low), source = source)

    private suspend fun measure(
        at: Long,
        high: Double = 130.0,
        low: Double = 84.0,
        source: String = "manual",
    ) = repo.upsert(row(at, high, low, source))

    @Test fun `the first day and the watch are in no average`() {
        val rows =
            listOf(row(at(monday, 8), 180.0, 110.0), row(at(monday, 9), 180.0, 110.0)) +
                (1..6L).flatMap { d ->
                    val day = monday.plusDays(d)
                    listOf(
                        row(at(day, 8), 124.0 + d, 80.0),
                        row(at(day, 8, 2), 126.0 + d, 82.0),
                        row(at(day, 21), 120.0, 76.0),
                        row(at(day, 9), 170.0, 100.0, "FitCloud"),
                    )
                }
        val week = CuffWeek.of(monday, rows, zone)
        // 126…131, each the mean of two; their mean is 128.5.
        assertEquals(Reading(129.0, 81.0), week.average(evening = false))
        assertEquals(Reading(120.0, 76.0), week.average(evening = true))
        assertEquals(6, week.days)
        assertTrue(week.slot(monday, false).done)
        assertFalse("one reading is not two", week.slot(monday.plusDays(1), true).done)
    }

    @Test fun `half past midnight still belongs to the evening before`() {
        val week = CuffWeek.of(monday, listOf(row(at(monday.plusDays(2), 0, 30), 120.0, 80.0)), zone)
        assertEquals(1, week.slot(monday.plusDays(1), true).readings)
        assertEquals(0, week.slot(monday.plusDays(2), false).readings)
    }

    @Test fun `two days after the first say nothing yet`() {
        val two = (0..2L).map { row(at(monday.plusDays(it), 8), 130.0, 80.0) }
        assertFalse(CuffWeek.of(monday, two, zone).enough)
        assertTrue(CuffWeek.of(monday, two + row(at(monday.plusDays(4), 21), 130.0, 80.0), zone).enough)
    }

    @Test fun `it asks twice a morning, then rests until the evening`() =
        runBlocking {
            assertNull("no week, no question", desk.look())
            assertNull(desk.nextWake())
            assertEquals(monday, desk.start())
            assertNull("seven is too early", desk.look())
            assertEquals(at(monday, 8), desk.nextWake())
            now = at(monday, 8)
            assertEquals(WeekAsk.Measure(1, false, 0), desk.look())
            measure(now)
            assertEquals(WeekAsk.Measure(1, false, 1), desk.look())
            measure(now + 2 * MINUTE_MS)
            assertNull(desk.look())
            now = at(monday, 14)
            assertNull(desk.look())
            assertEquals(at(monday, 21), desk.nextWake())
            now = at(monday.plusDays(1), 0, 40)
            assertEquals("still the first evening", WeekAsk.Measure(1, true, 0), desk.look())
        }

    @Test fun `after the week comes the result once, then the next one a month later`() =
        runBlocking {
            desk.start()
            now = at(monday.plusDays(7), 7)
            assertNull(desk.look())
            now = at(monday.plusDays(7), 9)
            assertEquals(WeekAsk.Result, desk.look())
            desk.seen()
            assertNull(desk.look())
            assertEquals(at(monday.plusDays(30), 8), desk.nextWake())
            now = at(monday.plusDays(30), 8)
            assertEquals(WeekAsk.Offer, desk.look())
            desk.later()
            assertNull(desk.look())
            assertEquals(at(monday.plusDays(33), 8), desk.nextWake())
            now = at(monday.plusDays(33), 8)
            assertEquals(WeekAsk.Offer, desk.look())
            assertEquals(monday.plusDays(33), desk.start())
        }

    @Test fun `a stopped week asks nothing and keeps its readings`() =
        runBlocking {
            desk.start()
            now = at(monday, 8)
            measure(now)
            desk.stop()
            assertNull(desk.look())
            assertEquals(1, desk.state().week!!.slot(monday, false).readings)
            assertFalse(desk.state().running)
            assertEquals("a new one may start the same day", monday, desk.start())
            assertTrue(desk.state().running)
        }

    @Test fun `a metric the user does not track is not asked about`() =
        runBlocking {
            desk.start()
            prefs.setTracked(HealthMetric.BLOOD_PRESSURE, false)
            now = at(monday, 9)
            assertNull(desk.look())
            assertNull(desk.nextWake())
        }

    // -- the agent ---------------------------------------------------------------------------------------------------

    private object NoCards : ToolContext {
        override suspend fun requestApproval(
            title: String,
            detail: String,
        ) = error("no card expected")
    }

    private var refreshed = 0
    private var open = true
    private val tool = weekTools(desk, prefs, { open }) { refreshed++ }.single()

    private suspend fun say(json: String) = tool.execute(Json.parseToJsonElement(json) as JsonObject, NoCards)

    @Test fun `the agent changes the plan, and one undo brings the user's back`() =
        runBlocking {
            val changed = say("""{"action":"plan","every_days":14,"weekday":"sunday","evening":"22:00"}""")
            assertEquals(changed.text, Effect.CHANGED, changed.effect)
            assertTrue(changed.text, "tell the user" in changed.text)
            assertEquals(WeekPlan(14, DayOfWeek.SUNDAY, LocalTime.of(8, 0), LocalTime.of(22, 0)), store.read().plan)
            say("""{"action":"plan","every_days":60}""")
            assertEquals("the first one is what undo brings back", WeekPlan(), store.read().before)
            assertEquals(Effect.CHANGED, say("""{"action":"undo"}""").effect)
            assertEquals(WeekPlan(), store.read().plan)
            assertEquals(Effect.NO_CHANGE, say("""{"action":"undo"}""").effect)
            assertEquals(3, refreshed)
        }

    @Test fun `a plan outside the limits changes nothing`() =
        runBlocking {
            for (bad in listOf(""""every_days":3""", """"morning":"13:00"""", """"evening":"late"""", """"weekday":"someday"""")) {
                assertEquals(bad, Effect.FAILED, say("""{"action":"plan",$bad}""").effect)
            }
            assertEquals(WeekMemory(), store.read())
        }

    @Test fun `on the phone the averages do not reach the model`() =
        runBlocking {
            desk.start()
            for (d in 0..6L) measure(at(monday.plusDays(d), 8), 133.0, 87.0)
            now = at(monday.plusDays(8), 9)
            assertTrue(say("""{"action":"status"}""").text.contains("133/87"))
            open = false
            val kept = say("""{"action":"status"}""").text
            assertFalse(kept, "133" in kept || "87" in kept)
            assertTrue(kept, "KEPT_ON_PHONE" in kept)
        }

    @Test fun `the next week falls on the chosen day`() {
        val m = WeekMemory(WeekPlan(30, DayOfWeek.SATURDAY), start = monday)
        // 30 days later is Wednesday 20 January.
        assertEquals(LocalDate.of(2027, 1, 23), WeekDesk.next(m))
        assertNull(WeekDesk.next(m.copy(plan = m.plan.copy(offers = false))))
    }
}
