package dev.clavent.sports.ui

import dev.clavent.sports.FavTeam
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.League
import dev.clavent.sports.MemoryKv
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.sports.SportsHub
import dev.clavent.sports.SportsPrefs
import dev.clavent.sports.SportsSource
import dev.clavent.sports.Standings
import dev.clavent.sports.Team
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/** "My teams" crashed: its read ran on the main thread and nothing caught a failed read. */
class TeamBoardTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 25)
    private val now = day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()
    private val team = FavTeam("432", "Galatasaray", "tur.1")

    private class Recording(private val fail: Boolean, private val game: Game) : SportsSource {
        val threads = mutableListOf<String>()

        override suspend fun games(
            league: League,
            from: LocalDate,
            to: LocalDate,
        ): Result<List<Game>> {
            threads += Thread.currentThread().name
            // What Android throws for a host lookup on the main thread: not an IOException, so no source catches it.
            if (fail) throw IllegalStateException("NetworkOnMainThreadException")
            return Result.success(listOf(game))
        }

        override suspend fun standings(league: League) = Result.success(Standings(league.id, emptyList()))

        override suspend fun teams(league: League) = Result.success(emptyList<Team>())
    }

    private fun game() =
        Game("1", "tur.1", Sport.FOOTBALL, now, GameState.PRE, "", Side("432", "Galatasaray", "GAL", null), Side("436", "Fenerbahçe", "FEN", null))

    private fun hub(src: SportsSource): SportsHub {
        val prefs = SportsPrefs(MemoryKv()).apply { setFavorite(Sport.FOOTBALL, team) }
        return SportsHub(src, prefs, { now }, zone)
    }

    @Test
    fun `the team read runs off the calling thread`() {
        val io = Executors.newSingleThreadExecutor { Thread(it, "team-io") }
        try {
            val src = Recording(fail = false, game = game())
            val hub = hub(src)
            val league = requireNotNull(hub.leagueById(team.leagueId))
            val board = runBlocking { teamBoard(hub, team, league, day, io.asCoroutineDispatcher()) }
            assertEquals(listOf("1"), board.games.map { it.id })
            assertTrue("the source was asked", src.threads.isNotEmpty())
            assertTrue("every read ran on the io thread: ${src.threads}", src.threads.all { it.startsWith("team-io") })
        } finally {
            io.shutdown()
        }
    }

    @Test
    fun `a read that throws shows the league as failed instead of crashing`() {
        val src = Recording(fail = true, game = game())
        val hub = hub(src)
        val league = requireNotNull(hub.leagueById(team.leagueId))
        val board = runBlocking { teamBoard(hub, team, league, day) }
        assertTrue(board.games.isEmpty())
        assertEquals(listOf(league.id), board.failed.map { it.id })
    }
}
