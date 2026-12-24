package dev.clavent.signal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** ADR-0113 slice 6: what the health area says by itself, and how often it may be wrong. */
class TwiceTest {
    private val start = LocalDate.of(2026, 1, 5)
    private val usual =
        mapOf(
            "blood_pressure" to Triple(128.0, 6.0, 0.2),
            "pulse" to Triple(64.0, 4.0, 0.3),
            "sleep" to Triple(420.0, 50.0, 0.8),
            "steps" to Triple(6_000.0, 2_000.0, -0.5),
            "stress" to Triple(5.0, 2.0, -0.5),
            "water" to Triple(1_700.0, 400.0, 0.2),
            "spo2" to Triple(97.0, 1.0, 0.0),
        )

    /** Days of one person: like their neighbours by [alike], with a weekend of their own, gaps and a slow [drift]. */
    private fun person(
        seed: Int,
        days: Int,
        alike: Double,
        missing: Double,
        drift: Double,
    ): Map<String, DaySeries> {
        val r = Random(seed)
        val g = r.asJavaRandom()
        return usual.mapValues { (key, u) ->
            val (middle, spread, weekend) = u
            var day = g.nextGaussian()
            var slow = 0.0
            val values =
                (0 until days).mapNotNull { i ->
                    day = alike * day + sqrt(1 - alike * alike) * g.nextGaussian()
                    slow += drift * g.nextGaussian()
                    val d = start.plusDays(i.toLong())
                    if (r.nextDouble() < missing) null else d to middle + spread * (day + slow + if (Days.weekend(d)) weekend else 0.0)
                }
            DaySeries(key, values.toMap())
        }
    }

    /** A year of weekly looks after the first twelve weeks: what was told, in order. */
    private fun year(all: Map<String, DaySeries>): List<Pair<Int, String>> {
        var memory = TwiceMemory()
        val told = mutableListOf<Pair<Int, String>>()
        for (week in 0..WEEKS) {
            val before = memory.settled
            memory = Twice.look(all, start.plusDays(Twice.WINDOW + week * 7L), memory)
            memory.settled.filter { (k, v) -> before[k]?.told != v.told }.keys.forEach { told += week to it }
        }
        return told
    }

    @Test
    fun `on days that have nothing to do with each other a year says at most one thing`() {
        val kinds = listOf(Triple(0.2, 0.3, 0.0), Triple(0.4, 0.3, 0.03), Triple(0.6, 0.1, 0.0), Triple(0.6, 0.3, 0.03))
        val years = 60
        var links = 0
        var all = 0
        kinds.forEachIndexed { k, (alike, missing, drift) ->
            repeat(years) { run ->
                val told = year(person(1_000 * k + run, DAYS, alike, missing, drift))
                all += told.size
                links += told.count { !it.second.startsWith("move:") }
            }
        }
        val n = (kinds.size * years).toDouble()
        assertTrue("links a year: ${links / n}", links / n <= 0.1)
        assertTrue("sentences a year: ${all / n}", all / n <= 1.0)
    }

    private fun slept(
        seed: Int,
        strength: Double,
        missing: Double = 0.3,
    ): Map<String, DaySeries> {
        val all = person(seed, DAYS, 0.3, missing, 0.0)
        val sleep = all.getValue("sleep")
        val own = all.getValue("blood_pressure")
        val linked =
            own.values.mapValues { (d, v) ->
                val night = sleep.values[d] ?: return@mapValues v
                val short = (420.0 + (if (Days.weekend(d)) 40.0 else 0.0) - night) / 50
                128 + 6 * (strength * short + sqrt(1 - strength * strength) * (v - 128) / 6)
            }
        return all + ("blood_pressure" to own.copy(values = linked))
    }

    @Test
    fun `a real link is found, but never at first sight`() {
        val weeks = (1..30).mapNotNull { run -> year(slept(run, 0.5)).firstOrNull { it.second == "sleep>blood_pressure" }?.first }
        assertTrue("${weeks.size} of 30", weeks.size >= 25)
        // Twenty-one new days after a first sight are three weeks at the very least.
        assertTrue("${weeks.min()}", weeks.min() >= 3)
    }

    @Test
    fun `with six of ten days missing it stays silent`() {
        val told = (1..20).sumOf { run -> year(slept(run, 0.5, missing = 0.6)).count { it.second == "sleep>blood_pressure" } }
        assertTrue("$told", told <= 4)
    }

    @Test
    fun `a told pair stands on its days, hides for good and fades with them`() {
        val all = slept(3, 0.7)
        val today = start.plusDays(DAYS.toLong() - 1)
        val pair = Twice.PAIRS.first()
        val memory = TwiceMemory(settled = mapOf(pair.key to Settled(up = false, today.minusDays(40), today.minusDays(5))))
        val shown = Twice.shown(all, pair, today, memory)!!
        assertEquals(Twice.counted(all, pair, today), shown.days.size)
        assertEquals(shown.days.size, shown.low.size + shown.high.size)
        assertTrue("${shown.gap}", shown.gap < -3)
        assertNull(Twice.shown(all, pair, today, memory.copy(hidden = setOf(pair.key))))
        assertNull("the other way round is not what was seen", Twice.shown(all, pair, today, memory.copy(settled = mapOf(pair.key to Settled(true, today, today)))))
        val few = all + ("blood_pressure" to all.getValue("blood_pressure").let { s -> s.copy(values = s.values.filterKeys { it > today.minusDays(20) }) })
        assertNull(Twice.shown(few, pair, today, memory))
        assertNull(Twice.shown(all, pair, today, TwiceMemory(waiting = mapOf(pair.key to Suspicion(false, today)))))
    }

    @Test
    fun `a level that moved is told after two more weeks at the new place`() {
        val r = Random(4)

        fun pulse(after: (Int) -> Double) =
            mapOf("pulse" to DaySeries("pulse", (0 until 120).associate { i -> start.plusDays(i.toLong()) to 62 + r.nextInt(5) + after(i) }))
        val stayed = year(pulse { if (it >= 80) 8.0 else 0.0 })
        assertEquals(listOf("move:pulse"), stayed.map { it.second })
        val memory =
            (0..5).fold(TwiceMemory()) { m, w -> Twice.look(pulse { if (it >= 80) 8.0 else 0.0 }, start.plusDays(Twice.WINDOW + w * 7L), m) }
        val move = Twice.moved(pulse { if (it >= 80) 8.0 else 0.0 }, start.plusDays(Twice.WINDOW + 35), memory).single()
        assertEquals(8.0, move.after - move.before, 1.5)
        assertTrue("back where it was", year(pulse { if (it in 80..95) 8.0 else 0.0 }).isEmpty())
    }

    @Test
    fun `there is one look a week`() {
        val all = slept(3, 0.7)
        val day = start.plusDays(200)
        val first = Twice.look(all, day, TwiceMemory())
        assertNotNull(first.looked)
        assertEquals(first, Twice.look(all, day.plusDays(6), first))
        assertEquals(day.plusDays(7), Twice.look(all, day.plusDays(7), first).looked)
    }

    private companion object {
        const val WEEKS = 52
        const val DAYS = 84 + 7 * WEEKS + 1
    }
}
