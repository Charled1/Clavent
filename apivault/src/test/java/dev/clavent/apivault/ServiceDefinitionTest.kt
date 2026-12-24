package dev.clavent.apivault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceDefinitionTest {
    private fun mutated(
        source: String,
        from: String,
        to: String,
    ): String {
        val out = source.replace(from, to)
        assertTrue("mutation target missing: $from", out != source)
        return out
    }

    private fun baseDef(): ServiceDefinition = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()

    private fun assertInvalid(json: String) {
        val result = ServiceDefinitions.parse(json)
        assertTrue("expected failure for: $json", result.isFailure)
    }

    @Test fun weatherFixtureParses() {
        val def = baseDef()
        assertEquals("acme-weather", def.id)
        assertEquals("https://api.acme.example/v2", def.baseUrl)
        assertTrue(def.auth is AuthStyle.Header)
        assertEquals(50, def.limits.dailyRequests)
        assertEquals(1000L, def.limits.minIntervalMs)
    }

    @Test fun unknownFieldIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "\"name\":\"Acme Weather\"", "\"name\":\"Acme Weather\",\"apiKey\":\"x\""))
    }

    @Test fun keyNamedFieldIsRejectedAsUnknown() {
        assertInvalid(mutated(WEATHER_JSON, "\"schema\":1", "\"schema\":1,\"key\":\"x\""))
    }

    @Test fun httpBaseUrlIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example", "http://api.acme.example"))
    }

    @Test fun userInfoIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example", "https://user@api.acme.example"))
    }

    @Test fun queryAndFragmentInBaseUrlAreRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example/v2", "https://api.acme.example/v2?debug=1"))
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example/v2", "https://api.acme.example/v2#part"))
    }

    @Test fun non443PortIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example/v2", "https://api.acme.example:8080/v2"))
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example/v2", "https://api.acme.example:80/v2"))
    }

    @Test fun explicit443PortIsAllowedAndNormalized() {
        val def =
            ServiceDefinitions.parse(
                mutated(WEATHER_JSON, "https://api.acme.example/v2", "https://api.acme.example:443/v2"),
            ).getOrThrow()
        assertEquals("https://api.acme.example/v2", def.baseUrl)
    }

    @Test fun ipLiteralHostIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example", "https://93.184.216.34"))
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example", "https://[::1]"))
        assertTrue(ServiceDefinitions.isIpLiteralHost("10.0.0.1"))
        assertTrue(ServiceDefinitions.isIpLiteralHost("::1"))
        assertFalse(ServiceDefinitions.isIpLiteralHost("api.acme.example"))
    }

    @Test fun emptyHostIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "https://api.acme.example/v2", "https:///v2"))
    }

    @Test fun badSlugIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "\"id\":\"acme-weather\"", "\"id\":\"Acme_Weather\""))
        assertInvalid(mutated(WEATHER_JSON, "\"id\":\"acme-weather\"", "\"id\":\"a\""))
        assertInvalid(mutated(WEATHER_JSON, "\"id\":\"acme-weather\"", "\"id\":\"-acme\""))
    }

    @Test fun onlyGetIsAllowed() {
        assertInvalid(mutated(WEATHER_JSON, "\"method\":\"GET\"", "\"method\":\"POST\""))
        assertInvalid(mutated(WEATHER_JSON, "\"method\":\"GET\"", "\"method\":\"get\""))
    }

    @Test fun duplicateEndpointsAreRejected() {
        val def = baseDef()
        val twoSame = ServiceDefinitions.validate(def.copy(endpoints = def.endpoints + def.endpoints.first()))
        assertTrue(twoSame.isFailure)
    }

    @Test fun duplicateQueryNamesAreRejected() {
        val invalid = mutated(WEATHER_JSON, "\"query\":[\"days\"]", "\"query\":[\"days\",\"days\"]")
        assertInvalid(invalid)
    }

    @Test fun undefinedTemplatePlaceholderIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "/forecast/{city}", "/forecast/{town}"))
    }

    @Test fun unusedParamIsRejected() {
        val def = baseDef()
        val invalid =
            def.copy(
                endpoints =
                    def.endpoints.map { ep -> ep.copy(params = ep.params + ("extra" to Param(type = "string"))) },
            )
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun overlongPatternIsRejected() {
        val def = baseDef()
        val longPattern = "^[" + "a".repeat(140) + "]+$"
        val invalid =
            def.copy(
                endpoints =
                    def.endpoints.map { ep ->
                        ep.copy(params = ep.params + ("city" to Param(type = "string", pattern = longPattern)))
                    },
            )
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun brokenRegexIsRejected() {
        val def = baseDef()
        val invalid =
            def.copy(
                endpoints =
                    def.endpoints.map { ep ->
                        ep.copy(params = ep.params + ("city" to Param(type = "string", pattern = "^[a-z")))
                    },
            )
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun authNameCollidingWithParamIsRejected() {
        val def = baseDef()
        val invalid = def.copy(auth = AuthStyle.Query(name = "city"))
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun invalidHeaderNameIsRejected() {
        val def = baseDef()
        val invalid = def.copy(auth = AuthStyle.Header(name = "X Api Key"))
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun limitsAreClamped() {
        val def = baseDef()
        val clamped =
            ServiceDefinitions.validate(
                def.copy(limits = Limits(dailyRequests = 0, minIntervalMs = -5L)),
            ).getOrThrow()
        assertEquals(1, clamped.limits.dailyRequests)
        assertEquals(0L, clamped.limits.minIntervalMs)
        val clampedHigh =
            ServiceDefinitions.validate(
                def.copy(limits = Limits(dailyRequests = 5000, minIntervalMs = 999_999L)),
            ).getOrThrow()
        assertEquals(1000, clampedHigh.limits.dailyRequests)
        assertEquals(60_000L, clampedHigh.limits.minIntervalMs)
    }

    @Test fun unsupportedSchemaIsRejected() {
        assertInvalid(mutated(WEATHER_JSON, "\"schema\":1", "\"schema\":2"))
    }

    @Test fun enumWithoutValuesIsRejected() {
        val def = ServiceDefinitions.parse(NEWS_JSON).getOrThrow()
        val invalid =
            def.copy(
                endpoints =
                    def.endpoints.map { ep ->
                        ep.copy(params = ep.params + ("lang" to Param(type = "enum")))
                    },
            )
        assertTrue(ServiceDefinitions.validate(invalid).isFailure)
    }

    @Test fun keylessDefinitionParsesAndRoundTrips() {
        val def = ServiceDefinitions.parse(KEYLESS_JSON).getOrThrow()
        assertEquals(AuthStyle.None, def.auth)
        val encoded = ServiceDefinitions.encode(def)
        assertTrue(encoded.contains("\"type\":\"none\""))
        assertEquals(def, ServiceDefinitions.parse(encoded).getOrThrow())
    }

    @Test fun aKeylessPostThatOnlyAsksIsAccepted() {
        val def = ServiceDefinitions.parse(ASK_JSON).getOrThrow()
        assertEquals(listOf("code", "lang", "period"), def.endpoints.single().body)
        assertEquals(def, ServiceDefinitions.parse(ServiceDefinitions.encode(def)).getOrThrow())
    }

    @Test fun aPostWithAKeyIsRefusedBecauseItCouldActForTheUser() {
        assertInvalid(mutated(ASK_JSON, "{\"type\":\"none\"}", "{\"type\":\"header\",\"name\":\"X-Api-Key\"}"))
        assertInvalid(mutated(ASK_JSON, "{\"type\":\"none\"}", "{\"type\":\"query\",\"name\":\"api_key\"}"))
    }

    @Test fun aPostBodyNeverTakesFreeText() {
        assertInvalid(mutated(ASK_JSON, "{\"type\":\"string\",\"pattern\":\"^[A-Z0-9]{2,6}$\"}", "{\"type\":\"string\"}"))
        assertInvalid(mutated(ASK_JSON, "\"code\":{\"type\":\"string\",\"pattern\":\"^[A-Z0-9]{2,6}$\"},", ""))
        // The same holds for what a POST carries in its address.
        assertInvalid(mutated(ASK_JSON, "\"path\":\"/prices\",", "\"path\":\"/prices\",\"query\":[\"note\"],"))
    }

    @Test fun bodyBelongsToPostAndPostNeedsOne() {
        assertInvalid(mutated(ASK_JSON, "\"POST\"", "\"GET\""))
        assertInvalid(mutated(KEYLESS_JSON, "\"GET\"", "\"POST\""))
        assertInvalid(mutated(ASK_JSON, "\"POST\"", "\"PUT\""))
        assertInvalid(mutated(ASK_JSON, "\"body\":[", "\"bodyAs\":\"xml\",\"body\":["))
        assertInvalid(mutated(ASK_JSON, "[\"code\",\"lang\",\"period\"]", "[\"code\",\"code\",\"lang\",\"period\"]"))
    }

    @Test fun keylessAuthWithANameIsRejected() {
        val named =
            mutated(
                KEYLESS_JSON,
                "\"auth\":{\"type\":\"none\"}",
                "\"auth\":{\"type\":\"none\",\"name\":\"api_key\"}",
            )
        assertInvalid(named)
    }

    @Test fun keylessDefinitionStillObeysTheFixedRules() {
        assertInvalid(mutated(KEYLESS_JSON, "https://api.acme-scores.example", "http://api.acme-scores.example"))
        assertInvalid(mutated(KEYLESS_JSON, "https://api.acme-scores.example", "https://93.184.216.34"))
        assertInvalid(mutated(KEYLESS_JSON, "https://api.acme-scores.example", "https://localhost"))
        assertInvalid(mutated(KEYLESS_JSON, "\"method\":\"GET\"", "\"method\":\"POST\""))
    }

    @Test fun queryParamCollidingWithKeylessAuthIsUnconstrained() {
        val def = ServiceDefinitions.parse(KEYLESS_JSON).getOrThrow()
        assertTrue(ServiceDefinitions.validate(def).isSuccess)
        val withApiKeyQuery =
            def.copy(
                endpoints =
                    def.endpoints.map { ep ->
                        ep.copy(
                            query = ep.query + "api_key",
                            params = ep.params + ("api_key" to Param(type = "string")),
                        )
                    },
            )
        assertTrue(ServiceDefinitions.validate(withApiKeyQuery).isSuccess)
    }

    @Test fun builtinFootballDefinitionMatchesAdr() {
        val def = BuiltInServices.liveFootballApi
        assertEquals("live-football-api", def.id)
        assertEquals("https://live-football-api.com/api/v1", def.baseUrl)
        assertEquals(AuthStyle.Query(name = "api_key"), def.auth)
        assertEquals(20, def.limits.dailyRequests)
        assertEquals(60_000L, def.limits.minIntervalMs)
        assertEquals(
            listOf("matches", "live_match_details", "lineups", "league_standings", "leagues"),
            def.endpoints.map { it.name },
        )
        assertEquals("credits_remaining", def.response.credits)
        assertNotNull(ServiceDefinitions.validate(def).getOrThrow())
        val encoded = ServiceDefinitions.encode(def)
        assertFalse(encoded.contains(SENTINEL))
        assertTrue(ServiceDefinitions.parse(encoded).isSuccess)
    }
}
