package dev.clavent.health

import dev.clavent.mind.MindSources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A day's number is one number wherever it is read: Proaktif, the home, the goals. */
class HealthDayTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 5)

    private fun row(
        metric: HealthMetric,
        value: Double,
        hour: Int,
        source: String = "watch",
        on: LocalDate = day,
    ) = Measurement(metric = metric, takenAt = at(on, hour), reading = Reading(value), source = source)

    private fun at(
        on: LocalDate,
        hour: Int,
    ) = on.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun both(rows: List<Measurement>): Pair<Double, Double> =
        MindSources.totals("x", rows, zone).values.getValue(day) to HealthToday.todayTotal(rows, at(day, 23), zone)

    private fun assertDay(
        expected: Double,
        vararg rows: Measurement,
    ) = assertEquals(expected to expected, both(rows.toList()))

    @Test fun `the watch's running step count is not added to itself`() =
        assertDay(
            6_200.0,
            row(HealthMetric.STEPS, 2_000.0, 9),
            row(HealthMetric.STEPS, 6_200.0, 21),
            row(HealthMetric.STEPS, 6_000.0, 22, "manual"),
        )

    @Test fun `glasses of water add up`() {
        assertDay(750.0, row(HealthMetric.WATER, 250.0, 9), row(HealthMetric.WATER, 500.0, 18))
    }

    @Test fun `the same night written twice is slept once`() {
        assertDay(420.0, row(HealthMetric.SLEEP, 420.0, 9), row(HealthMetric.SLEEP, 420.0, 21))
        assertDay(430.0, row(HealthMetric.SLEEP, 415.0, 9), row(HealthMetric.SLEEP, 430.0, 13, "manual"))
    }

    @Test fun `half a night read early in the morning is part of that night`() =
        assertDay(420.0, row(HealthMetric.SLEEP, 90.0, 4), row(HealthMetric.SLEEP, 420.0, 9))

    @Test fun `a nap is added to the night, once`() {
        assertDay(480.0, row(HealthMetric.SLEEP, 420.0, 8), row(HealthMetric.SLEEP, 60.0, 15))
        val night = row(HealthMetric.SLEEP, 420.0, 8)
        assertDay(480.0, night, row(HealthMetric.SLEEP, 60.0, 15), row(HealthMetric.SLEEP, 60.0, 20))
        assertDay(45.0, row(HealthMetric.SLEEP, 45.0, 15))
    }

    @Test fun `the step goal and Proaktif see the same days`() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            val before = day.minusDays(1)
            val rows = listOf(3_000.0 to 12, 5_000.0 to 22).map { (n, h) -> row(HealthMetric.STEPS, n, h, on = before) }
            rows.forEach { repo.upsert(it) }
            val average = MindSources.totals("steps", rows, zone).values.values.average()
            val goal = GoalMath.suggest(HealthMetric.STEPS, repo, at(day, 10), zone)
            assertEquals(average + 500.0, goal!!, 0.0)
        }
}
