package dev.clavent.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

class ForecastAndPriorityTest {
    private val today = LocalDate.of(2026, 12, 22)
    private val end = LocalDate.of(2026, 12, 31)
    private val friday = LocalDate.of(2026, 12, 25)

    private fun spend(
        r: Random,
        from: LocalDate = today.minusDays(60),
        days: Int = 60,
    ) = DaySeries(
        "spend",
        (0 until days).associate { from.plusDays(it.toLong()) to if (r.nextInt(3) == 0) 0.0 else r.nextInt(900).toDouble() },
    )

    @Test
    fun `known payments drop the line on their own day`() {
        val quiet = DaySeries("spend", spend(Random(1)).values.mapValues { 0.0 })
        val f = Forecast.balance(10_000.0, quiet, listOf(friday to 780.0), today, end)!!
        assertEquals(10_000.0, f.days.first { it.date == friday.minusDays(1) }.mid, 0.0)
        assertEquals(9_220.0, f.days.first { it.date == friday }.mid, 0.0)
        assertEquals(9_220.0, f.last.low, 0.0)
        assertEquals(0.0, f.belowZero, 0.0)
    }

    @Test
    fun `eighty percent ranges hold about eighty percent of the time`() {
        var inside = 0
        val runs = 300
        repeat(runs) { i ->
            val r = Random(i)
            val f = Forecast.balance(10_000.0, spend(r), emptyList(), today, end)!!
            val real = 10_000.0 - spend(r, today.plusDays(1), 9).values.values.sum()
            if (real in f.last.low..f.last.high) inside++
        }
        assertTrue("$inside of $runs", inside in (runs * 70 / 100)..(runs * 90 / 100))
    }

    @Test
    fun `a balance that will not last says how likely that is`() {
        val f = Forecast.balance(500.0, spend(Random(2)), emptyList(), today, end)!!
        assertTrue(f.belowZero > 0.9)
        assertNull(Forecast.balance(500.0, spend(Random(2), today.minusDays(9), 9), emptyList(), today, end))
        assertNull(Forecast.balance(500.0, spend(Random(2)), emptyList(), end, end))
    }

    @Test
    fun `one weak side pulls the whole priority down`() {
        assertEquals(0.9, Priority(0.9, 0.9, 0.9, 0.9).value, 1e-9)
        assertTrue(Priority(0.9, 0.05, 0.9, 0.9).value < 0.5)
    }

    @Test
    fun `the user's own choices raise and lower an area`() {
        assertEquals(0.5, Priority.usefulness(Feedback(0, 0)), 0.0)
        assertTrue(Priority.usefulness(Feedback(4, 1)) > 0.6)
        assertTrue(Priority.usefulness(Feedback(0, 6)) < 0.25)
    }

    @Test
    fun `nearer deadlines and longer records count more`() {
        assertTrue(Priority.timing(0) > Priority.timing(3))
        assertTrue(Priority.timing(3) > Priority.timing(14))
        assertEquals(0.5, Priority.timing(null), 0.0)
        assertTrue(Priority.confidence(0.01, 40) > Priority.confidence(0.01, 10))
        assertTrue(Priority.confidence(0.01, 40) > Priority.confidence(0.15, 40))
    }

    @Test
    fun `one suggestion is chosen only when it is worth the interruption`() {
        val weak = Ranked("a", "budget", Priority(0.3, 0.3, 0.3, 0.5))
        val good = Ranked("b", "budget", Priority(0.8, 0.8, 0.7, 0.5))
        val best = Ranked("c", "futures", Priority(0.9, 0.9, 0.8, 0.5))
        assertEquals("c", Ranking.pick(listOf(weak, good, best), emptySet())?.key)
        assertEquals("b", Ranking.pick(listOf(weak, good, best), setOf("c"))?.key)
        assertNull(Ranking.pick(listOf(weak), emptySet()))
    }

    @Test
    fun `a prediction is judged only once its day is over`() {
        val track = Track(listOf(Prediction("balance:2026-12", "budget", 200.0, 3_800.0, end, today)))
        assertEquals(0, track.settle(end) { 900.0 }.judged("budget").size)
        assertTrue(track.settle(end.plusDays(1)) { 900.0 }.judged("budget").single().hit == true)
        assertFalse(track.settle(end.plusDays(1)) { -50.0 }.judged("budget").single().hit!!)
        assertEquals(0, track.settle(end.plusDays(1)) { null }.judged("budget").size)
    }

    @Test
    fun `an area whose predictions miss is trusted less`() {
        fun many(
            hits: Int,
            misses: Int,
        ) = Track(List(hits + misses) { Prediction("k$it", "sleep", 0.0, 1.0, today, today, if (it < hits) 0.5 else 9.0) })
        assertEquals(1.0, Track(emptyList()).trust("sleep"), 0.0)
        assertTrue(many(8, 2).trust("sleep") > 0.9)
        assertTrue(many(2, 8).trust("sleep") < 0.5)
    }

    @Test
    fun `the same prediction is written once and old ones fall away`() {
        val p = Prediction("k", "budget", 0.0, 1.0, end, today)
        assertEquals(listOf(p), Track(emptyList()).add(p).add(p.copy(high = 5.0)).all)
        var t = Track(emptyList())
        repeat(Track.MAX + 20) { t = t.add(p.copy(key = "k$it")) }
        assertEquals(Track.MAX, t.all.size)
        assertEquals("k${Track.MAX + 19}", t.all.last().key)
        assertEquals(t, Track.decode(t.encode()))
        assertEquals(Track(emptyList()), Track.decode("broken"))
    }
}
