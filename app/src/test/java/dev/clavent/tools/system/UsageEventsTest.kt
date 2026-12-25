package dev.clavent.tools.system

import org.junit.Assert.assertEquals
import org.junit.Test

/** Orion t9: yesterday came out as 32 h (foreground-service time was counted); screen time is resumed..paused spans. */
class UsageEventsTest {
    private val r = UsageSummary.RESUMED
    private val p = UsageSummary.PAUSED

    @Test fun `spans between resumed and paused, per app`() {
        val ev =
            listOf(
                UsageSummary.Ev("a", r, 100),
                UsageSummary.Ev("a", p, 400),
                UsageSummary.Ev("b", r, 400),
                UsageSummary.Ev("b", p, 500),
                UsageSummary.Ev("a", r, 600),
                UsageSummary.Ev("a", p, 700),
            )
        assertEquals(mapOf("a" to (400L to 700L), "b" to (100L to 500L)), UsageSummary.foreground(ev, 0, 1_000))
    }

    @Test fun `an app already in front at the start counts from the start, one still in front up to the end`() {
        val ev = listOf(UsageSummary.Ev("a", p, 300), UsageSummary.Ev("b", r, 800))
        assertEquals(mapOf("a" to (300L to 300L), "b" to (200L to 1_000L)), UsageSummary.foreground(ev, 0, 1_000))
    }

    @Test fun `a second resume without a pause does not double count`() {
        val ev = listOf(UsageSummary.Ev("a", r, 100), UsageSummary.Ev("a", r, 200), UsageSummary.Ev("a", p, 300))
        assertEquals(200L, UsageSummary.foreground(ev, 0, 1_000).getValue("a").first)
    }

    @Test fun `the total of a day never passes the day`() {
        // Two apps each "resumed" all day (one never paused): overlapping time is not real screen time twice.
        val ev = listOf(UsageSummary.Ev("a", r, 0), UsageSummary.Ev("b", r, 0))
        val total = UsageSummary.foreground(ev, 0, 1_000).values.sumOf { it.first }
        assertEquals(1_000L, total)
    }
}
