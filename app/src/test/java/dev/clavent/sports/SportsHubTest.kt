package dev.clavent.sports

import dev.clavent.apivault.UsageSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0046: the board shows followed leagues of switched-on sports, plus the favourite team's league. */
class SportsHubTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val day = LocalDate.of(2026, 12, 5)
    private var now = day.atTime(15, 0).atZone(zone).toInstant().toEpochMilli()

    private fun game(
        id: String,
        league: String,
        home: String,
        away: String,
        state: GameState = GameState.PRE,
    ) = Game(id, league, Sport.FOOTBALL, now, state, "", Side(home, home, home, null), Side(away, away, away, null))

    private open class Fake(
        val games: Map<String, List<Game>>,
        val broken: Set<String> = emptySet(),
    ) : SportsSource {
        val calls = mutableListOf<String>()

        override suspend fun games(
            league: League,
            from: LocalDate,
            to: LocalDate,
        ): Result<List<Game>> {
            calls += league.id
            return if (league.id in broken) Result.failure(IllegalStateException("HTTP 503")) else Result.success(games[league.id].orEmpty())
        }

        override suspend fun standings(league: League) = Result.success(Standings(league.id, emptyList()))

        override suspend fun teams(league: League) = Result.success(listOf(Team("432", "Galatasaray", "GAL", league.id), Team("436", "Fenerbahçe", "FEN", league.id)))
    }

    private fun hub(
        src: Fake,
        prefs: SportsPrefs = SportsPrefs(MemoryKv()),
    ) = SportsHub(src, prefs, { now }, zone)

    @Test
    fun `the games already read are told without asking a source`() =
        runBlocking {
            val src = Fake(mapOf("tur.1" to listOf(game("1", "tur.1", "432", "9"), game("2", "tur.1", "8", "9"))))
            val prefs = SportsPrefs(MemoryKv()).apply { setFavorite(Sport.FOOTBALL, FavTeam("432", "Galatasaray", "tur.1")) }
            val hub = hub(src, prefs)
            assertTrue("nothing was read yet", hub.known(day).isEmpty())
            assertTrue("and nobody was asked", src.calls.isEmpty())
            hub.board(day)
            val asked = src.calls.size
            assertEquals("the followed team first", listOf("1", "2"), hub.known(day).map { it.id })
            assertEquals(asked, src.calls.size)
            assertTrue("another day is another reading", hub.known(day.plusDays(1)).isEmpty())
        }

    @Test
    fun `followed leagues of switched-on sports, the favourite team's league too, broken ones reported`() =
        runBlocking {
            val src =
                Fake(
                    mapOf("tur.1" to listOf(game("1", "tur.1", "432", "9")), "eng.1" to listOf(game("2", "eng.1", "a", "b")), "ger.1" to listOf(game("3", "ger.1", "x", "y"))),
                    broken = setOf("uefa.champions"),
                )
            val prefs = SportsPrefs(MemoryKv()).apply { setFavorite(Sport.FOOTBALL, FavTeam("x", "Bayern", "ger.1")) }
            val board = hub(src, prefs).board(day)
            assertEquals(listOf("3", "1"), board.games.map { it.id })
            assertEquals(listOf("uefa.champions"), board.failed.map { it.id })
            prefs.setEnabled(Sport.FOOTBALL, false)
            val off = hub(src, prefs).board(day)
            assertTrue(off.games.isEmpty() && off.failed.isEmpty())
        }

    @Test
    fun `a game two sources bring is shown once`() =
        runBlocking {
            val own = League("custom.superlig", Sport.FOOTBALL, Region.INT, "Süper Lig", Source.NONE, "custom.superlig")
            val listed = Leagues.byId("tur.1")!!
            val a = game("1", "tur.1", "Galatasaray", "Göztepe")
            val sameA = game("c1", own.id, "Galatasaray SK", "Goztepe").copy(start = now + 10 * 60_000)
            val otherDay = game("c2", own.id, "Galatasaray", "Göztepe").copy(start = now + 24 * 60 * 60_000L)
            val onlyOwn = game("c3", own.id, "Trabzonspor", "Samsunspor")
            val games = mapOf("tur.1" to listOf(a), own.id to listOf(sameA, otherDay, onlyOwn))

            val both = hub(Fake(games)).gamesOf(listOf(own, listed), day)
            assertEquals(setOf("1", "c2", "c3"), both.games.map { it.id }.toSet())

            // The added source alone, or with the listed one down, keeps its games.
            assertEquals(3, hub(Fake(games)).gamesOf(listOf(own), day).games.size)
            assertEquals(3, hub(Fake(games, broken = setOf("tur.1"))).gamesOf(listOf(own, listed), day).games.size)

            // The followed team is known by the added source's id: that copy stays.
            val prefs = SportsPrefs(MemoryKv()).apply { setFavorite(Sport.FOOTBALL, FavTeam("Galatasaray SK", "Galatasaray", own.id)) }
            assertEquals(setOf("c1", "c2", "c3"), hub(Fake(games), prefs).gamesOf(listOf(own, listed), day).games.map { it.id }.toSet())
        }

    @Test
    fun `two sources that disagree are both heard`() =
        runBlocking {
            val own = League("custom.superlig", Sport.FOOTBALL, Region.INT, "Süper Lig", Source.NONE, "custom.superlig")

            fun played(
                id: String,
                league: String,
                h: Int,
                a: Int,
            ) = game(id, league, "Galatasaray", "Göztepe", GameState.POST).let { it.copy(home = it.home.copy(score = h), away = it.away.copy(score = a)) }

            suspend fun read(theirs: Game) =
                hub(Fake(mapOf("tur.1" to listOf(played("1", "tur.1", 2, 1)), own.id to listOf(theirs)))).let {
                    it.gamesOf(listOf(own, Leagues.byId("tur.1")!!), day).games.single() to SportsFormat(it)
                }
            val (split, format) = read(played("c1", own.id, 2, 2))
            assertEquals("1", split.id)
            assertEquals(2, split.home.score)
            assertEquals(2 to 2, split.otherScore)
            assertTrue(format.line(split), "another says 2–2" in format.line(split))
            assertEquals("the same score needs no word", null, read(played("c1", own.id, 2, 1)).first.otherScore)
            val late = played("c1", own.id, 1, 1).copy(state = GameState.LIVE)
            assertEquals("a source that is behind is not a dispute", null, read(late).first.otherScore)
        }

    @Test
    fun `a day's answer is reused for ten minutes, a live game's for one`() =
        runBlocking {
            val src = Fake(mapOf("tur.1" to listOf(game("1", "tur.1", "a", "b"))))
            val h = hub(src)
            h.board(day)
            h.board(day)
            assertEquals(1, src.calls.count { it == "tur.1" })
            now += 11 * 60_000
            h.board(day)
            assertEquals(2, src.calls.count { it == "tur.1" })
            val live = Fake(mapOf("tur.1" to listOf(game("1", "tur.1", "a", "b", GameState.LIVE))))
            val hl = hub(live)
            hl.board(day)
            now += 61_000
            hl.board(day)
            assertEquals(2, live.calls.count { it == "tur.1" })
        }

    @Test
    fun `refresh forgets the saved answers`() =
        runBlocking {
            val src = Fake(mapOf("tur.1" to listOf(game("1", "tur.1", "a", "b"))))
            val h = hub(src)
            h.board(day)
            h.clear()
            h.board(day)
            assertEquals(2, src.calls.count { it == "tur.1" })
        }

    @Test
    fun `team search looks in switched-on sports only and ignores case and Turkish letters`() =
        runBlocking {
            val h = hub(Fake(emptyMap()))
            assertEquals(listOf("436"), h.searchTeams("fenerbahce").map { it.id }.distinct())
            assertEquals(listOf("432"), h.searchTeams("GALATA").map { it.id }.distinct())
        }

    /** A source whose vault counters the test moves: the hub paces live polls by what is left. */
    private class BudgetedFake(
        games: Map<String, List<Game>>,
        var usage: UsageSnapshot?,
    ) : Fake(games), BudgetedSportsSource {
        override fun usageFor(league: League) = usage
    }

    private fun usage(
        count: Int,
        limit: Int = 20,
    ): UsageSnapshot {
        return UsageSnapshot(dailyCount = count, dailyLimit = limit)
    }

    @Test
    fun `live interval spreads the remaining budget over the rest of the match`() {
        val live = game("1", "tur.1", "a", "b", GameState.LIVE)
        val src = BudgetedFake(mapOf("tur.1" to listOf(live)), usage(count = 8))
        val h = hub(src)
        // 12 left, 2 kept back: 10 usable over the 2.5 h match window -> every 15 minutes.
        assertEquals(900_000L, h.liveIntervalMs(listOf(live), SportsHub.LIVE_TTL))
        src.usage = usage(count = 18)
        assertEquals(null, h.liveIntervalMs(listOf(live), SportsHub.LIVE_TTL))
        src.usage = null
        assertEquals(SportsHub.LIVE_TTL, h.liveIntervalMs(listOf(live), SportsHub.LIVE_TTL))
        assertEquals(SportsHub.LIVE_TTL, hub(Fake(emptyMap())).liveIntervalMs(listOf(live), SportsHub.LIVE_TTL))
    }

    @Test
    fun `spent budget serves the last fetched games and refresh may spend the reserve`() =
        runBlocking {
            val src = BudgetedFake(mapOf("tur.1" to listOf(game("1", "tur.1", "a", "b"))), usage(count = 0))
            val h = hub(src)
            val firstAt = now
            assertEquals(listOf("1"), h.board(day).games.map { it.id })
            src.usage = usage(count = 20)
            now += 11 * 60_000
            val paused = h.board(day)
            assertEquals(listOf("1"), paused.games.map { it.id })
            assertEquals(1, src.calls.count { it == "tur.1" })
            assertTrue(paused.budgetExhausted)
            assertEquals(firstAt, paused.staleAtMs)
            h.clear()
            val refreshed = h.board(day)
            assertEquals(2, src.calls.count { it == "tur.1" })
            assertTrue(!refreshed.budgetExhausted)
            assertEquals(null, refreshed.staleAtMs)
        }

    @Test
    fun `trying again asks only for the leagues that failed`() =
        runBlocking {
            val src = Fake(mapOf("tur.1" to listOf(game("1", "tur.1", "432", "9"))), broken = setOf("eng.1"))
            val hub = hub(src)
            val leagues = listOf("tur.1", "eng.1").map { Leagues.byId(it)!! }
            assertEquals(listOf("eng.1"), hub.gamesOf(leagues, day).failed.map { it.id })
            src.calls.clear()
            hub.gamesOf(leagues, day)
            assertEquals(listOf("eng.1"), src.calls)
        }
}
