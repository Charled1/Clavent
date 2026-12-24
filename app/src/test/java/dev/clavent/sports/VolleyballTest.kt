package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Public BYOK build: volleyball stays catalogued without a source; the set-watch logic itself is unchanged. */
class VolleyballTest {
    private val efeler = Leagues.byId("tvf.efeler")!!

    @Test
    fun `the catalog has Efeler and Sultanlar without a source, and volleyball is off at first`() {
        assertEquals(listOf("tvf.efeler", "tvf.sultanlar"), Leagues.of(Sport.VOLLEYBALL).map { it.id })
        assertEquals(Source.NONE, efeler.source)
        assertEquals(Region.TR, efeler.region)
        assertFalse(Leagues.covered(Sport.VOLLEYBALL))
        assertFalse(SportsPrefs(MemoryKv()).enabled(Sport.VOLLEYBALL))
        assertTrue("tvf.efeler" in SportsPrefs(MemoryKv()).followed())
    }

    @Test
    fun `the favourite's set ends, the tie-break and a missed set end`() {
        val kv = MemoryKv()
        val prefs =
            SportsPrefs(kv).apply {
                setEnabled(Sport.VOLLEYBALL, true)
                setFavorite(Sport.VOLLEYBALL, FavTeam("gal", "Galatasaray", "tvf.efeler"))
            }
        val watch = SportsWatch(prefs, kv, { 0L }) { null }

        fun g(
            sets: List<Pair<Int, Int>>,
            hs: Int,
            aws: Int,
        ): Game {
            val home = Side("gal", "Galatasaray", "", hs)
            val away = Side("hb", "Halkbank", "", aws)
            val brk = hs + aws == sets.size
            return Game(
                "v1", "tvf.efeler", Sport.VOLLEYBALL, 0, GameState.LIVE, "", home, away,
                periods = sets, period = sets.size, breakAfter = brk,
            )
        }
        watch.step(listOf(g(listOf(10 to 8), 0, 0)))
        val s1 = watch.step(listOf(g(listOf(25 to 20), 1, 0)))
        assertEquals(listOf(AlertKind.SET_END), s1.map { it.kind })
        assertEquals(1, s1.single().period)
        assertTrue(watch.step(listOf(g(listOf(25 to 20, 3 to 1), 1, 0))).isEmpty())
        val s3 = watch.step(listOf(g(listOf(25 to 20, 22 to 25, 25 to 23, 5 to 5), 2, 1)))
        assertEquals(listOf(AlertKind.SET_END), s3.map { it.kind })
        assertEquals(3, s3.single().period)
        val tb = watch.step(listOf(g(listOf(25 to 20, 22 to 25, 25 to 23, 23 to 25, 1 to 0), 2, 2)))
        assertEquals(listOf(AlertKind.SET_END, AlertKind.TIE_BREAK), tb.map { it.kind })
        assertTrue(tb.all { it.team })
    }
}
