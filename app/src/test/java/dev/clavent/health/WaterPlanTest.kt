package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WaterPlanTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 23)

    private fun at(
        day: LocalDate,
        h: Int,
        m: Int = 0,
    ) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private fun water(
        t: Long,
        glasses: Int = 1,
        source: String = HealthToday.MANUAL,
    ) = Measurement(metric = HealthMetric.WATER, takenAt = t, reading = Reading(glasses * 250.0), source = source)

    private fun days(
        n: Int,
        vararg times: Pair<Int, Int>,
        glasses: Int = 1,
    ) = (1..n).flatMap { d -> times.map { (h, m) -> water(at(today.minusDays(d.toLong()), h, m), glasses) } }

    private fun ask(
        rows: List<Measurement>,
        h: Int,
        m: Int = 0,
        memory: WaterMemory = WaterMemory(),
        goal: Double? = null,
    ) = WaterPlan.showing(rows, memory, goal, at(today, h, m), zone)

    @Test
    fun `without records it asks after lunch and in the afternoon`() {
        assertEquals(listOf(13 * 60 + 30, 17 * 60 + 30), WaterPlan.times(emptyList(), today, zone))
    }

    @Test
    fun `the times come a little after the hours the user writes water down`() {
        val rows = days(4, 10 to 0, 15 to 10)
        assertEquals(listOf(10 * 60 + 20, 15 * 60 + 30), WaterPlan.times(rows, today, zone))
    }

    @Test
    fun `one known hour keeps a default beside it`() {
        assertEquals(listOf(10 * 60 + 20, 13 * 60 + 30), WaterPlan.times(days(3, 10 to 0), today, zone))
    }

    @Test
    fun `two days, today and evening fill-ins teach nothing`() {
        val fills = (1..5).map { water(at(today.minusDays(it.toLong()), 10), 3, WaterPlan.DAY_FILL) }
        val rows = days(2, 10 to 0) + water(at(today, 10)) + fills
        assertEquals(listOf(13 * 60 + 30, 17 * 60 + 30), WaterPlan.times(rows, today, zone))
    }

    @Test
    fun `it asks at the time and stops ninety minutes later`() {
        assertNull(ask(emptyList(), 13, 29))
        assertEquals(WaterAsk.Glass(at(today, 13, 30)), ask(emptyList(), 13, 30))
        assertEquals(WaterAsk.Glass(at(today, 13, 30)), ask(emptyList(), 14, 59))
        assertNull(ask(emptyList(), 15, 0))
    }

    @Test
    fun `water written in the hour before is not asked again`() {
        assertNull(ask(listOf(water(at(today, 12, 45))), 13, 30))
        assertEquals(WaterAsk.Glass(at(today, 13, 30)), ask(listOf(water(at(today, 11, 0))), 13, 30))
    }

    @Test
    fun `an answer, a reached goal and a rest keep it quiet`() {
        val due = at(today, 13, 30)
        assertNull(ask(emptyList(), 13, 40, WaterMemory(answered = setOf(due))))
        assertNull(ask(emptyList(), 13, 40, WaterMemory(restUntil = due + 86_400_000L)))
        assertNull(ask(listOf(water(at(today, 8), 8)), 13, 40, goal = 2000.0))
    }

    @Test
    fun `the evening question names the usual day only when three days are written`() {
        val three = water(at(today, 9), 3)
        assertEquals(WaterAsk.Day(at(today, 21, 15), 3, 7, 7), ask(days(3, 12 to 0, glasses = 7) + three, 21, 15))
        assertEquals(WaterAsk.Day(at(today, 21, 15), 3, null, 8), ask(days(2, 12 to 0, glasses = 7) + three, 21, 20))
        assertEquals(WaterAsk.Day(at(today, 21, 15), 3, null, 10), ask(listOf(three), 21, 20, goal = 2500.0))
    }

    @Test
    fun `a day one glass short or already answered is left alone in the evening`() {
        val usual = days(5, 12 to 0, glasses = 7)
        assertNull(ask(usual + water(at(today, 9), 6), 21, 30))
        assertNull(ask(usual, 21, 30, WaterMemory(answered = setOf(at(today, 21, 15)))))
    }

    @Test
    fun `the evening question still comes in a week of rest`() {
        assertTrue(ask(emptyList(), 21, 30, WaterMemory(restUntil = Long.MAX_VALUE)) is WaterAsk.Day)
    }

    @Test
    fun `the evening question comes before quiet hours`() {
        assertEquals(21 * 60 + 15, WaterPlan.evening(null))
        assertEquals(21 * 60 + 15, WaterPlan.evening(23 * 60))
        assertEquals(20 * 60 + 15, WaterPlan.evening(21 * 60))
        assertEquals(21 * 60 + 15, WaterPlan.evening(1 * 60))
    }

    @Test
    fun `it wakes at each start and end`() {
        fun wake(
            h: Int,
            m: Int = 0,
        ) = WaterPlan.nextWake(emptyList(), at(today, h, m), zone)
        assertEquals(at(today, 13, 30), wake(8))
        assertEquals(at(today, 15, 0), wake(13, 30))
        assertEquals(at(today, 21, 15), wake(19, 0))
        assertEquals(at(today.plusDays(1), 0), wake(21, 15))
        assertEquals(at(today.plusDays(1), 13, 30), WaterPlan.nextWake(emptyList(), at(today.plusDays(1), 0), zone))
    }

    @Test
    fun `six questions left alone bring a week of rest`() {
        var memory = WaterMemory()
        repeat(6) { i ->
            val due = at(today.plusDays(i.toLong()), 13, 30)
            memory = WaterPlan.settle(memory, emptyList(), WaterAsk.Glass(due), due)
            assertEquals(due, memory.shown)
            memory = WaterPlan.settle(memory, emptyList(), null, due + WaterPlan.GLASS_WINDOW_MS)
        }
        assertEquals(at(today.plusDays(5), 13, 30) + WaterPlan.GLASS_WINDOW_MS + WaterPlan.REST_MS, memory.restUntil)
        assertEquals(0, memory.ignored)
    }

    @Test
    fun `an answer or water written meanwhile clears the count`() {
        val due = at(today, 13, 30)
        val shown = WaterMemory(shown = due, ignored = 2)
        assertEquals(0, WaterPlan.settle(shown.copy(answered = setOf(due)), emptyList(), null, due + 1).ignored)
        assertEquals(0, WaterPlan.settle(shown, listOf(water(due + 60_000)), null, due + 120_000).ignored)
        assertEquals(2, WaterPlan.settle(shown, emptyList(), WaterAsk.Glass(due), due + 1).ignored)
    }
}
