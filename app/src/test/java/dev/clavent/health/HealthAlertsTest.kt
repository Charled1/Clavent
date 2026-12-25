package dev.clavent.health

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** ADR-0045: limits the user sets (no defaults); a new reading past one raises a notice. */
class HealthAlertsTest {
    @Test
    fun `no limit means no alert, and a reading past a limit says which side`() {
        assertNull(HealthAlerts.breach(Reading(190.0, 110.0), Limits(null, null)))
        assertEquals(1, HealthAlerts.breach(Reading(150.0, 95.0), Limits(null, 140.0)))
        assertEquals(-1, HealthAlerts.breach(Reading(60.0), Limits(70.0, 180.0)))
        assertNull(HealthAlerts.breach(Reading(100.0), Limits(70.0, 180.0)))
    }

    @Test
    fun `the store raises only for new readings past the user's limit`() =
        runBlocking {
            val prefs = MemoryHealthPrefs().apply { setLimits(HealthMetric.GLUCOSE, Limits(70.0, 180.0)) }
            val raised = mutableListOf<Pair<HealthMetric, Int>>()
            val repo = AlertingHealthRepo(InMemoryHealthRepo(), prefs) { m, side -> raised += m.metric to side }
            repo.upsert(Measurement(metric = HealthMetric.GLUCOSE, takenAt = 1, reading = Reading(210.0), source = "x"))
            repo.upsert(Measurement(metric = HealthMetric.GLUCOSE, takenAt = 120_000, reading = Reading(100.0), source = "x"))
            repo.upsert(Measurement(metric = HealthMetric.PULSE, takenAt = 1, reading = Reading(190.0), source = "x"))
            assertEquals(listOf(HealthMetric.GLUCOSE to 1), raised)
            assertEquals(Limits(70.0, 180.0), prefs.limits(HealthMetric.GLUCOSE))
            assertEquals(Limits(null, null), prefs.limits(HealthMetric.PULSE))
        }

    @Test
    fun `a reading saved again in the same slot raises once, unless it newly crosses a line`() =
        runBlocking {
            val prefs = MemoryHealthPrefs().apply { setLimits(HealthMetric.GLUCOSE, Limits(70.0, 180.0)) }
            val raised = mutableListOf<Int>()
            val repo = AlertingHealthRepo(InMemoryHealthRepo(), prefs) { _, side -> raised += side }

            fun g(v: Double) = Measurement(metric = HealthMetric.GLUCOSE, takenAt = 1_000, reading = Reading(v), source = "x")
            repo.upsert(g(210.0))
            repo.upsert(g(215.0))
            repo.upsert(g(60.0))
            repo.upsert(g(100.0))
            repo.upsert(g(200.0))
            assertEquals(listOf(1, -1, 1), raised)
        }
}
