package dev.clavent.sports

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

/**
 * BYOK Live Football API parsers: small hand-made fixtures shaped like the provider docs (2026-12-15).
 * Logos in the payload are ignored on purpose; no real key and no network anywhere here.
 */
class LiveFootballParseTest {
    private val superLig = Leagues.byId("tur.1")!!
    private val premier = Leagues.byId("eng.1")!!

    @Test
    fun `matches map live, finished and coming games into the catalog leagues`() {
        val games = LiveFootballParse.matches(MATCHES)
        assertEquals(3, games.size)
        val live = games.first { it.id == "m-live" }
        assertEquals("tur.1", live.leagueId)
        assertEquals(Sport.FOOTBALL, live.sport)
        assertEquals(GameState.LIVE, live.state)
        assertEquals("73'", live.clock)
        assertEquals(OffsetDateTime.parse("2026-12-05T19:00:00Z").toInstant().toEpochMilli(), live.start)
        assertEquals(Side("lfa-galatasaray", "Galatasaray", "", 2), live.home)
        assertEquals(Side("lfa-fenerbahce", "Fenerbahçe", "", 1), live.away)
        val done = games.first { it.id == "m-done" }
        assertEquals(GameState.POST, done.state)
        assertEquals("FT", done.clock)
        assertEquals(1, done.home.score)
        val next = games.first { it.id == "m-next" }
        assertEquals("eng.1", next.leagueId)
        assertEquals(GameState.PRE, next.state)
        assertEquals("", next.clock)
        assertEquals(null, next.home.score)
        assertEquals(null, next.away.score)
    }

    @Test
    fun `matches without a catalog league, or broken, give nothing`() {
        assertTrue(LiveFootballParse.matches(SMALL).isEmpty())
        assertTrue(LiveFootballParse.matches("{}").isEmpty())
        assertTrue(LiveFootballParse.matches("not json").isEmpty())
        assertTrue(LiveFootballParse.standings("{}", superLig).rows.isEmpty())
        assertTrue(LiveFootballParse.leagues("nope").isEmpty())
    }

    @Test
    fun `standings keep rank, played, points, difference and the zone note`() {
        val rows = LiveFootballParse.standings(STANDINGS, superLig).rows
        assertEquals(2, rows.size)
        assertEquals(StandingRow(1, "lfa-galatasaray", "Galatasaray", 14, "35", "+14", "Champions League"), rows[0])
        assertEquals(StandingRow(2, "lfa-fenerbahce", "Fenerbahçe", 14, "32", "-3", null), rows[1])
        val grouped = LiveFootballParse.standings(GROUPED, Leagues.byId("uefa.champions")!!).rows
        assertEquals(listOf("League phase", "Playoff"), grouped.map { it.group })
    }

    @Test
    fun `leagues flatten the grouped coverage list`() {
        val leagues = LiveFootballParse.leagues(LEAGUES)
        assertEquals(
            listOf(
                ProviderLeague("lfa-super-lig", "Trendyol Süper Lig"),
                ProviderLeague("lfa-premier-league", "Premier League"),
            ),
            leagues,
        )
    }

    @Test
    fun `the league map matches provider names by alias, exactly before loosely`() {
        val providers = LiveFootballParse.leagues(LEAGUES)
        val europa = Leagues.byId("uefa.europa")!!
        assertEquals("lfa-super-lig", LiveFootballLeagueMap.providerId(superLig, providers))
        assertEquals("lfa-premier-league", LiveFootballLeagueMap.providerId(premier, providers))
        assertTrue(LiveFootballLeagueMap.matchesLeague(superLig, "Süper Lig"))
        assertTrue(LiveFootballLeagueMap.matchesLeague(europa, "UEFA Europa League"))
        assertEquals(null, LiveFootballLeagueMap.providerId(europa, providers))
        val secondTier = listOf(ProviderLeague("x", "2. Bundesliga"))
        assertEquals(null, LiveFootballLeagueMap.providerId(Leagues.byId("ger.1")!!, secondTier))
    }

    @Test
    fun `summary joins details stats and events with the lineups`() {
        val s = LiveFootballParse.summary(DETAILS, LINEUPS)
        assertEquals(listOf(StatLine("Possession", "49%", "51%"), StatLine("Total Shots", "18", "4")), s.stats)
        assertEquals(listOf("23' goal Haaland (Manchester City)", "65' yellow_card Rice (Arsenal)"), s.events)
        assertEquals(2, s.lineups.size)
        assertEquals("Manchester City", s.lineups[0].team)
        assertEquals("433", s.lineups[0].formation)
        assertEquals(listOf("31 Ederson (Goalkeeper)", "9 Haaland (Forward)"), s.lineups[0].starters)
        assertEquals(listOf("20 Bernardo Silva (Midfielder)"), s.lineups[0].cameOn)
        assertEquals("Arsenal", s.lineups[1].team)
        val without = LiveFootballParse.summary(DETAILS, null)
        assertTrue(without.stats.isNotEmpty())
        assertTrue(without.lineups.isEmpty())
        assertEquals(MatchSummary(), LiveFootballParse.summary("{}", null))
    }

