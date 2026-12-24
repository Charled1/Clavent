package dev.clavent.health

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0113: the fixed danger rule. Three fresh readings in a row before "call", and nothing can turn it off. */
class DangerTest {
    private var now = 1_000 * MINUTE_MS
    private val store = MemoryDangerStore()
    private val said = mutableListOf<Pair<HealthMetric, DangerStage>>()
    private val quiet = mutableListOf<HealthMetric>()
    private val watch = DangerWatch(store, { now }, say = { m, stage -> said += m.metric to stage }, quiet = { quiet += it })
    private val limits = mutableListOf<Int>()
    private val prefs = MemoryHealthPrefs()
    private val repo = AlertingHealthRepo(InMemoryHealthRepo(), prefs, watch) { _, side -> limits += side }

    private fun pressure(
        sys: Double,
        dia: Double = 90.0,
        at: Long = now,
        source: String = "manual",
        timeKnown: Boolean = true,
    ) = save(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at, reading = Reading(sys, dia), source = source, timeKnown = timeKnown))

    private fun one(
        metric: HealthMetric,
        v: Double,
    ) = save(Measurement(metric = metric, takenAt = now, reading = Reading(v), source = "FitCloud"))

    private fun save(m: Measurement) = runBlocking { repo.upsert(m) }

    private val stages get() = said.map { it.second }

    @Test fun `each line has its own exact edge`() {
        fun side(
            m: HealthMetric,
            a: Double,
            b: Double? = null,
        ) = Danger.side(m, Reading(a, b))
        assertNull(side(HealthMetric.BLOOD_PRESSURE, 179.0, 119.0))
        assertEquals(1, side(HealthMetric.BLOOD_PRESSURE, 180.0, 80.0))
        assertEquals(1, side(HealthMetric.BLOOD_PRESSURE, 150.0, 120.0))
        assertNull(side(HealthMetric.SPO2, 93.0))
        assertEquals(-1, side(HealthMetric.SPO2, 92.0))
        assertNull(side(HealthMetric.GLUCOSE, 70.0))
        assertEquals(-1, side(HealthMetric.GLUCOSE, 69.0))
        assertNull(side(HealthMetric.GLUCOSE, 240.0))
        assertEquals(1, side(HealthMetric.GLUCOSE, 241.0))
        assertNull(side(HealthMetric.PULSE, 200.0))
    }

    @Test fun `two ask for another one, the third in a row says call`() {
        repeat(3) {
            pressure(184.0)
            now += 6 * MINUTE_MS
        }
        assertEquals(listOf(DangerStage.AGAIN, DangerStage.AGAIN, DangerStage.CALL), stages)
    }

    @Test fun `one inside starts the count again and takes the notice away`() {
        pressure(184.0)
        now += 6 * MINUTE_MS
        pressure(186.0)
        now += 6 * MINUTE_MS
        pressure(150.0)
        now += 6 * MINUTE_MS
        pressure(185.0)
        assertEquals(listOf(DangerStage.AGAIN, DangerStage.AGAIN, DangerStage.AGAIN), stages)
        assertEquals(listOf(HealthMetric.BLOOD_PRESSURE), quiet)
    }

    @Test fun `the same minute written twice is one measurement, and correcting a typing mistake ends it`() {
        pressure(184.0)
        now += 20_000
        pressure(185.0)
        now += 20_000
        pressure(186.0)
        assertFalse(DangerStage.CALL in stages)
        now += 10_000
        pressure(126.0)
        assertNull(store.run(HealthMetric.BLOOD_PRESSURE))
    }

    @Test fun `an old, a future and a clockless reading prove nothing about now`() {
        pressure(190.0, at = now - 31 * MINUTE_MS)
        pressure(190.0, at = now + 10 * MINUTE_MS)
        pressure(190.0, timeKnown = false)
        assertTrue(said.isEmpty())
        pressure(190.0, at = now - 30 * MINUTE_MS)
        assertEquals(listOf(DangerStage.AGAIN), stages)
    }

    @Test fun `readings hours apart are not in a row`() {
        repeat(3) {
            pressure(184.0)
            now += 40 * MINUTE_MS
        }
        assertEquals(List(3) { DangerStage.AGAIN }, stages)
    }

    @Test fun `a late one from before the last changes nothing`() {
        pressure(184.0)
        val run = store.run(HealthMetric.BLOOD_PRESSURE)
        pressure(120.0, at = now - 10 * MINUTE_MS)
        assertEquals(run, store.run(HealthMetric.BLOOD_PRESSURE))
    }

    @Test fun `a watch's pressure asks for the cuff, never counts, and does not nag`() {
        repeat(4) {
            pressure(190.0, source = "FitCloud")
            now += 5 * MINUTE_MS
        }
        assertEquals(listOf(DangerStage.USE_CUFF), stages)
        assertNull(store.run(HealthMetric.BLOOD_PRESSURE))
        // A watch that reads fine does not undo what the cuff said.
        pressure(188.0)
        now += 2 * MINUTE_MS
        pressure(120.0, source = "FitCloud")
        assertEquals(1, store.run(HealthMetric.BLOOD_PRESSURE)!!.times.size)
    }

    @Test fun `a watch's oxygen counts, and high and low sugar are different rows`() {
        repeat(3) {
            one(HealthMetric.SPO2, 90.0)
            now += 2 * MINUTE_MS
        }
        assertEquals(HealthMetric.SPO2 to DangerStage.CALL, said.last())
        one(HealthMetric.GLUCOSE, 60.0)
        now += 2 * MINUTE_MS
        one(HealthMetric.GLUCOSE, 300.0)
        assertEquals(1, store.run(HealthMetric.GLUCOSE)!!.times.size)
    }

    @Test fun `it speaks without a limit of the user's, and only once when there is one`() {
        prefs.setLimits(HealthMetric.BLOOD_PRESSURE, Limits(null, 140.0))
        pressure(184.0)
        assertEquals(listOf(DangerStage.AGAIN), stages)
        assertTrue(limits.isEmpty())
        now += 5 * MINUTE_MS
        pressure(150.0)
        assertEquals(listOf(1), limits)
    }

    @Test fun `a deleted reading no longer counts`() {
        pressure(184.0)
        now += 5 * MINUTE_MS
        pressure(185.0)
        runBlocking { repo.delete(listOf(repo.latest(HealthMetric.BLOOD_PRESSURE)!!.id)) }
        assertEquals(1, store.run(HealthMetric.BLOOD_PRESSURE)!!.times.size)
        runBlocking { repo.delete(listOf(repo.latest(HealthMetric.BLOOD_PRESSURE)!!.id)) }
        assertNull(store.run(HealthMetric.BLOOD_PRESSURE))
    }
}
