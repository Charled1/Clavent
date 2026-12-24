package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0046 slice 2: the favourite team's quarter ends, a tight finish (last 2 minutes, gap ≤ 5) and overtime. */
class SportsWatchBasketballTest {
    private val now = 1_800_000_000_000L
    private val kv = MemoryKv()
    private val prefs =
        SportsPrefs(kv).apply {
            setEnabled(Sport.BASKETBALL, true)
            setFavorite(Sport.BASKETBALL, FavTeam("ULK", "Fenerbahce", "el.E"))
        }
    private val watch = SportsWatch(prefs, kv, { now }) { null }

    private fun game(
        period: Int,
        clock: String,
        hs: Int,
        aws: Int,
        brk: Boolean = false,
        home: String = "ULK",
        state: GameState = GameState.LIVE,
    ) = Game("b1", "el.E", Sport.BASKETBALL, now, state, clock, Side(home, home, home, hs), Side("IST", "Efes", "EFS", aws), period = period, breakAfter = brk)

    @Test
    fun `each quarter end once, then a tight finish once, then overtime`() {
        watch.step(listOf(game(1, "3:00", 20, 18)))
        assertEquals(listOf(AlertKind.QUARTER_END), watch.step(listOf(game(1, "0.0", 25, 20, brk = true))).map { it.kind })
        assertTrue(watch.step(listOf(game(1, "0.0", 25, 20, brk = true))).isEmpty())
        // A missed break still counts when the next quarter is already on.
        val q = watch.step(listOf(game(3, "9:00", 50, 47)))
        assertEquals(listOf(AlertKind.QUARTER_END), q.map { it.kind })
        assertEquals(2, q.single().period)
        assertEquals(3, watch.step(listOf(game(4, "2:30", 80, 77))).single().period)
        val close = watch.step(listOf(game(4, "1:45", 80, 78)))
        assertEquals(listOf(AlertKind.CLOSE_FINISH), close.map { it.kind })
        assertTrue(watch.step(listOf(game(4, "1:10", 82, 80))).isEmpty())
        val ot = watch.step(listOf(game(5, "5:00", 88, 88)))
        assertEquals(listOf(AlertKind.QUARTER_END, AlertKind.OVERTIME), ot.map { it.kind })
        assertTrue(ot.all { it.team })
    }

    @Test
    fun `a wide gap late is no tight finish, and other games' quarters come only at every event`() {
        watch.step(listOf(game(4, "3:00", 90, 70)))
        assertTrue(watch.step(listOf(game(4, "1:00", 92, 70))).isEmpty())
        val other = { p: Int, b: Boolean -> game(p, "0.0", 10, 10, brk = b, home = "OLY").copy(id = "b2") }
        watch.step(listOf(other(1, false)))
        assertTrue(watch.step(listOf(other(1, true))).isEmpty())
        prefs.setNotify(Sport.BASKETBALL, NotifyLevel.EVERY)
        val q = watch.step(listOf(other(2, true)))
        assertEquals(listOf(AlertKind.QUARTER_END), q.map { it.kind })
        assertTrue(!q.single().team)
    }

    @Test
    fun `seconds left reads period clocks`() {
        assertEquals(105, SportsWatch.secondsLeft("1:45"))
        assertEquals(45, SportsWatch.secondsLeft("45.3"))
        assertEquals(132, SportsWatch.secondsLeft("02:12"))
        assertEquals(null, SportsWatch.secondsLeft(""))
    }
}
