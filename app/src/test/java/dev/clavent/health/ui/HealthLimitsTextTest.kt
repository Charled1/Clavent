package dev.clavent.health.ui

import dev.clavent.health.Limits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthLimitsTextTest {
    @Test fun `a row says which limits are set`() {
        assertEquals("50–100", limitsText(Limits(50.0, 100.0)))
        assertEquals("≥ 92", limitsText(Limits(92.0, null)))
        assertEquals("≤ 37.5", limitsText(Limits(null, 37.5)))
        assertNull(limitsText(Limits(null, null)))
    }
}