    private companion object {
        const val MATCHES =
            """{"success":true,"credits_remaining":4999,"data":{"date":"2026-12-05","language":"en","timezone":"UTC","matches":[
            {"id":"m-live","league":{"id":"lfa-super-lig","name":"Trendyol Süper Lig","country":"Turkey"},"kickoff":"19:00",
             "status":{"status":"live","display":"73'","is_live":true,"state":"inPlay"},
             "home":{"id":"lfa-galatasaray","name":"Galatasaray","logo":"https://example.invalid/g.png","score":"2"},
             "away":{"id":"lfa-fenerbahce","name":"Fenerbahçe","logo":"https://example.invalid/f.png","score":"1"}},
            {"id":"m-done","league":{"id":"lfa-super-lig","name":"Trendyol Süper Lig"},"kickoff":"16:00",
             "status":{"status":"finished","display":"FT","is_live":false,"state":"postGame"},
             "home":{"id":"lfa-trabzonspor","name":"Trabzonspor","score":"1"},
             "away":{"id":"lfa-samsunspor","name":"Samsunspor","score":"0"}},
            {"id":"m-next","league":{"id":"lfa-premier-league","name":"Premier League"},"kickoff":"21:00",
             "status":{"status":"scheduled","display":"","is_live":false,"state":"preGame"},
             "home":{"id":"lfa-arsenal","name":"Arsenal","score":null},
             "away":{"id":"lfa-chelsea","name":"Chelsea","score":null}},
            {"id":"m-other","league":{"id":"lfa-unknown","name":"Mystery League"},"kickoff":"20:00",
             "status":{"status":"scheduled","display":"","is_live":false,"state":"preGame"},
             "home":{"id":"x","name":"X","score":null},"away":{"id":"y","name":"Y","score":null}}]}}"""
        const val SMALL =
            """{"success":true,"data":{"date":"2026-12-05","matches":[
            {"id":"m1","league":{"id":"zz","name":"Nowhere League"},"kickoff":"18:00",
             "status":{"status":"scheduled","display":"","is_live":false,"state":"preGame"},
             "home":{"id":"x","name":"X","score":null},"away":{"id":"y","name":"Y","score":null}}]}}"""
        const val STANDINGS =
            """{"success":true,"data":{"league_id":"lfa-super-lig","standings":[{"title":"Trendyol Süper Lig","table":[
            {"rank":1,"team":{"id":"lfa-galatasaray","name":"Galatasaray","logo":"https://example.invalid/g.png"},
             "played":14,"points":35,"goal_diff":14,"zone":{"name":"Champions League"}},
            {"rank":2,"team":{"id":"lfa-fenerbahce","name":"Fenerbahçe"},"played":14,"points":32,"goal_diff":-3}]}]}}"""
        const val GROUPED =
            """{"success":true,"data":{"league_id":"lfa-champions","standings":[
            {"title":"League phase","table":[
            {"rank":1,"team":{"id":"a","name":"A"},"played":5,"points":13,"goal_diff":9}]},
            {"title":"Playoff","table":[
            {"rank":1,"team":{"id":"b","name":"B"},"played":5,"points":10,"goal_diff":4}]}]}}"""
        const val LEAGUES =
            """{"success":true,"data":{"data":[
            {"country":"Turkey","leagues":[{"id":"lfa-super-lig","name":"Trendyol Süper Lig","logo":"https://example.invalid/l.png"}]},
            {"country":"England","leagues":[{"id":"lfa-premier-league","name":"Premier League"}]}]}}"""
        const val DETAILS =
            """{"success":true,"data":{"match_id":"m-live",
            "header":{"home":{"name":"Manchester City","id":"lfa-man-city","score":"2"},
                      "away":{"name":"Arsenal","id":"lfa-arsenal","score":"1"}},
            "events":[
            {"time":"23","type":"goal","side":"home","detail":{"player":{"name":"Haaland","id":"p1"},"score":"1-0"}},
            {"time":"65","type":"yellow_card","side":"away","detail":{"player":{"name":"Rice","id":"p2"}}}],
            "stats":[{"type":"possession","label":"Possession","home":"49","away":"51"},
                     {"type":"shots","label":"Total Shots","home":"18","away":"4"}]}}"""
        const val LINEUPS =
            """{"success":true,"data":{"home":{
            "starting":[{"id":"p1","name":"Ederson","number":"31","position":"Goalkeeper"},
                        {"id":"p2","name":"Haaland","number":"9","position":"Forward"}],
            "subs":[{"id":"p3","name":"Bernardo Silva","number":"20","position":"Midfielder"}]},
            "away":{"starting":[{"id":"p4","name":"Raya","number":"1","position":"Goalkeeper"}],"subs":[]},
            "formation":{"home":433,"away":442}}}"""
    }
}
