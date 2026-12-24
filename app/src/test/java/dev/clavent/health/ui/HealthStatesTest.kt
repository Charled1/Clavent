package dev.clavent.health.ui

import dev.clavent.health.FlowItem
import dev.clavent.health.HealthMetric
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.ui.theme.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** P0-12: health reads distinguish loading, no tracked metrics, data and a failed read. */
class HealthStatesTest {
    private val day = MetricDay(HealthMetric.WEIGHT, null, emptyList())

    @Test
    fun `a failed read is an error, not an empty list`() {
        val boom = IllegalStateException("db gone")
        val state = healthDaysState(Result.failure(boom))
        assertTrue(state is UiState.Error)
        assertSame(boom, (state as UiState.Error).cause)
    }

    @Test
    fun `no tracked metrics is empty`() {
        assertEquals(UiState.Empty, healthDaysState(Result.success(emptyList())))
    }

    @Test
    fun `tracked metrics are content even without a reading yet`() {
        assertEquals(UiState.Content(listOf(day)), healthDaysState(Result.success(listOf(day))))
    }

    @Test
    fun `flow items follow the same rule`() {
        val measurement =
            Measurement(
                metric = HealthMetric.STEPS,
                takenAt = 1L,
                reading = Reading(10.0),
                source = "manual",
            )
        val item = FlowItem.Reading(measurement)
        assertEquals(UiState.Content(listOf(item)), flowState(Result.success(listOf(item))))
        assertEquals(UiState.Empty, flowState(Result.success(emptyList())))
        assertTrue(flowState(Result.failure(IllegalStateException("x"))) is UiState.Error)
    }
}
