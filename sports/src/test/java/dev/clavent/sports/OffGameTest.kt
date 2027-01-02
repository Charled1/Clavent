package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A game that was not played must not read as a goalless draw, whichever source brings it. */
class OffGameTest {
    private val league = Leagues.byId("tur.1")!!

    private fun espn(
        name: String,
        state: String,
        score: String = "0",
    ) = EspnParse.scoreboard(
        """{"events":[{"id":"1","date":"2026-12-05T17:00Z","status":{"type":{"name":"$name","state":"$state","shortDetail":"x"}},
        "competitions":[{"competitors":[
        {"homeAway":"home","score":"$score","team":{"id":"432","displayName":"Galatasaray"}},
        {"homeAway":"away","score":"0","team":{"id":"9","displayName":"Göztepe"}}]}]}]}""",
        league,
    ).single()

    @Test
    fun `postponed and cancelled games carry no score`() {
        for ((name, off) in listOf("STATUS_POSTPONED" to Off.POSTPONED, "STATUS_CANCELED" to Off.CANCELLED)) {
            val g = espn(name, "post")
            assertEquals(off, g.off)
            assertNull(g.home.score)
            assertNull(g.away.score)
            assertTrue(!g.played)
        }
    }

    @Test
    fun `a stopped game keeps the score it stopped at, a finished one is untouched`() {
        val stopped = espn("STATUS_ABANDONED", "post", "2")
        assertEquals(Off.SUSPENDED, stopped.off)
        assertEquals(2, stopped.home.score)
        assertTrue(!stopped.played && !stopped.over)
        val done = espn("STATUS_FULL_TIME", "post", "2")
        assertNull(done.off)
        assertTrue(done.played && done.over)
    }

    @Test
    fun `the football source's postponed word is understood too`() {
        val g =
            LiveFootballParse.matches(
                """{"success":true,"data":{"date":"2026-12-05","matches":[{"id":"m","league":{"name":"Trendyol Süper Lig"},"kickoff":"19:00",
                "status":{"status":"postponed","display":"PPD"},"home":{"id":"a","name":"A","score":0},"away":{"id":"b","name":"B","score":0}}]}}""",
            ).single()
        assertEquals(Off.POSTPONED, g.off)
        assertNull(g.home.score)
    }
}
