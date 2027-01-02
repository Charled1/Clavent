package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallAccountTest {
    /** Twenty dollars with a three percent day: 45 cents at risk is most of the limit, not "nothing to lose". */
    @Test fun centsMatterOnASmallAccount() {
        val day = DayRisk(limit = 0.6, result = 0.0, bets = listOf(OpenBet("BTCUSDT", Side.LONG, 0.45)))
        assertTrue(-day.worst > day.small)
        assertTrue(day.free > day.small)
        assertEquals(0.5, DayRisk(300.0, 0.0, emptyList()).small, 1e-9)
    }
}
