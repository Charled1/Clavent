package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SizingTest {
    private val rules = RuleSet(leverage = 10, r6RiskPct = 5.0)

    @Test fun `sizing matches gate js`() {
        val sizing = Sizing.compute(10.36, 10.50, 9.95, 7.76, rules, 0.01)
        assertEquals(2.41, sizing.qty, 1e-9)
        assertEquals(24.97, sizing.notional, 0.01)
        assertEquals(0.388, sizing.risk, 0.002)
        assertEquals(2.42, sizing.netRr, 0.02)
    }

    @Test fun `leverage 5 caps notional at equity times leverage times 60 percent`() {
        val sizing = Sizing.compute(10.36, 10.50, 9.95, 7.76, RuleSet(leverage = 5, r6RiskPct = 5.0), 0.01)
        assertEquals(2.24, sizing.qty, 1e-9)
        assertEquals(23.2064, sizing.notional, 1e-9)
        assertTrue(sizing.margin <= 7.76 * 0.60 + 1e-9)
    }

    @Test fun `R6 risk budget caps the position size`() {
        val sizing = Sizing.compute(10.36, 10.50, 9.95, 7.76, rules.copy(r6RiskPct = 1.0), 0.01)
        assertTrue(sizing.risk <= 7.76 * 0.01 + 1e-9)
        assertEquals(0.48, sizing.qty, 1e-9)
    }

    @Test fun `quantity is floored to the exact step`() {
        val sizing = Sizing.compute(10.36, 10.50, 9.95, 7.76, rules, 0.1)
        assertEquals(2.4, sizing.qty, 1e-12)
        assertEquals(24.864, sizing.notional, 1e-12)
    }

    @Test fun `every experiment rule key reads and writes its threshold`() {
        for (key in RuleKey.entries) {
            val changed = rules.withValue(key, 7.25)
            assertEquals(7.25, changed.value(key), 0.0)
        }
    }

    @Test fun `tighten direction distinguishes minimums from maximums`() {
        assertFalse(RuleKey.R1.tightenIsLower)
        assertFalse(RuleKey.R2.tightenIsLower)
        assertTrue(RuleKey.R4.tightenIsLower)
        assertTrue(RuleKey.R6.tightenIsLower)
        assertFalse(RuleKey.R7A.tightenIsLower)
        assertFalse(RuleKey.R7B.tightenIsLower)
        assertFalse(RuleKey.R8B.tightenIsLower)
        assertTrue(RuleKey.R9_BREAKEVEN_ROI.tightenIsLower)
    }
}
