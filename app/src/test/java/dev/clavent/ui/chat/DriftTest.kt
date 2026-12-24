package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class DriftTest {
    @Test fun `drift distance follows elapsed time, not frame count`() {
        val at60 = (1..60).sumOf { driftDelta(speedPxPerSec = 30f, frameNanos = 16_666_667L).toDouble() }
        val at120 = (1..120).sumOf { driftDelta(speedPxPerSec = 30f, frameNanos = 8_333_333L).toDouble() }
        assertEquals(30.0, at60, 0.1)
        assertEquals(30.0, at120, 0.1)
    }

    @Test fun `a long pause does not jump the row`() {
        assertEquals(driftDelta(30f, 100_000_000L), driftDelta(30f, 5_000_000_000L), 0.0001f)
    }
}
