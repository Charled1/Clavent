package dev.clavent.sports.ui

import dev.clavent.sports.Board
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Leagues
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.StandingRow
import dev.clavent.sports.Standings
import dev.clavent.ui.theme.UiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** P0-12: sports reads distinguish loading, no games, games and nothing readable at all. */
class SportsStatesTest {
    private val league = Leagues.ALL.first()
    private val game =
        Game(
            id = "g1",
            leagueId = league.id,
            sport = Sport.FOOTBALL,
            start = 0L,
            state = GameState.PRE,
            clock = "",
            home = Side("h", "Home", "HOM", null),
            away = Side("a", "Away", "AWY", null),
        )

    @Test
    fun `games are content`() {
        assertEquals(UiState.Content(listOf(game)), boardState(Board(listOf(game), emptyList()), listOf(game)))
    }

    @Test
    fun `no games and nothing failed is empty`() {
        assertEquals(UiState.Empty, boardState(Board(emptyList(), emptyList()), emptyList()))
    }

    @Test
    fun `no games because every league failed is an error`() {
        val state = boardState(Board(emptyList(), listOf(league)), emptyList())
        assertTrue(state is UiState.Error)
    }

    @Test
    fun `a sport filter with no match is empty even when other sports have games`() {
        assertEquals(UiState.Empty, boardState(Board(listOf(game), listOf(league)), emptyList()))
    }

    @Test
    fun `a table that has not loaded is loading`() {
        assertEquals(UiState.Loading, tableState(null))
    }

    @Test
    fun `a failed table is an error carrying the cause`() {
        val boom = IllegalStateException("source down")
        val state = tableState(Result.failure(boom))
        assertTrue(state is UiState.Error)
        assertSame(boom, (state as UiState.Error).cause)
    }

    @Test
    fun `a table without rows is empty`() {
        assertEquals(UiState.Empty, tableState(Result.success(Standings(league.id, emptyList()))))
    }

    @Test
    fun `a table with rows is content`() {
        val row = StandingRow(rank = 1, teamId = "h", name = "Home", played = 2, points = "6", diff = "+3", note = null)
        val standings = Standings(league.id, listOf(row))
        assertEquals(UiState.Content(standings), tableState(Result.success(standings)))
    }
}
