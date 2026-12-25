package dev.clavent.sports.ui

import dev.clavent.sports.EventKind
import dev.clavent.sports.Game
import dev.clavent.sports.GameEvent
import dev.clavent.sports.GameState
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import org.junit.Assert.assertEquals
import org.junit.Test

/** The sentence a day of games comes to, and who scored. */
class DayTalkTest {
    private fun game(
        id: String,
        state: GameState,
        home: Side = Side("x$id", "Ada", "AD", null),
        away: Side = Side("y$id", "Sahil", "SH", null),
        start: Long = 0,
        clock: String = "",
        events: List<GameEvent> = emptyList(),
    ) = Game(id, "tur.1", Sport.FOOTBALL, start, state, clock, home, away, events = events)

    private fun mine(score: Int?) = Side("me", "Kuzey", "KZ", score)

    private fun other(score: Int?) = Side("o", "Boğaz", "BG", score)

    private fun talk(vararg games: Game) = dayTalk(games.toList()) { g -> listOf(g.home, g.away).firstOrNull { it.teamId == "me" } }

    @Test
    fun `the team's running game is said first, from its own side`() {
        val live = game("1", GameState.LIVE, home = other(1), away = mine(2))
        val later = game("2", GameState.PRE, home = mine(null), start = 5)
        assertEquals(DayTalk.Score("Kuzey", 2, 1, over = false), talk(later, live))
    }

    @Test
    fun `the game it will play comes before the one it played`() {
        val done = game("1", GameState.POST, home = mine(0), away = other(1))
        assertEquals(DayTalk.Plays("Kuzey", 9), talk(done, game("2", GameState.PRE, home = mine(null), start = 9)))
        assertEquals(DayTalk.Score("Kuzey", 0, 1, over = true), talk(done))
    }

    @Test
    fun `without the team the games are counted, the running ones first`() {
        assertEquals(DayTalk.Live(1), talk(game("1", GameState.LIVE), game("2", GameState.PRE)))
        assertEquals(DayTalk.Some(2), talk(game("1", GameState.POST), game("2", GameState.PRE)))
        assertEquals(DayTalk.None, talk())
    }

    @Test
    fun `a game decided on penalties is not called a draw`() {
        assertEquals(DayTalk.Some(1), talk(game("1", GameState.POST, home = mine(1), away = other(1), clock = "FT-Pens")))
        assertEquals(DayTalk.Score("Kuzey", 1, 1, over = true), talk(game("1", GameState.POST, home = mine(1), away = other(1), clock = "FT")))
    }

    @Test
    fun `a live game whose score is not known is not given one`() {
        assertEquals(DayTalk.Live(1), talk(game("1", GameState.LIVE, home = mine(null), away = other(null))))
    }

    @Test
    fun `a player's goals stand together and cards are not goals`() {
        val g =
            game(
                "1",
                GameState.LIVE,
                home = mine(3),
                away = other(1),
                events =
                    listOf(
                        GameEvent(EventKind.GOAL, "12′", "me", "S. Demir"),
                        GameEvent(EventKind.GOAL, "41′", "o", "A. Deniz"),
                        GameEvent(EventKind.RED_CARD, "45′", "o", "E. Ak"),
                        GameEvent(EventKind.GOAL, "58′", "me", "S. Demir"),
                        GameEvent(EventKind.GOAL, "70′", "me", null),
                    ),
            )
        assertEquals(listOf("S. Demir 12′, 58′", "70′"), scorers(g, g.home))
        assertEquals(listOf("A. Deniz 41′"), scorers(g, g.away))
    }

    @Test
    fun `form counts wins draws and losses`() {
        assertEquals(Triple(2, 1, 1), form(listOf(2 to 0, 1 to 1, 0 to 3, 4 to 1)))
    }

    @Test
    fun `side circle prefers the source abbreviation`() {
        assertEquals("GS", sideAbbr(Side("h", "Galatasaray", "GS", null)))
        assertEquals("G", sideAbbr(Side("h", "Galatasaray", "", null)))
    }
}
