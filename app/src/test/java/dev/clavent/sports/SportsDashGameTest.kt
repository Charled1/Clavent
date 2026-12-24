package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Gece tasarımı B: the status notification shows the favourite's live game, else its next game today (countdown). */
class SportsDashGameTest {
    private val now = 1_800_000_000_000L
    private val kv = MemoryKv()
    private val prefs = SportsPrefs(kv).apply { setFavorite(Sport.FOOTBALL, FavTeam("432", "Galatasaray", "tur.1")) }
    private val watch = SportsWatch(prefs, kv, { now }) { null }

    private fun game(
        id: String,
        state: GameState,
        home: String = "432",
        start: Long = now,
    ) = Game(id, "tur.1", Sport.FOOTBALL, start, state, "", Side(home, "H$home", "H", null), Side("997", "Trabzonspor", "TRA", null))

    @Test fun `a live favourite game comes first`() {
        val live = game("live", GameState.LIVE)
        val later = game("later", GameState.PRE, start = now + 3_600_000)
        assertEquals("live", watch.dashGame(listOf(later, live))?.id)
    }

    @Test fun `without a live one, the favourite's soonest coming game`() {
        val a = game("a", GameState.PRE, start = now + 7_200_000)
        val b = game("b", GameState.PRE, start = now + 3_600_000)
        val other = game("o", GameState.PRE, home = "436", start = now + 60_000)
        assertEquals("b", watch.dashGame(listOf(a, other, b))?.id)
    }

    @Test fun `a finished or someone else's game shows nothing, even with the lock card off`() {
        prefs.setLockCard(false)
        assertNull(watch.dashGame(listOf(game("done", GameState.POST), game("o", GameState.LIVE, home = "436"))))
        assertEquals("l", watch.dashGame(listOf(game("l", GameState.LIVE)))?.id)
    }
}
