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
import java.time.LocalDate

/** BYOK source behaviour: the key stays in the vault, calls are coalesced per day, failures never carry secrets. */
class LiveFootballSourceTest {
    private val day: LocalDate = LocalDate.of(2026, 12, 5)
    private val superLig = Leagues.byId("tur.1")!!
    private val premier = Leagues.byId("eng.1")!!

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

    private class FakeVault(
        private val key: Boolean,
    ) : ApiVault {
        override fun services(): List<ServiceDefinition> = emptyList()

        override fun service(id: String): ServiceDefinition? = null

        override fun keyPresent(id: String): Boolean = key && id == LiveFootballSource.SERVICE_ID

        override fun creditsRemaining(id: String): Int? = null

        override fun usage(id: String): UsageSnapshot = UsageSnapshot()
    }

    private fun source(
        exec: FakeExecutor,
        key: Boolean = true,
    ) = LiveFootballSource(exec, FakeVault(key), { 0L })

    @Test
    fun liveDayExpiresAfterOneMinute() =
        runBlocking {
            var now = 0L
            val exec = FakeExecutor(mapOf("matches" to MATCHES))
            val source = LiveFootballSource(exec, FakeVault(true), { now })
            source.games(superLig, day).getOrThrow()
            now = 59_999L
            source.games(superLig, day).getOrThrow()
            assertEquals(1, exec.calls.size)
            now++
            source.games(superLig, day).getOrThrow()
            assertEquals(2, exec.calls.size)
        }

    @Test
    fun nextReadAfterGapCompletesDetailsWithLineups() =
        runBlocking {
            var now = 0L
            val squad = """{"data":{"home":{"starting":[{"name":"Ada"}]}}}"""
            val exec = FakeExecutor(mapOf("live_match_details" to DETAILS, "lineups" to squad))
            val source = LiveFootballSource(exec, FakeVault(true), { now })
            assertTrue(source.summary(superLig, "m-live").getOrThrow()!!.stats.isNotEmpty())
            now = 59_999L
            source.summary(superLig, "m-live").getOrThrow()
            assertEquals(listOf("live_match_details"), exec.calls.map { it.endpoint })
            now++
            val joined = source.summary(superLig, "m-live").getOrThrow()!!
            assertTrue(joined.stats.isNotEmpty())
            assertTrue(joined.lineups.any { it.starters.any { name -> "Ada" in name } })
            assertEquals(listOf("live_match_details", "lineups"), exec.calls.map { it.endpoint })
        }

