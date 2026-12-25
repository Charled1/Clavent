package dev.clavent.sports

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

class PersonalSportsTest {
    private val league = Leagues.byId("tur.1")!!
    private val date = LocalDate.of(2025, 5, 18)
    private val prefs = SportsPrefs(MemoryKv(), personal = true)

    @Test
    fun publicBuildHasNoPersonalSourceEvenWithRestoredSettings() {
        val store = MemoryKv()
        val personal = SportsPrefs(store, personal = true)
        assertEquals("tur.1", personal.espnCode(league))
        assertTrue(personal.setFeed(league, "espn", "eng.1", 3))
        assertEquals("eng.1", personal.espnCode(league))
        assertEquals(null, SportsPrefs(store).espnCode(league))
        assertFalse(personal.setFeed(league, "espn", "../anything?q=1", 1))
        assertTrue(personal.undoFeed())
        assertEquals("tur.1", personal.espnCode(league))
        assertEquals(2, personal.refreshMinutes())
    }

    @Test
    fun scoreboardReadsRangeAndEventsWithoutPaidFallback() =
        runBlocking {
            val calls = mutableListOf<String>()
            val source =
                EspnSource(prefs) { url ->
                    calls += url
                    Result.success(BOARD)
                }
            val g = source.games(league, date, date.plusDays(3)).getOrThrow().single()
            assertEquals("https://site.api.espn.com/apis/site/v2/sports/soccer/tur.1/scoreboard?dates=20250518-20250521&limit=200", calls.single())
            assertEquals(1, g.home.score)
            assertEquals("Ada", g.events.first().player)
            assertEquals(EventKind.RED_CARD, g.events.last().kind)
            assertTrue(source.summary(league, "1&x").isFailure)
            assertEquals(1, calls.size)
        }

    @Test
    fun malformedResponseKeepsLastKnownTimeButAnEmptyDayIsValid() =
        runBlocking {
            var now = 1000L
            var response = BOARD
            val source = EspnSource(prefs) { Result.success(response) }
            val hub = SportsHub(source, prefs, { now }, keyPresent = { false })
            val first = hub.gamesOf(listOf(league), date)
            assertEquals(1, first.games.size)
            now += SportsHub.TTL
            response = BOARD.replace("\"score\":\"1\"", "\"missing\":\"1\"")
            val stale = hub.gamesOf(listOf(league), date)
            assertEquals(first.games, stale.games)
            assertEquals(1000L, stale.staleAtMs)
            assertTrue(prefs.failedFeeds().contains(league.id))
            response = """{"events":[]}"""
            assertTrue(hub.gamesOf(listOf(league), date).games.isEmpty())
            assertTrue(prefs.failedFeeds().isEmpty())
        }

    @Test
    fun scoreChangesAndLateEventsDoNotDoubleNotify() {
        prefs.setFavorite(Sport.FOOTBALL, FavTeam("5", "A", league.id))
        val watch = SportsWatch(prefs, MemoryKv()) { null }
        val goal = EspnParse.scoreboard(BOARD, league).single()
        val before = goal.copy(home = goal.home.copy(score = 0), events = emptyList())
        assertTrue(watch.step(listOf(before)).isEmpty())
        val first = watch.step(listOf(goal.copy(events = emptyList()))).single()
        assertEquals(AlertKind.GOAL_FOR, first.kind)
        val later = watch.step(listOf(goal))
        assertEquals(listOf(AlertKind.GOAL_FOR, AlertKind.RED_CARD), later.map { it.kind })
        assertTrue(later.first().updateOnly)
        assertEquals(first.key, later.first().key)
        assertEquals("Ada", later.first().event?.player)
        assertTrue(watch.step(listOf(goal)).isEmpty())
        assertTrue(watch.step(listOf(before)).isEmpty())
    }

    @Test
    fun additionalTeamsSurviveRestartAndCanBeRemovedSeparately() {
        val store = MemoryKv()
        val p = SportsPrefs(store)
        val a = FavTeam("5", "A", "tur.1")
        val b = FavTeam("8", "B", "tur.1")
        p.setFavorite(Sport.FOOTBALL, a)
        p.followTeam(Sport.FOOTBALL, b, true)
        assertEquals(listOf(a, b), SportsPrefs(store).teams(Sport.FOOTBALL))
        p.followTeam(Sport.FOOTBALL, a, false)
        assertEquals(b, p.favorite(Sport.FOOTBALL))
    }

