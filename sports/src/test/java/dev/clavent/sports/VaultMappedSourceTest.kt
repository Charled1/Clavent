package dev.clavent.sports

import dev.clavent.apivault.ApiErrorKind
import dev.clavent.apivault.ApiException
import dev.clavent.apivault.ApiExecutor
import dev.clavent.apivault.ApiResponse
import dev.clavent.apivault.ApiVault
import dev.clavent.apivault.ServiceDefinition
import dev.clavent.apivault.UsageSnapshot
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0076: a vault-mapped source parses provider JSON through the agent's field map, never inventing data. */
class VaultMappedSourceTest {
    private val day: LocalDate = LocalDate.of(2026, 12, 5)
    private val nba = Leagues.byId("nba")!!
    private val mapping = SportsSourceMappings.parse(SportsSourceMappingTest.GAMES_MAPPING).getOrThrow()

    private class FakeExecutor(
        val bodies: Map<String, String> = emptyMap(),
        val failures: Map<String, Throwable> = emptyMap(),
    ) : ApiExecutor {
        data class Call(
            val serviceId: String,
            val endpoint: String,
            val params: Map<String, String>,
        )

        val calls = mutableListOf<Call>()

        override suspend fun call(
            serviceId: String,
            endpoint: String,
            params: Map<String, String>,
        ): Result<ApiResponse> {
            calls += Call(serviceId, endpoint, params)
            val failure = failures[endpoint]
            val body = bodies[endpoint]
            return when {
                failure != null -> Result.failure(failure)
                body == null -> Result.failure(ApiException(ApiErrorKind.FAILED, "no fixture"))
                else -> Result.success(ApiResponse(200, body, null, null))
            }
        }
    }

    private object FakeVault : ApiVault {
        override fun services(): List<ServiceDefinition> = emptyList()

        override fun service(id: String): ServiceDefinition? = null

        override fun keyPresent(id: String): Boolean = false

        override fun creditsRemaining(id: String): Int? = null

        override fun usage(id: String): UsageSnapshot = UsageSnapshot()
    }

    private fun source(
        exec: FakeExecutor,
        onFetch: (String, Int) -> Unit = { _, _ -> },
        map: SportsSourceMapping = mapping,
        now: Long = 0L,
    ) = VaultMappedSource(map, exec, onFetch, { now }, ZoneId.of("UTC"))

    @Test fun liveGamesExpireBeforeTheDayCache() =
        runBlocking {
            var now = 0L
            val exec = FakeExecutor(mapOf("scoreboard" to GAMES))
            val source = VaultMappedSource(mapping, exec, { _, _ -> }, { now }, ZoneId.of("UTC"))
            source.games(nba, day).getOrThrow()
            now = 60_000L
            source.games(nba, day).getOrThrow()
            assertEquals(2, exec.calls.size)
        }

