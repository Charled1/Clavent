package dev.clavent.brain

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartGeometryTest {
    @Test fun mapsReversedAndPaddedAxesWithoutClippingAnnotations() {
        assertEquals(10f, ChartGeometry.axis(-2, 4, 90f, 10f, -2), 0.0001f)
        assertEquals(90f, ChartGeometry.axis(2, 4, 90f, 10f, -2), 0.0001f)
        assertEquals(70f, ChartGeometry.axis(-1, 4, 10f, 90f, -2), 0.0001f)
        assertEquals(110f, ChartGeometry.axis(3, 4, 90f, 10f, -2), 0.0001f)
        assertEquals(90f, ChartGeometry.axis(3, 4, 90f, 10f, -2, true), 0.0001f)
        assertEquals(50f, ChartGeometry.axis(3, 0, 90f, 10f), 0.0001f)
    }

    @Test fun dayAndMoneyScalesPreserveEndpoints() {
        for (i in 0..31) {
            assertEquals(12f + 336f * i / 31, ChartGeometry.axis(i, 31, 348f, 12f), 0.0001f)
        }
        assertEquals(50f, ChartGeometry.axis(5_000_000_000L, 10_000_000_000L, 100f), 0.0001f)
    }
}
