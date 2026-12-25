package dev.clavent.sports

import dev.clavent.apivault.ApiErrorKind
import dev.clavent.apivault.ApiException
import dev.clavent.apivault.ApiExecutor
import dev.clavent.apivault.ApiResponse
import dev.clavent.apivault.ApiVault
import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.Endpoint
import dev.clavent.apivault.Param
import dev.clavent.apivault.ServiceDefinition
import dev.clavent.apivault.UsageSnapshot
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.policy.AutoPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** ADR-0076: the agent's mapping tools — validated, dry-run once, local-only, classified AUTO_OK. */
class SportsSourceToolsTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private class FakeExecutor(
        var body: String = GAMES,
        var failure: Throwable? = null,
    ) : ApiExecutor {
        val calls = mutableListOf<Pair<String, Map<String, String>>>()

        override suspend fun call(
            serviceId: String,
            endpoint: String,
            params: Map<String, String>,
        ): Result<ApiResponse> {
            calls += endpoint to params
            val fail = failure
            return if (fail != null) {
                Result.failure(fail)
            } else {
                Result.success(ApiResponse(200, body, null, null))
            }
        }
    }

    private class FakeVault(
        var known: Boolean = true,
    ) : ApiVault {
        override fun services(): List<ServiceDefinition> = if (known) listOf(SERVICE) else emptyList()

        override fun service(id: String): ServiceDefinition? = if (known && id == SERVICE.id) SERVICE else null

        override fun keyPresent(id: String): Boolean = false

        override fun creditsRemaining(id: String): Int? = null

        override fun usage(id: String): UsageSnapshot = UsageSnapshot()
    }

    private fun harness(
        exec: FakeExecutor = FakeExecutor(),
        vault: FakeVault = FakeVault(),
    ): Triple<List<PhoneTool>, SportsSourceMappingStore, MutableList<String>> {
        val audit = mutableListOf<String>()
        val store = SportsSourceMappingStore(MemoryKv(), audit::add)
        val hub =
            SportsHub(
                SourceRouter(null),
                SportsPrefs(MemoryKv()),
                { LocalDate.of(2026, 12, 5).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli() },
                ZoneId.of("UTC"),
                mappingStore = store,
            )
        return Triple(sportsSourceTools(hub, store, vault, exec), store, audit)
    }

    private fun call(
        tools: List<PhoneTool>,
        name: String,
        args: JsonObject,
    ) = runBlocking { tools.first { it.name == name }.execute(args, ctx) }

    @Test fun classificationIsAutoWithoutACard() {
        val (tools, _, _) = harness()
        val byName = tools.associateBy { it.name }
        assertEquals(Risk.READ, byName.getValue("sports_source_list").risk)
        assertEquals(Risk.WRITE, byName.getValue("sports_source_set").risk)
        assertEquals(Risk.WRITE, byName.getValue("sports_source_remove").risk)
        assertTrue("sports_source_list" in AutoPolicy.AUTO_OK)
        assertTrue("sports_source_set" in AutoPolicy.AUTO_OK)
        assertTrue("sports_source_remove" in AutoPolicy.AUTO_OK)
        assertFalse("sports_source_set" in AutoPolicy.CARD_REQUIRED)
    }

    @Test fun setValidatesDryRunsOnceAndSaves() {
        val exec = FakeExecutor()
        val (tools, store, audit) = harness(exec)
        val result =
            call(
                tools,
                "sports_source_set",
                JsonObject(mapOf("mapping" to JsonPrimitive(SportsSourceMappingTest.GAMES_MAPPING))),
            )
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(result.text, result.text.contains("parsed 2 game"))
        assertTrue(result.text, result.text.contains("<untrusted"))
        assertTrue(result.text, result.text.contains("Alpha"))
        assertEquals(1, exec.calls.size)
        assertEquals("20261205", exec.calls.single().second["date"])
        assertEquals(listOf("example-hoops-nba"), store.list().map { it.id })
        assertEquals("OK", store.fetchStatus("example-hoops-nba")?.status)
        assertTrue(audit.any { it.contains("action=add") })
        assertTrue(audit.none { it.contains("competitors") })
    }

    @Test fun setRejectsUnknownServiceWithoutSaving() {
        val exec = FakeExecutor()
        val (tools, store, _) = harness(exec, FakeVault(known = false))
        val result =
            call(
                tools,
                "sports_source_set",
                JsonObject(mapOf("mapping" to JsonPrimitive(SportsSourceMappingTest.GAMES_MAPPING))),
            )
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.startsWith("NOT_FOUND"))
        assertTrue(store.list().isEmpty())
        assertTrue(exec.calls.isEmpty())
    }

    @Test fun setRejectsInvalidAndSecretBearingMappingsWithoutEchoing() {
        val exec = FakeExecutor()
        val (tools, store, _) = harness(exec)
        val invalid =
            SportsSourceMappingTest.GAMES_MAPPING.replace(
                "\"home.name\":\"competitors[0].name\"",
                "\"home.label\":\"competitors[0].name\"",
            )
        val rejected = call(tools, "sports_source_set", JsonObject(mapOf("mapping" to JsonPrimitive(invalid))))
        assertEquals(Effect.FAILED, rejected.effect)
        assertTrue(rejected.text.startsWith("INVALID_ARGUMENT"))
        val secret =
            SportsSourceMappingTest.GAMES_MAPPING.replace("\"schema\":1", "\"schema\":1,\"apiKey\":\"SENTINEL\"")
        val rejectedSecret = call(tools, "sports_source_set", JsonObject(mapOf("mapping" to JsonPrimitive(secret))))
        assertEquals(Effect.FAILED, rejectedSecret.effect)
        assertFalse(rejectedSecret.text.contains("SENTINEL"))
        val missingThrew =
            runCatching { call(tools, "sports_source_set", JsonObject(emptyMap())) }.exceptionOrNull()
        assertTrue(missingThrew is ToolArgumentException)
        assertTrue(store.list().isEmpty())
        assertTrue(exec.calls.isEmpty())
    }

    @Test fun setDoesNotSaveWhenTheDryRunFails() {
        val exec = FakeExecutor(failure = ApiException(ApiErrorKind.UNAVAILABLE, "down"))
        val (tools, store, _) = harness(exec)
        val result =
            call(
                tools,
                "sports_source_set",
                JsonObject(mapOf("mapping" to JsonPrimitive(SportsSourceMappingTest.GAMES_MAPPING))),
            )
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(store.list().isEmpty())
    }

    @Test fun listAndRemoveRoundTrip() {
        val (tools, store, _) = harness()
        assertEquals(
            Effect.CHANGED,
            call(
                tools,
                "sports_source_set",
                JsonObject(mapOf("mapping" to JsonPrimitive(SportsSourceMappingTest.GAMES_MAPPING))),
            ).effect,
        )
        val listed = call(tools, "sports_source_list", JsonObject(emptyMap()))
        assertEquals(Effect.NO_CHANGE, listed.effect)
        assertTrue(listed.text, listed.text.contains("example-hoops-nba"))
        assertTrue(listed.text, listed.text.contains("api.example-hoops.com"))
        val removed =
            call(tools, "sports_source_remove", JsonObject(mapOf("id" to JsonPrimitive("example-hoops-nba"))))
        assertEquals(Effect.CHANGED, removed.effect)
        assertTrue(store.list().isEmpty())
        val gone = call(tools, "sports_source_remove", JsonObject(mapOf("id" to JsonPrimitive("example-hoops-nba"))))
        assertEquals(Effect.FAILED, gone.effect)
        assertTrue(gone.text.startsWith("NOT_FOUND"))
    }

    private companion object {
        val SERVICE =
            ServiceDefinition(
                id = "example-hoops",
                name = "Example Hoops",
                baseUrl = "https://api.example-hoops.com/v1",
                auth = AuthStyle.None,
                endpoints =
                    listOf(
                        Endpoint(
                            name = "scoreboard",
                            method = "GET",
                            path = "/scoreboard",
                            query = listOf("date", "lang"),
                            params =
                                mapOf(
                                    "date" to Param(type = "string", pattern = "^[0-9]{8}$"),
                                    "lang" to Param(type = "enum", values = listOf("en")),
                                ),
                        ),
                        Endpoint(name = "standings", method = "GET", path = "/standings"),
                        Endpoint(name = "teams", method = "GET", path = "/teams"),
                        Endpoint(
                            name = "summary",
                            method = "GET",
                            path = "/summary",
                            query = listOf("event"),
                            params = mapOf("event" to Param(type = "string", pattern = "^[A-Za-z0-9_-]{1,64}$")),
                        ),
                    ),
            )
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
    }
}