    @Test
    fun watchOnlyRedCard() {
        val watch = SportsWatch(prefs, MemoryKv()) { null }
        val game = EspnParse.scoreboard(BOARD, league).single()
        prefs.watchMoments(game.id, setOf(Moment.RED), game.leagueId)
        watch.step(listOf(game.copy(home = game.home.copy(score = 0), events = emptyList())))
        assertEquals(listOf(AlertKind.RED_CARD), watch.step(listOf(game)).map { it.kind })
        assertTrue(watch.step(listOf(game.copy(state = GameState.POST))).isEmpty())
        assertTrue(prefs.watches().isEmpty())
    }

    @Test
    fun teamSeasonUsesOneScheduleRequestAndNestedScore() =
        runBlocking {
            var calls = 0
            val source =
                EspnSource(prefs) {
                    calls++
                    assertTrue(it.endsWith("/teams/5/schedule"))
                    Result.success(
                        """{"events":[{"id":"7","date":"2025-05-18T16:00Z","competitions":[
                {"status":{"type":{"state":"post"}},"competitors":[
                    {"homeAway":"home","score":{"displayValue":"2"},"team":{"displayName":"A","id":"5"}},
                    {"homeAway":"away","score":{"displayValue":"0"},"team":{"displayName":"B","id":"8"}}]}]}]}""",
                    )
                }
            assertEquals(2, source.season(league, "5").getOrThrow().single().home.score)
            assertEquals(1, calls)
        }

    @Test
    fun whatIfUsesOnlyTheSameGroupAndNeverInventsATieBreaker() {
        fun row(
            rank: Int,
            points: String,
            group: String = "a",
        ) = StandingRow(rank, "$group$rank", "Club $rank", 12, points, "", null, group)
        val table = Standings(league.id, listOf(row(1, "24"), row(2, "21"), row(3, "20"), row(1, "44", "b")))
        assertEquals(null, table.project("a2", null, 1))
        val rules = LeagueRules(3, 1, 0)
        assertEquals("1–2", table.project("a2", rules, 1)?.rank)
        assertEquals("2", table.project("a2", rules, 2)?.rank)
        assertEquals("21", table.rows[1].points)
    }

    @Test
    fun trimmedTurkishScoreboard() {
        val fixture = checkNotNull(javaClass.getResource("/scoreboard-tur-714216.json")).readText()
        val game = EspnParse.scoreboard(fixture, league).single()
        assertEquals("714216", game.id)
        assertEquals(GameState.POST, game.state)
        assertEquals(1 to 1, game.home.score to game.away.score)
        assertEquals(listOf("H. Ui-Jo", "R. Silva"), game.events.map { it.player })
    }

    @Test
    fun aSingleStandingsGroupHasRowsAndNoHeading() {
        val table =
            EspnParse.standings(
                """{"children":[{"name":"League","standings":{"entries":[
                {"team":{"id":"a","displayName":"Ada"},"stats":[{"name":"rank","displayValue":"1"},
                {"name":"gamesPlayed","displayValue":"12"},{"name":"points","displayValue":"27"},
                {"name":"pointDifferential","displayValue":"+5"}]}]}}]}""",
                league,
            )
        assertEquals(StandingRow(1, "a", "Ada", 12, "27", "+5", null, null), table.rows.single())
    }

    @Test
    fun malformedPeriodDoesNotTurnIntoZero() {
        val nba = Leagues.byId("nba")!!
        val response = BOARD.replace("\"score\":", "\"linescores\":[{\"value\":null}],\"score\":")
        val game = EspnParse.scoreboard(response, nba).single()
        assertTrue(game.periods.isEmpty())
        assertTrue(game.events.isEmpty())
    }

    @Test
    fun onlyHoursOfFailuresAreReportedAndOnceADayForAllLeagues() =
        runBlocking {
            var now = 1_000_000_000L
            val hour = 3_600_000L
            val notices = mutableListOf<String>()
            val p = SportsPrefs(MemoryKv(), personal = true, clock = { now }) { l, failed -> if (failed) notices += l.id }
            var response = "{}"
            val hub = SportsHub(EspnSource(p) { Result.success(response) }, p, { now })
            val other = Leagues.byId("eng.1")!!
            repeat(5) { assertEquals(listOf(league), hub.gamesOf(listOf(league), date).failed) }
            assertTrue("a short outage is no news", notices.isEmpty())
            now += 3 * hour
            hub.gamesOf(listOf(league, other), date)
            repeat(4) {
                now += hour
                hub.gamesOf(listOf(league, other), date)
            }
            assertEquals(1, notices.size)
            response = BOARD
            hub.gamesOf(listOf(league), date)
            assertFalse(league.id in p.failedFeeds())
        }