    @Test
    fun `without a vault key nothing is called and the failure says where to add one`() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("matches" to MATCHES))
            val s = source(exec, key = false)
            val games = s.games(superLig, day)
            assertTrue(games.isFailure)
            assertTrue(games.exceptionOrNull()!!.message.orEmpty().contains("API keys"))
            assertTrue(s.standings(superLig).isFailure)
            assertEquals(emptyList<Team>(), s.teams(superLig).getOrThrow())
            assertTrue(exec.calls.isEmpty())
        }

    @Test
    fun `games are filtered per league from one matches call a day`() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("matches" to MATCHES))
            val s = source(exec)
            assertEquals(listOf("m-done", "m-live"), s.games(superLig, day).getOrThrow().map { it.id })
            assertEquals(listOf("m-next"), s.games(premier, day).getOrThrow().map { it.id })
            val matches = exec.calls.filter { it.endpoint == "matches" }
            assertEquals(1, matches.size)
            assertEquals(LiveFootballSource.SERVICE_ID, matches.single().serviceId)
            assertEquals(mapOf("date" to "2026-12-05", "lang" to "en"), matches.single().params)
        }

    @Test
    fun `standings resolve the provider league through leagues`() =
        runBlocking {
            val exec = FakeExecutor(bodies = mapOf("leagues" to LEAGUES, "league_standings" to STANDINGS))
            val rows = source(exec).standings(superLig).getOrThrow().rows
            assertEquals("Galatasaray", rows.first().name)
            val standingsCall = exec.calls.last { it.endpoint == "league_standings" }
            assertEquals(mapOf("league_id" to "lfa-super-lig"), standingsCall.params)
        }

    @Test
    fun `summary keeps the details when lineups are rate limited`() =
        runBlocking {
            val exec =
                FakeExecutor(
                    bodies = mapOf("live_match_details" to DETAILS),
                    failures = mapOf("lineups" to ApiException(ApiErrorKind.TOO_SOON, "wait")),
                )
            val summary = source(exec).summary(superLig, "m-live").getOrThrow()
            assertTrue(summary != null && summary.stats.isNotEmpty())
            assertTrue(summary!!.lineups.isEmpty())
        }

    @Test
    fun `executor failures are mapped without leaking provider text or the key`() =
        runBlocking {
            val secret = "SENTINEL-KEY-VALUE"
            val exec =
                FakeExecutor(
                    failures =
                        mapOf(
                            "matches" to
                                ApiException(
                                    ApiErrorKind.AUTH_FAILED,
                                    "rejected $secret",
                                    untrustedBody = "echoed $secret",
                                ),
                        ),
                )
            val failure = source(exec).games(superLig, day)
            assertTrue(failure.isFailure)
            val message = failure.exceptionOrNull()!!.message.orEmpty()
            assertFalse(message.contains(secret))
            assertTrue(message.contains("API keys"))
        }

    @Test
    fun `the router sends uncovered sports to an honest failure`() =
        runBlocking {
            val router = SourceRouter(source(FakeExecutor(bodies = mapOf("matches" to MATCHES))))
            assertEquals(listOf("m-done", "m-live"), router.games(superLig, day).getOrThrow().map { it.id })
            val basketball = Leagues.byId("el.E")!!
            val failed = router.games(basketball, day)
            assertTrue(failed.isFailure)
            assertTrue(failed.exceptionOrNull()!!.message.orEmpty().contains("no data source"))
            assertFalse(Leagues.covered(Sport.BASKETBALL))
            assertFalse(Leagues.covered(Sport.VOLLEYBALL))
            assertTrue(Leagues.covered(Sport.FOOTBALL))
        }

    private companion object {
        const val MATCHES =
            """{"success":true,"data":{"date":"2026-12-05","matches":[
            {"id":"m-live","league":{"id":"lfa-super-lig","name":"Trendyol Süper Lig"},"kickoff":"19:00",
             "status":{"status":"live","display":"73'","is_live":true,"state":"inPlay"},
             "home":{"id":"g","name":"Galatasaray","score":"2"},"away":{"id":"f","name":"Fenerbahçe","score":"1"}},
            {"id":"m-done","league":{"id":"lfa-super-lig","name":"Trendyol Süper Lig"},"kickoff":"16:00",
             "status":{"status":"finished","display":"FT","is_live":false,"state":"postGame"},
             "home":{"id":"t","name":"Trabzonspor","score":"1"},"away":{"id":"s","name":"Samsunspor","score":"0"}},
            {"id":"m-next","league":{"id":"lfa-premier-league","name":"Premier League"},"kickoff":"21:00",
             "status":{"status":"scheduled","display":"","is_live":false,"state":"preGame"},
             "home":{"id":"a","name":"Arsenal","score":null},"away":{"id":"c","name":"Chelsea","score":null}}]}}"""
        const val LEAGUES =
            """{"success":true,"data":{"data":[
            {"country":"Turkey","leagues":[{"id":"lfa-super-lig","name":"Trendyol Süper Lig"}]},
            {"country":"England","leagues":[{"id":"lfa-premier-league","name":"Premier League"}]}]}}"""
        const val STANDINGS =
            """{"success":true,"data":{"league_id":"lfa-super-lig","standings":[{"title":"Trendyol Süper Lig","table":[
            {"rank":1,"team":{"id":"g","name":"Galatasaray"},"played":14,"points":35,"goal_diff":14}]}]}}"""
        const val DETAILS =
            """{"success":true,"data":{"match_id":"m-live","header":{"home":{"name":"Galatasaray","id":"g","score":"2"},
            "away":{"name":"Fenerbahçe","id":"f","score":"1"}},"events":[],"stats":[
            {"type":"possession","label":"Possession","home":"49","away":"51"}]}}"""
    }
}
