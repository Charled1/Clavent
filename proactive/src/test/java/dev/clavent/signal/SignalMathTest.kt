package dev.clavent.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class SignalMathTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun series(
        key: String,
        days: Int,
        until: LocalDate = today.minusDays(1),
        value: (LocalDate, Int) -> Double,
    ) = DaySeries(key, (0 until days).associate { i -> until.minusDays((days - 1 - i).toLong()).let { it to value(it, i) } })

    @Test
    fun `the normal range comes from the days before and leaves today out`() {
        val s = series("steps", 30) { _, i -> 8_000.0 + (i % 5) * 500 }
        val d = Deviations.of(s.with(today, 30_000.0), today)!!
        assertEquals(9_000.0, d.median, 0.0)
        assertTrue(d.high <= 10_000.0)
        assertEquals(Deviations.LIMIT, d.position, 0.0)
        assertTrue(d.outside)
    }

    @Test
    fun `the edge of the range sits at the same place for every series`() {
        val skewed = series("spend", 40) { _, i -> if (i % 4 == 0) 400.0 else 100.0 }
        val d = Deviations.of(skewed.with(today, 400.0), today)!!
        assertEquals(Deviations.EDGE, d.position, 1e-9)
        assertFalse(d.outside)
    }

    @Test
    fun `too few days say nothing`() {
        assertNull(Deviations.of(series("sleep", 9) { _, _ -> 400.0 }.with(today, 100.0), today))
        assertNull(Deviations.of(series("sleep", 30) { _, _ -> 400.0 }, today))
    }

    @Test
    fun `an unfinished total is never called low`() {
        val s = series("steps", 30) { _, i -> 8_000.0 + (i % 5) * 500 }.copy(adds = true)
        assertFalse(Deviations.of(s.with(today, 900.0), today)!!.outside)
        assertTrue(Deviations.of(s.with(today, 20_000.0), today)!!.outside)
        val finished = s.with(today.minusDays(1), 900.0)
        assertTrue(Deviations.of(finished, today.minusDays(1), closed = true)!!.outside)
    }

    @Test
    fun `a constant series has no spread and a tiny change is not outside`() {
        val s = series("weight", 30) { _, _ -> 80.0 }
        assertFalse(Deviations.of(s.with(today, 81.0), today)!!.outside)
        assertTrue(Deviations.of(s.with(today, 100.0), today)!!.outside)
    }

    @Test
    fun `weekend spending that tripled is found as a weekend change`() {
        val r = Random(4)
        val s =
            series("spend:market", 56) { d, i ->
                val base = 150.0 + r.nextInt(80)
                if (Days.weekend(d) && i >= 42) base * 3.4 else base
            }
        val weekend = Signals.shifts(listOf(s), today).single()
        assertEquals(DayPart.WEEKEND, weekend.part)
        assertTrue(weekend.after > weekend.before * 2)
        assertTrue(weekend.p < 0.05)
        assertTrue(weekend.days.all(Days::weekend))
    }

    @Test
    fun `noise rarely becomes a change`() {
        var alarms = 0
        repeat(120) { run ->
            val r = Random(run)
            val family = (1..6).map { k -> series("s$k", 56) { _, _ -> 100.0 * r.nextDouble() } }
            if (Signals.shifts(family, today).isNotEmpty()) alarms++
        }
        assertTrue("$alarms of 120 runs on pure noise raised a change", alarms <= 18)
    }

    @Test
    fun `short sleep that lowers the next day's steps is found with its lag`() {
        val r = Random(11)
        val sleep = series("sleep", 45) { _, _ -> 300.0 + r.nextInt(200) }
        val steps =
            DaySeries(
                "steps",
                sleep.values.entries.associate { (d, v) -> d.plusDays(1) to 4_000 + v * 12 + r.nextInt(900) }
                    .filterKeys { it < today },
            )
        val link = Signals.links(listOf(sleep, steps), today).first()
        assertEquals("sleep", link.cause)
        assertEquals("steps", link.effect)
        assertEquals(1, link.lagDays)
        assertTrue(link.rho > 0.6)
        assertTrue(link.highMedian - link.lowMedian > 800)
        assertEquals(link.n, link.high.size + link.low.size)
    }

    @Test
    fun `slowly drifting series that have nothing to do with each other are rarely linked`() {
        var alarms = 0
        repeat(80) { run ->
            val r = Random(1000 + run)
            val family =
                (1..4).map { k ->
                    var level = 0.0
                    series("s$k", 45) { _, _ ->
                        level = level * 0.6 + r.nextDouble() - 0.5
                        level
                    }
                }
            if (Signals.links(family, today).isNotEmpty()) alarms++
        }
        assertTrue("$alarms of 80 unrelated families were linked", alarms <= 12)
    }

    @Test
    fun `a real link is usually found through ordinary noise`() {
        var found = 0
        repeat(60) { run ->
            val r = Random(500 + run)
            val sleep = series("sleep", 45) { _, _ -> r.nextDouble() }
            val steps = series("steps", 45) { d, _ -> (sleep.values[d.minusDays(1)] ?: 0.5) + r.nextDouble() * 0.8 }
            val spend = series("spend", 45) { _, _ -> r.nextDouble() }
            if (Signals.links(listOf(sleep, steps, spend), today).firstOrNull()?.let { it.cause == "sleep" && it.effect == "steps" } == true) found++
        }
        assertTrue("$found of 60 real links were found", found >= 50)
    }

    @Test
    fun `a shared weekly rhythm is not a link`() {
        val r = Random(5)
        val a = series("a", 49) { d, _ -> (if (Days.weekend(d)) 100.0 else 10.0) + r.nextDouble() }
        val b = series("b", 49) { d, _ -> (if (Days.weekend(d)) 900.0 else 90.0) + r.nextDouble() }
        assertTrue(Signals.links(listOf(a, b), today).isEmpty())
    }

    @Test
    fun `the same input always gives the same answer`() {
        val r = Random(3)
        val s = series("x", 56) { _, i -> r.nextDouble() * 50 + if (i > 48) 60 else 0 }
        assertEquals(Signals.shifts(listOf(s), today), Signals.shifts(listOf(s), today))
    }

    @Test
    fun `false discovery control keeps only what survives the whole family`() {
        assertEquals(listOf(0, 2), Stats.discoveries(listOf(0.001, 0.2, 0.01, 0.5, 0.9), 0.1))
        assertEquals(emptyList<Int>(), Stats.discoveries(listOf(0.04, 0.3, 0.6, 0.7, 0.9), 0.1))
        assertEquals(emptyList<Int>(), Stats.discoveries(emptyList(), 0.1))
    }
}