    @Test
    fun oneUnreadableGameDoesNotHideTheOthers() {
        val event = BOARD.substringAfter('[').substringBeforeLast(']')
        val broken = event.replace("\"score\":\"1\"", "\"missing\":\"1\"").replace("\"id\":\"7\"", "\"id\":\"9\"")
        assertEquals(listOf("7"), EspnParse.scoreboard("{\"events\":[$event,$broken]}", league).map { it.id })
        assertTrue(runCatching { EspnParse.scoreboard("{\"events\":[$event,$broken,$broken]}", league) }.isFailure)
    }

    @Test
    fun aTeamSavedFromAnotherSourceIsFoundByItsName() =
        runBlocking {
            val p = SportsPrefs(MemoryKv(), personal = true)
            // "8" is another club here: the name decides, not the old number.
            p.setFavorite(Sport.FOOTBALL, FavTeam("8", "A SK", league.id))
            p.followTeam(Sport.FOOTBALL, FavTeam("77", "Başka", league.id), true)
            val hub = SportsHub(EspnSource(p) { Result.success(BOARD) }, p)
            val game = hub.gamesOf(listOf(league), date).games.single()
            assertEquals(listOf("5", "77"), p.teams(Sport.FOOTBALL).map { it.id })
            assertTrue(hub.isFavorite(game))
            assertEquals("galatasaray", SportsPrefs.clubKey("Galatasaray SK"))
            assertEquals(SportsPrefs.clubKey("Beşiktaş"), SportsPrefs.clubKey("Besiktas JK"))
        }

    @Test
    fun onlyTheLeagueThatStoppedAnsweringIsOld() =
        runBlocking {
            var now = 1000L
            var down = false
            val hub = SportsHub(EspnSource(prefs) { url -> if (down && "eng.1" in url) Result.failure(IOException()) else Result.success(BOARD) }, prefs, { now })
            val both = listOf(league, Leagues.byId("eng.1")!!)
            assertTrue(hub.gamesOf(both, date).stale.isEmpty())
            now += SportsHub.TTL
            down = true
            assertEquals(setOf("eng.1"), hub.gamesOf(both, date).stale)
        }

    @Test
    fun theLineUpFollowsPositionsNotTheSourcesNumbers() {
        fun lineup(
            formation: String,
            vararg players: String,
        ) = EspnParse.summary(
            players.withIndex().joinToString(",", "{\"rosters\":[{\"homeAway\":\"home\",\"formation\":\"$formation\",\"team\":{\"displayName\":\"A\"},\"roster\":[", "]}]}") { (i, p) ->
                "{\"starter\":true,\"jersey\":\"${i + 1}\",\"formationPlace\":\"${p.substringBefore(
                    ':',
                )}\",\"position\":{\"abbreviation\":\"${p.substringAfter(':')}\"},\"athlete\":{\"displayName\":\"P\"}}"
            },
        ).lineups.single()

        fun places(l: Lineup) = l.starters.map { it.substringAfter('(').substringBefore(')') }
        // Two real shapes from the source.
        val besiktas = lineup("4-2-3-1", "1:G", "6:CD-L", "5:CD-R", "3:LB", "2:RB", "10:AM", "4:LM", "8:RM", "9:F", "11:AM-L", "7:AM-R")
        assertTrue(besiktas.ordered)
        assertEquals(listOf("G", "LB", "CD-L", "CD-R", "RB", "LM", "RM", "AM-L", "AM", "AM-R", "F"), places(besiktas))
        val alanya = lineup("3-4-2-1", "1:G", "5:CD", "4:CD-L", "6:CD-R", "8:CM-L", "7:CM-R", "3:LM", "2:RM", "9:F", "11:CF-L", "10:CF-R")
        assertEquals(listOf("G", "CD-L", "CD", "CD-R", "LM", "CM-L", "CM-R", "RM", "CF-L", "CF-R", "F"), places(alanya))
        // Four midfielders for two lines: nobody can say who stands where, so it stays a list.
        assertFalse(lineup("4-2-2-2", "1:G", "2:LB", "3:CD-L", "4:CD-R", "5:RB", "6:CM-L", "7:CM-R", "8:LM", "9:RM", "10:F", "11:F").ordered)
        assertFalse(lineup("4-4-2", "1:G", "2:SUB").ordered)
    }

    private companion object {
        const val BOARD = """{"events":[{"id":"7","date":"2025-05-18T16:00Z","status":{"type":{"state":"in"}},
            "competitions":[{"competitors":[{"homeAway":"home","score":"1","team":{"displayName":"A","id":"5"}},
            {"homeAway":"away","score":"0","team":{"displayName":"B","id":"8"}}],
            "details":[{"scoringPlay":true,"team":{"id":"5"},"athletesInvolved":[{"shortName":"Ada"}]},
            {"redCard":true,"team":{"id":"8"}}]}]}]}"""
    }
}
