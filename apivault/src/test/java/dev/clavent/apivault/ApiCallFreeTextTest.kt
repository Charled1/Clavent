package dev.clavent.apivault

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V-3 (ADR-0067 note): `api_call` stays silent in autonomous mode only for parameters the service
 * definition constrains (enum / integer / date / patterned string). A free-text value beyond that
 * (an undeclared parameter, or a patternless string longer than the short limit) is an outward
 * data channel and must card; full approval still answers it silently because it is not money.
 */
class ApiCallFreeTextTest {
    private class RecordingCtx(var answer: Boolean = true) : ToolContext {
        val requests = mutableListOf<Pair<String, String>>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            requests += title to detail
            return answer
        }
    }

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text) as JsonObject

    private fun def(jsonText: String): ServiceDefinition = ServiceDefinitions.parse(jsonText).getOrThrow()

    @Test fun enumIntegerDateAndPatternedParamsStaySilent() {
        val weather = def(WEATHER_JSON)
        assertFalse(
            ApiCallOutward.carriesFreeText(weather, "forecast", mapOf("city" to "Ankara", "days" to "3")),
        )
        // A patterned string is constrained by the approved definition, however long the id is.
        assertFalse(
            ApiCallOutward.carriesFreeText(weather, "forecast", mapOf("city" to "A".repeat(40), "days" to "3")),
        )
        val news = def(NEWS_JSON)
        assertFalse(ApiCallOutward.carriesFreeText(news, "top", mapOf("lang" to "tr")))
        val football = BuiltInServices.liveFootballApi
        assertFalse(
            ApiCallOutward.carriesFreeText(football, "matches", mapOf("date" to "2026-12-14", "lang" to "en")),
        )
        assertFalse(ApiCallOutward.carriesFreeText(football, "leagues", emptyMap()))
    }

    @Test fun aBodyValueIsJudgedLikeAnyOther() {
        val ask = def(ASK_JSON)
        assertFalse(ApiCallOutward.carriesFreeText(ask, "prices", mapOf("code" to "ZQX", "period" to "12")))
        assertTrue(ApiCallOutward.carriesFreeText(ask, "prices", mapOf("code" to "ZQX", "note" to "x")))
        // A pattern may be as wide as it likes; a long text in a body is still a letter to somebody.
        val wide = def(ASK_JSON.replace("^[A-Z0-9]{2,6}$", "^.+$"))
        assertTrue(ApiCallOutward.carriesFreeText(wide, "prices", mapOf("code" to "x".repeat(65), "period" to "1")))
    }

    @Test fun patternlessStringCardsOnlyAboveTheShortLimit() {
        val free = def(FREE_TEXT_JSON)
        assertFalse(ApiCallOutward.carriesFreeText(free, "search", mapOf("q" to "hi", "lang" to "tr")))
        assertFalse(
            ApiCallOutward.carriesFreeText(free, "search", mapOf("q" to "1234567890123456", "lang" to "tr")),
        )
        assertTrue(
            ApiCallOutward.carriesFreeText(free, "search", mapOf("q" to "12345678901234567", "lang" to "tr")),
        )
    }

    @Test fun undeclaredParamCardsAndSpeclessQueryParamIsFreeText() {
        val weather = def(WEATHER_JSON)
        assertTrue(
            ApiCallOutward.carriesFreeText(
                weather,
                "forecast",
                mapOf("city" to "Ankara", "days" to "3", "extra" to "x"),
            ),
        )
        val free = def(FREE_TEXT_JSON)
        // `note` is a declared query name with no Param spec: unconstrained, so the limit applies.
        assertFalse(
            ApiCallOutward.carriesFreeText(free, "search", mapOf("q" to "hi", "note" to "short")),
        )
        assertTrue(
            ApiCallOutward.carriesFreeText(free, "search", mapOf("q" to "hi", "note" to "a much longer free text")),
        )
    }

    @Test fun unknownServiceOrEndpointAsksNothing() {
        // The executor refuses locally before anything leaves the device, so no card is wasted.
        assertFalse(ApiCallOutward.carriesFreeText(null, "forecast", mapOf("city" to "Ankara")))
        val weather = def(WEATHER_JSON)
        assertFalse(ApiCallOutward.carriesFreeText(weather, "nope", mapOf("city" to "Ankara")))
    }

    @Test fun freeTextCallCardsAndDeniedCallNeverReachesTheTransport() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"result":"ok"}""") }
        installFree(harness)
        val tool = apiTools(harness.vault, harness.executor()).first { it.name == "api_call" }
        val args = json("""{"service":"acme-free","endpoint":"search","params":{"q":"a long free text value"}}""")
        val ctx = RecordingCtx(answer = false)
        val denied = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.NEEDS_USER, denied.effect)
        assertEquals(1, ctx.requests.size)
        assertTrue(ctx.requests.single().first.contains("api_call"))
        assertTrue(ctx.requests.single().second.contains("acme-free/search"))
        assertTrue(ctx.requests.single().second.contains("q="))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun freeTextCallRunsAfterApproval() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"result":"ok"}""") }
        installFree(harness)
        val tool = apiTools(harness.vault, harness.executor()).first { it.name == "api_call" }
        val args = json("""{"service":"acme-free","endpoint":"search","params":{"q":"a long free text value"}}""")
        val ctx = RecordingCtx(answer = true)
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertEquals(1, ctx.requests.size)
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun constrainedCallAsksNothing() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"result":"ok"}""") }
        harness.installWeather()
        harness.clock.advance(2_000L)
        val tool = apiTools(harness.vault, harness.executor()).first { it.name == "api_call" }
        val args = json("""{"service":"acme-weather","endpoint":"forecast","params":{"city":"Ankara","days":"3"}}""")
        val ctx = RecordingCtx(answer = false)
        val result = runBlocking { tool.execute(args, ctx) }
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(ctx.requests.isEmpty())
        assertEquals(1, harness.transport.requests.size)
    }

    private fun installFree(harness: Harness) {
        val service = def(FREE_TEXT_JSON)
        check(harness.vault.saveService(service).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + service.id, SENTINEL)
    }

    private companion object {
        const val FREE_TEXT_JSON =
            """{"schema":1,"id":"acme-free","name":"Acme Free",""" +
                """"baseUrl":"https://api.acme.example/v3","auth":{"type":"header","name":"X-Api-Key"},""" +
                """"endpoints":[{"name":"search","method":"GET","path":"/search","query":["q","lang","note"],""" +
                """"params":{"q":{"type":"string"},"lang":{"type":"enum","values":["tr","en"]}}}],""" +
                """"response":{"success":"ok","data":"result"},"limits":{"dailyRequests":50,"minIntervalMs":0}}"""
    }
}