    @Test fun gamesParseNestedCompetitorsWithTemplatedDate() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            val s = source(exec)
            val games = s.games(nba, day).getOrThrow()
            assertEquals(listOf("g1", "g2"), games.map { it.id })
            val live = games.first()
            assertEquals(GameState.LIVE, live.state)
            assertEquals("Alpha", live.home.name)
            assertEquals("ALP", live.home.abbr)
            assertEquals(78, live.home.score)
            assertEquals(71, live.away.score)
            assertEquals(3, live.period)
            assertEquals("4:12", live.clock)
            assertEquals(Instant.parse("2026-12-05T19:00:00Z").toEpochMilli(), live.start)
            val pre = games.last()
            assertEquals(GameState.PRE, pre.state)
            assertEquals(null, pre.home.score)
            assertEquals(mapOf("date" to "20261205", "lang" to "en"), exec.calls.single().params)
            assertEquals("example-hoops", exec.calls.single().serviceId)
        }

    @Test fun gamesAreCachedPerDayLikeLiveFootball() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            val s = source(exec)
            s.games(nba, day).getOrThrow()
            s.games(nba, day).getOrThrow()
            assertEquals(1, exec.calls.size)
        }

    @Test fun hyphenDateTemplateIsRendered() =
        runBlocking {
            val hyphenJson = SportsSourceMappingTest.mappingJson(dateTemplate = "{date:yyyy-MM-dd}")
            val hyphen = SportsSourceMappings.parse(hyphenJson).getOrThrow()
            val exec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            source(exec, map = hyphen).games(nba, day).getOrThrow()
            assertEquals("2026-12-05", exec.calls.single().params.getValue("date"))
        }

    @Test fun standingsGroupsBecomeGroupedRows() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("standings" to STANDINGS))
            val rows = source(exec).standings(nba).getOrThrow().rows
            assertEquals(listOf("East", "West"), rows.map { it.group })
            assertEquals(listOf("Alpha", "Gamma"), rows.map { it.name })
            assertEquals("8-2", rows.first().points)
            assertEquals("+12", rows.first().diff)
        }

    @Test fun teamsAndSummaryParseThroughTheirBindings() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("teams" to TEAMS, "summary" to SUMMARY))
            val s = source(exec)
            assertEquals(listOf("Alpha"), s.teams(nba).getOrThrow().map { it.name })
            val summary = s.summary(nba, "g1").getOrThrow()
            assertEquals("FG%", summary!!.stats.single().label)
            assertEquals("48", summary.stats.single().home)
            assertTrue(exec.calls.any { it.endpoint == "summary" && it.params == mapOf("event" to "g1") })
        }

    @Test fun executorFailureIsAClearErrorAndRecordsTheFetch() =
        runBlocking {
            val fetched = mutableListOf<Pair<String, Int>>()
            val failure = ApiException(ApiErrorKind.UNAVAILABLE, "provider says SENTINEL")
            val exec = FakeExecutor(failures = mapOf("scoreboard" to failure))
            val result = source(exec, onFetch = { status, count -> fetched += status to count }).games(nba, day)
            assertTrue(result.isFailure)
            val message = result.exceptionOrNull()!!.message.orEmpty()
            assertTrue(message, message.contains("example-hoops"))
            assertFalse(message.contains("SENTINEL"))
            assertEquals(listOf("UNAVAILABLE" to 0), fetched)
        }

    @Test fun missingItemsPathIsAClearErrorNotFakeData() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("scoreboard" to """{"other":[]}"""))
            val result = source(exec).games(nba, day)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("items"))
        }

    @Test fun aLeagueTheMappingDoesNotBindIsRefusedWithoutACall() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            val result = source(exec).games(Leagues.byId("tur.1")!!, day)
            assertTrue(result.isFailure)
            assertTrue(exec.calls.isEmpty())
        }

    @Test fun routerPrefersTheMappingAndFallsBackToLiveFootball() =
        runBlocking {
            val mappedExec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            val mapped = source(mappedExec)
            val footballExec = FakeExecutor(bodies = mapOf("matches" to FOOTBALL_MATCHES))
            val footballVault =
                object : ApiVault {
                    override fun services(): List<ServiceDefinition> = emptyList()

                    override fun service(id: String): ServiceDefinition? = null

                    override fun keyPresent(id: String): Boolean = true

                    override fun creditsRemaining(id: String): Int? = null

                    override fun usage(id: String): UsageSnapshot = UsageSnapshot()
                }
            val router =
                SourceRouter(
                    LiveFootballSource(footballExec, footballVault, { 0L }, ZoneId.of("UTC")),
                    mappedProvider = { listOf(mapped) },
                )
            assertEquals(listOf("g1", "g2"), router.games(nba, day).getOrThrow().map { it.id })
            assertEquals(listOf("m1"), router.games(Leagues.byId("tur.1")!!, day).getOrThrow().map { it.id })
            val uncovered = router.games(Leagues.byId("el.U")!!, day)
            assertTrue(uncovered.isFailure)
        }

    @Test fun routerMappedFootballWinsOverLiveFootball() =
        runBlocking {
            val footballMapping =
                SportsSourceMappings.parse(
                    SportsSourceMappingTest.GAMES_MAPPING.replace("\"sport\":\"basketball\"", "\"sport\":\"football\"")
                        .replace("\"leagueId\":\"nba\"", "\"leagueId\":\"tur.1\""),
                ).getOrThrow()
            val mappedExec = FakeExecutor(bodies = mapOf("scoreboard" to GAMES))
            val footballExec = FakeExecutor(bodies = mapOf("matches" to FOOTBALL_MATCHES))
            val footballVault =
                object : ApiVault {
                    override fun services(): List<ServiceDefinition> = emptyList()

                    override fun service(id: String): ServiceDefinition? = null

                    override fun keyPresent(id: String): Boolean = true

                    override fun creditsRemaining(id: String): Int? = null

                    override fun usage(id: String): UsageSnapshot = UsageSnapshot()
                }
            val router =
                SourceRouter(
                    LiveFootballSource(footballExec, footballVault, { 0L }, ZoneId.of("UTC")),
                    mappedProvider = { listOf(source(mappedExec, map = footballMapping)) },
                )
            val games = router.games(Leagues.byId("tur.1")!!, day).getOrThrow()
            assertEquals(listOf("g1", "g2"), games.map { it.id })
            assertTrue(footballExec.calls.isEmpty())
        }

    private companion object {
        const val GAMES =
            """{"events":[
            {"id":"g1","date":"2026-12-05T19:00:00Z",
             "status":{"type":{"state":"in"},"displayClock":"4:12","period":3},
             "competitors":[{"id":"a","name":"Alpha","abbreviation":"ALP","score":"78"},
               {"id":"b","name":"Beta","abbreviation":"BET","score":"71"}]},
            {"id":"g2","date":"2026-12-05T21:30:00Z",
             "status":{"type":{"state":"pre"},"displayClock":"","period":0},
             "competitors":[{"id":"c","name":"Gamma","abbreviation":"GAM","score":"0"},
               {"id":"d","name":"Delta","abbreviation":"DEL","score":"0"}]}]}"""
        const val STANDINGS =
            """{"groups":[
            {"name":"East","entries":[{"rank":1,"team":{"id":"a","name":"Alpha"},
              "played":10,"points":"8-2","diff":12}]},
            {"name":"West","entries":[{"rank":1,"team":{"id":"c","name":"Gamma"},"played":10,"points":"7-3"}]}]}"""
        const val TEAMS = """{"teams":[{"id":"a","name":"Alpha","abbreviation":"ALP"}]}"""
        const val SUMMARY = """{"stats":[{"label":"FG%","home":"48","away":"41"}]}"""
        const val FOOTBALL_MATCHES =
            """{"success":true,"data":{"date":"2026-12-05","matches":[
            {"id":"m1","league":{"id":"x","name":"Süper Lig"},"kickoff":"19:00",
             "status":{"status":"scheduled","display":"","is_live":false,"state":"preGame"},
             "home":{"id":"g","name":"Galatasaray","score":null},
             "away":{"id":"f","name":"Fenerbahçe","score":null}}]}}"""
    }
}
