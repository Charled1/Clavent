package dev.clavent.perf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZonedDateTime

class NightDrainTest {
    private val midnight = ZonedDateTime.parse("2026-12-20T00:00:00+03:00")
    private val series =
        (0..24).map {
            PerfStore.BatterySample(midnight.plusMinutes(it * 15L).toInstant().toEpochMilli(), 90 - it / 4, false)
        }

    @Test fun idleRequiresContinuousUnpluggedSessions() {
        val now = midnight.plusHours(7)
        assertNull(PerfMath.nightDrain(series, now, screenOffOnly = true))
        val idle = series.mapIndexed { i, sample -> sample.copy(idleSession = if (i < 12) 1L else 2L) }
        assertEquals(PerfMath.NightDrain(345, 5), PerfMath.nightDrain(idle, now, screenOffOnly = true))
        val charging = idle.mapIndexed { i, sample -> sample.copy(charging = i >= 12) }
        assertNull(PerfMath.nightDrain(charging, now, screenOffOnly = true))
        val active = idle.mapIndexed { i, sample -> if (i >= 12) sample.copy(idleSession = null) else sample }
        assertNull(PerfMath.nightDrain(active, now, screenOffOnly = true))
        assertEquals(PerfMath.NightDrain(360, 6), PerfMath.nightDrain(active, now))
    }

    @Test fun lastCompleteNightOnly() {
        assertEquals(PerfMath.NightDrain(360, 6), PerfMath.nightDrain(series.reversed(), midnight.plusHours(26)))
        assertNull(PerfMath.nightDrain(series, midnight.plusHours(5)))
    }

    @Test fun noInterpolationAcrossPowerOrMissingHours() {
        assertNull(PerfMath.nightDrain(series.take(6) + series.takeLast(6), midnight.plusHours(7)))
        val plugged = series.mapIndexed { i, sample -> sample.copy(charging = i <= 7) }
        assertEquals(PerfMath.NightDrain(240, 4), PerfMath.nightDrain(plugged, midnight.plusHours(7)))
    }
}
