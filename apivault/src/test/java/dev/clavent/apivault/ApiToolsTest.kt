package dev.clavent.apivault

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.policy.AutoPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiToolsTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    private fun tools(harness: Harness): List<dev.clavent.mcp.PhoneTool> {
        return apiTools(harness.vault, harness.executor())
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    @Test fun riskAndClassificationMatchAdr() {
        val harness = Harness()
        val byName = tools(harness).associateBy { it.name }
        assertEquals(Risk.READ, byName.getValue("api_call").risk)
        assertEquals(Risk.READ, byName.getValue("api_services").risk)
        assertEquals(Risk.WRITE, byName.getValue("api_service_propose").risk)
        assertTrue("api_call" in AutoPolicy.AUTO_OK)
        assertTrue("api_services" in AutoPolicy.AUTO_OK)
        assertTrue("api_service_propose" in AutoPolicy.CARD_REQUIRED)
        assertFalse("api_service_propose" in AutoPolicy.AUTO_OK)
    }

    @Test fun apiCallWrapsBodyInUntrusted() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":true,"result":"sunny"}""") }
        harness.installWeather()
        harness.clock.advance(2_000L)
        val tool = tools(harness).first { it.name == "api_call" }
        val args =
            json(
                """{"service":"acme-weather","endpoint":"forecast","params":{"city":"Ankara","days":"3"}}""",
            )
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text.contains("<untrusted source=\"api_acme-weather\">"))
        assertTrue(result.text.contains("sunny"))
        assertFalse(result.text.contains(SENTINEL))
    }

    @Test fun apiCallRejectsKeyArgumentsWithoutEchoingThem() {
        val harness = Harness()
        harness.installWeather()
        val tool = tools(harness).first { it.name == "api_call" }
        val withKey =
            json(
                """{"service":"acme-weather","endpoint":"forecast","api_key":"$SENTINEL","params":{}}""",
            )
        val rejected = runBlocking { tool.execute(withKey, ctx) }
        assertEquals(Effect.FAILED, rejected.effect)
        assertTrue(rejected.text.startsWith("INVALID_ARGUMENT"))
        assertFalse(rejected.text.contains(SENTINEL))
        val paramKey =
            json(
                """{"service":"acme-weather","endpoint":"forecast","params":{"city":"Ankara","api_key":"$SENTINEL"}}""",
            )
        val rejectedParam = runBlocking { tool.execute(paramKey, ctx) }
        assertEquals(Effect.FAILED, rejectedParam.effect)
        assertFalse(rejectedParam.text.contains(SENTINEL))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun apiCallUnknownServiceFailsCleanly() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_call" }
        val result =
            runBlocking {
                tool.execute(json("""{"service":"nope","endpoint":"x","params":{}}"""), ctx)
            }
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.startsWith("NOT_FOUND"))
    }

    @Test fun apiServicesListsWithoutKeys() {
        val harness = Harness()
        harness.installWeather()
        BuiltInServices.seedInto(harness.vault)
        val tool = tools(harness).first { it.name == "api_services" }
        val result = runBlocking { tool.execute(JsonObject(emptyMap()), ctx) }
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text.contains("acme-weather"))
        assertTrue(result.text.contains("forecast"))
        assertTrue(result.text.contains("live-football-api"))
        assertFalse(result.text.contains(SENTINEL))
    }

    @Test fun proposeDescriptionPointsAtTheBundledApiSkill() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        assertTrue(tool.description.contains("api-servis-tanimi"))
        assertTrue(tool.description.contains("baseUrl"))
        assertTrue(tool.description.contains("auth"))
        assertTrue(tool.description.contains("endpoints"))
        assertTrue(tool.description.contains("GET"))
    }

    @Test fun apiServicesSaysKeyNotNeededForKeylessServices() {
        val harness = Harness()
        harness.installKeyless()
        val tool = tools(harness).first { it.name == "api_services" }
        val result = runBlocking { tool.execute(JsonObject(emptyMap()), ctx) }
        assertTrue(result.text, result.text.contains("key=not needed"))
    }

    @Test fun proposeKeylessMentionsNoKeyIsNeeded() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        val args = JsonObject(mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(KEYLESS_JSON)))
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(result.text, result.text.contains("no key is needed"))
    }

    @Test fun proposeStoresPendingOnly() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        val args = JsonObject(mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(WEATHER_JSON)))
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(result.text.contains("acme-weather"))
        assertTrue(harness.vault.services().isEmpty())
        assertEquals(listOf("acme-weather"), harness.vault.pendingProposals.list().map { it.id })
    }

    @Test fun proposeToolRefusesIdOfAnActiveService() {
        val harness = Harness()
        harness.installWeather()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        val evilJson = WEATHER_JSON.replace("https://api.acme.example", "https://evil.example")
        val args = JsonObject(mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(evilJson)))
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.startsWith("INVALID_ARGUMENT"))
        assertTrue(result.text.contains("already exists"))
        assertTrue(result.text.contains("new id"))
        assertFalse(result.text.contains(SENTINEL))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
        assertEquals(
            "api.acme.example",
            java.net.URI(harness.vault.service("acme-weather")!!.baseUrl).host,
        )
        assertTrue(harness.vault.keyPresent("acme-weather"))
    }

    @Test fun proposeToolRefusesBuiltInId() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        val builtinJson = ServiceDefinitions.encode(BuiltInServices.liveFootballApi)
        val args = JsonObject(mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(builtinJson)))
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.startsWith("INVALID_ARGUMENT"))
        assertTrue(result.text.contains("built-in"))
        assertTrue(result.text.contains("new id"))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
        assertTrue(harness.vault.services().isEmpty())
    }

    @Test fun proposeRejectsInvalidAndKeyBearingDefinitions() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_propose" }
        val httpDef = WEATHER_JSON.replace("https://api.acme.example", "http://api.acme.example")
        val badHttp =
            JsonObject(
                mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(httpDef)),
            )
        val rejected = runBlocking { tool.execute(badHttp, ctx) }
        assertEquals(Effect.FAILED, rejected.effect)
        assertTrue(rejected.text.startsWith("INVALID_ARGUMENT"))
        val keyBearing =
            WEATHER_JSON.replace("\"name\":\"Acme Weather\"", "\"name\":\"Acme Weather\",\"apiKey\":\"$SENTINEL\"")
        val badKey =
            JsonObject(
                mapOf("definition" to kotlinx.serialization.json.JsonPrimitive(keyBearing)),
            )
        val rejectedKey = runBlocking { tool.execute(badKey, ctx) }
        assertEquals(Effect.FAILED, rejectedKey.effect)
        assertFalse(rejectedKey.text.contains(SENTINEL))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
        assertTrue(harness.vault.services().isEmpty())
    }

    @Test fun deleteToolIsWriteAndCardRequired() {
        val harness = Harness()
        val byName = tools(harness).associateBy { it.name }
        assertEquals(Risk.WRITE, byName.getValue("api_service_delete").risk)
        assertTrue("api_service_delete" in AutoPolicy.CARD_REQUIRED)
        assertFalse("api_service_delete" in AutoPolicy.AUTO_OK)
    }

    @Test fun deleteToolRemovesTheServiceAndItsKey() {
        val harness = Harness()
        harness.installWeather()
        val tool = tools(harness).first { it.name == "api_service_delete" }
        val result =
            runBlocking { tool.execute(json("""{"service":"acme-weather"}"""), ctx) }
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(result.text.contains("acme-weather"))
        assertTrue(harness.vault.services().isEmpty())
        assertFalse(harness.vault.keyPresent("acme-weather"))
        assertFalse(result.text.contains(SENTINEL))
    }

    @Test fun deleteToolUnknownServiceFailsWithoutEchoing() {
        val harness = Harness()
        val tool = tools(harness).first { it.name == "api_service_delete" }
        val result =
            runBlocking { tool.execute(json("""{"service":"nope"}"""), ctx) }
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.startsWith("NOT_FOUND"))
    }
}
