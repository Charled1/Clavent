package dev.clavent.sports

import dev.clavent.R
import dev.clavent.sports.ui.alertsHint
import org.junit.Assert.assertEquals
import org.junit.Test

/** Orion t3: the line under the alert chips follows the chosen level, per sport. */
class SportsNamesTest {
    @Test
    fun `each sport and level has its own hint, off is shared`() {
        val hints = Sport.entries.flatMap { s -> NotifyLevel.entries.map { alertsHint(s, it) } }
        assertEquals(setOf(R.string.sports_alerts_hint_off), Sport.entries.map { alertsHint(it, NotifyLevel.OFF) }.toSet())
        assertEquals(Sport.entries.size * 2 + 1, hints.distinct().size)
        assertEquals(R.string.sports_alerts_hint_football_every, alertsHint(Sport.FOOTBALL, NotifyLevel.EVERY))
    }
}
