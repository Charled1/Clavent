package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0046: what the watcher tells the user. The favourite team's moments become cards; others follow the alert level. */
class SportsWatchTest {
    private var now = 1_800_000_000_000L
    private val kv = MemoryKv()
    private val prefs = SportsPrefs(kv).apply { setFavorite(Sport.FOOTBALL, FavTeam("432", "Galatasaray", "tur.1")) }
    private var table: Standings? = null
    private val watch = SportsWatch(prefs, kv, { now }) { table }

    private fun game(
        id: String,
        state: GameState,
        home: String = "432",
        hs: Int? = null,
        aws: Int? = null,
        start: Long = now,
        events: List<GameEvent> = emptyList(),
    ) = Game(id, "tur.1", Sport.FOOTBALL, start, state, "", Side(home, "H$home", "H", hs), Side("997", "Trabzonspor", "TRA", aws), events = events)

    private val goalFor = GameEvent(EventKind.GOAL, "23'", "432", "M. Icardi")
    private val goalAgainst = GameEvent(EventKind.GOAL, "51'", "997", null)
    private val red = GameEvent(EventKind.RED_CARD, "60'", "997", null)

    @Test
    fun `the favourite team's goals, red cards and full time are team alerts, once`() {
        assertTrue(watch.step(listOf(game("g1", GameState.LIVE, hs = 0, aws = 0))).isEmpty())
        val a = watch.step(listOf(game("g1", GameState.LIVE, hs = 1, aws = 1, events = listOf(goalFor, goalAgainst, red))))
        assertEquals(listOf(AlertKind.GOAL_FOR, AlertKind.GOAL_AGAINST, AlertKind.RED_CARD), a.map { it.kind })
        assertTrue(a.all { it.team })
        assertTrue(watch.step(listOf(game("g1", GameState.LIVE, hs = 1, aws = 1, events = listOf(goalFor, goalAgainst, red)))).isEmpty())
        val ft = watch.step(listOf(game("g1", GameState.POST, hs = 1, aws = 1, events = listOf(goalFor, goalAgainst, red))))
        assertEquals(listOf(AlertKind.FULL_TIME), ft.map { it.kind })
    }

    @Test
    fun `a postponed game is said to be postponed, never ended`() {
        watch.step(listOf(game("g1", GameState.PRE)))
        val put = game("g1", GameState.POST).copy(off = Off.POSTPONED)
        assertEquals(listOf(AlertKind.OFF), watch.step(listOf(put)).map { it.kind })
        assertTrue("said once", watch.step(listOf(put)).isEmpty())
        watch.step(listOf(game("g1", GameState.LIVE, hs = 0, aws = 0)))
        assertEquals("played later, it ends like any other", listOf(AlertKind.FULL_TIME), watch.step(listOf(game("g1", GameState.POST, hs = 0, aws = 0))).map { it.kind })
    }

    @Test
    fun `a watched game stays watched when postponed and is forgotten when cancelled`() {
        prefs.setWatch("w", true)
        val g = game("w", GameState.PRE, home = "5")
        watch.step(listOf(g))
        assertEquals(listOf(AlertKind.OFF), watch.step(listOf(g.copy(state = GameState.POST, off = Off.POSTPONED))).map { it.kind })
        assertTrue("w" in prefs.watches())
        watch.step(listOf(g.copy(state = GameState.POST, off = Off.CANCELLED)))
        assertTrue("w" !in prefs.watches())
    }

    @Test
    fun `half an hour before the favourite's game, said once even after a restart`() {
        assertTrue(watch.step(listOf(game("g1", GameState.PRE, start = now + 45 * 60_000))).isEmpty())
        now += 20 * 60_000
        assertEquals(listOf(AlertKind.SOON), watch.step(listOf(game("g1", GameState.PRE, start = now + 25 * 60_000))).map { it.kind })
        val again = SportsWatch(prefs, kv, { now }) { null }
        assertTrue(again.step(listOf(game("g1", GameState.PRE, start = now + 20 * 60_000))).isEmpty())
    }

    @Test
    fun `other games, goals only at every event, full time for a watched game, which is then forgotten`() {
        val other = { s: GameState, ev: List<GameEvent> -> game("g2", s, home = "436", hs = 0, aws = ev.size, events = ev) }
        watch.step(listOf(other(GameState.LIVE, emptyList())))
        assertTrue(watch.step(listOf(other(GameState.LIVE, listOf(goalAgainst)))).isEmpty())
        prefs.setWatch("g2", true)
        val ft = watch.step(listOf(other(GameState.POST, listOf(goalAgainst))))
        assertEquals(listOf(AlertKind.FULL_TIME), ft.map { it.kind })
        assertTrue(!ft.single().team && prefs.watches().isEmpty())
        prefs.setNotify(Sport.FOOTBALL, NotifyLevel.EVERY)
        watch.step(listOf(game("g3", GameState.LIVE, home = "436", hs = 0, aws = 0)))
        assertEquals(listOf(AlertKind.GOAL), watch.step(listOf(game("g3", GameState.LIVE, home = "436", hs = 0, aws = 1, events = listOf(goalAgainst)))).map { it.kind })
    }

    @Test
    fun `alerts off or the sport switched off says nothing`() {
        prefs.setNotify(Sport.FOOTBALL, NotifyLevel.OFF)
        watch.step(listOf(game("g1", GameState.LIVE, hs = 0, aws = 0)))
        assertTrue(watch.step(listOf(game("g1", GameState.LIVE, hs = 1, aws = 0, events = listOf(goalFor)))).isEmpty())
        prefs.setNotify(Sport.FOOTBALL, NotifyLevel.DEFAULT)
        prefs.setEnabled(Sport.FOOTBALL, false)
        assertTrue(watch.step(listOf(game("g1", GameState.POST, hs = 1, aws = 0, events = listOf(goalFor)))).isEmpty())
    }

    @Test
    fun `a change in the favourite's rank is a team alert, the first reading only remembers`() {
        table = Standings("tur.1", listOf(StandingRow(2, "432", "Galatasaray", 14, "32", "+10", null)))
        assertTrue(watch.step(emptyList()).isEmpty())
        table = Standings("tur.1", listOf(StandingRow(1, "432", "Galatasaray", 15, "35", "+11", null)))
        val r = watch.step(emptyList()).single()
        assertEquals(AlertKind.RANK, r.kind)
        assertEquals(2 to 1, r.rank)
        assertTrue(watch.step(emptyList()).isEmpty())
    }

    @Test
    fun `lock card shows the favourite's or a watched live game, polling follows the games`() {
        val live = game("g1", GameState.LIVE, hs = 0, aws = 0)
        val otherLive = game("g2", GameState.LIVE, home = "436", hs = 0, aws = 0)
        assertEquals("g1", watch.lockGame(listOf(otherLive, live))?.id)
        assertNull(watch.lockGame(listOf(otherLive)))
        prefs.setWatch("g2", true)
        assertEquals("g2", watch.lockGame(listOf(otherLive))?.id)
        prefs.setLockCard(false)
        assertNull(watch.lockGame(listOf(live)))
        assertEquals(2 * 60_000L, SportsWatch.nextDelay(listOf(live), now))
        assertEquals(10 * 60_000L, SportsWatch.nextDelay(listOf(game("g4", GameState.PRE, start = now + 50 * 60_000)), now))
        assertEquals(30 * 60_000L, SportsWatch.nextDelay(listOf(game("g4", GameState.PRE, start = now + 5 * 3_600_000)), now))
    }
}
