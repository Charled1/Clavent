package dev.clavent.health

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** ADR-0045 slice 1: what the Today tab and the home sentence show. */
class HealthTodayTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(
        d: Int,
        h: Int,
        m: Int = 0,
    ) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()

    private val now = at(5, 14)

    private fun r(
        metric: HealthMetric,
        v1: Double,
        t: Long,
        v2: Double? = null,
        source: String = "FitCloud",
    ) = Measurement(metric = metric, takenAt = t, reading = Reading(v1, v2), source = source)

    @Test fun onlyTrackedMetricsAppearWithTheirLatestAndLastSevenDays() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            repo.upsert(r(HealthMetric.BLOOD_PRESSURE, 131.0, at(1, 9), 84.0))
            repo.upsert(r(HealthMetric.BLOOD_PRESSURE, 128.0, at(5, 9, 2), 82.0))
            repo.upsert(r(HealthMetric.BLOOD_PRESSURE, 140.0, at(1, 8) - 30L * 86_400_000, 90.0))
            val prefs = MemoryHealthPrefs().apply { setTracked(HealthMetric.GLUCOSE, false) }
            val today = HealthToday.read(repo, prefs, now, zone)
            assertEquals(HealthMetric.entries - HealthMetric.GLUCOSE, today.map { it.metric })
            val bp = today.first { it.metric == HealthMetric.BLOOD_PRESSURE }
            assertEquals(128.0, bp.latest!!.reading.v1, 0.0)
            assertEquals(listOf(131.0, 128.0), bp.week.map { it.reading.v1 })
            assertNull(today.first { it.metric == HealthMetric.PULSE }.latest)
        }

    @Test fun waterAddsUpTodayAndATapInTheSameMinuteAddsToIt() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            repo.upsert(r(HealthMetric.WATER, 500.0, at(4, 22), source = "manual"))
            HealthToday.addWater(repo, at(5, 10), zone)
            HealthToday.addWater(repo, at(5, 10) + 20_000, zone)
            HealthToday.addWater(repo, at(5, 13), zone)
            val week = repo.between(HealthMetric.WATER, 0, now)
            assertEquals(750.0, HealthToday.todayTotal(week, now, zone), 0.0)
            assertEquals(3, week.size)
        }

    @Test fun bmiNeedsBothWeightAndHeight() {
        assertEquals(25.1, HealthToday.bmi(81.4, 180.0)!!, 0.05)
        assertNull(HealthToday.bmi(81.4, null))
        assertNull(HealthToday.bmi(null, 180.0))
    }

    @Test fun theHomeSentenceShowsTodaysPressureOnlyWhenTrackedAndMeasuredToday() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            val prefs = MemoryHealthPrefs()
            repo.upsert(r(HealthMetric.BLOOD_PRESSURE, 131.0, at(4, 9), 84.0))
            assertNull(HealthToday.homePressure(repo, prefs, now, zone))
            repo.upsert(r(HealthMetric.BLOOD_PRESSURE, 128.0, at(5, 9), 82.0))
            assertEquals("128/82", HealthToday.homePressure(repo, prefs, now, zone))
            prefs.setTracked(HealthMetric.BLOOD_PRESSURE, false)
            assertNull(HealthToday.homePressure(repo, prefs, now, zone))
        }
}
