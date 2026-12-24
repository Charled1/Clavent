package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class ApiExecutorTest {
    private fun call(
        harness: Harness,
        service: String = "acme-weather",
        endpoint: String = "forecast",
        params: Map<String, String> = mapOf("city" to "Ankara", "days" to "3"),
        resolver: HostResolver = publicResolver(),
    ): Result<ApiResponse> = runBlocking { harness.executor(resolver).call(service, endpoint, params) }

    private fun failureKind(result: Result<ApiResponse>): ApiErrorKind {
        val ex = result.exceptionOrNull() as ApiException
        return ex.kind
    }

    @Test fun headerKeyCallBuildsPinnedUrlAndHeader() {
        val harness = Harness()
        harness.installWeather()
        val result = call(harness, params = mapOf("city" to "San Marino", "days" to "2"))
        assertTrue(result.isSuccess)
        val request = harness.transport.requests.single()
        assertEquals("https://api.acme.example/v2/forecast/San%20Marino?days=2", request.url)
        assertEquals(SENTINEL, request.headers["X-Api-Key"])
        assertEquals(HTTP_OK, result.getOrThrow().status)
    }

    @Test fun queryKeyIsAppendedLastAndRequestCarriesNoKeyField() {
        val harness = Harness()
        harness.installNews()
        val result = call(harness, "acme-news", "top", mapOf("lang" to "tr"))
        assertTrue(result.isSuccess)
        val url = harness.transport.requests.single().url
        assertEquals("https://api.acme.example/v1/top?lang=tr&api_key=$SENTINEL", url)
        val fieldNames = ApiRequest::class.java.declaredFields.map { it.name }.toSet()
        assertEquals(setOf("url", "headers", "body"), fieldNames)
        assertEquals(null, harness.transport.requests.single().body)
    }

    @Test fun aPostEndpointSendsItsValuesAsATypedJsonBody() {
        val harness = Harness()
        harness.installAsk()
        val result = call(harness, "acme-funds", "prices", mapOf("code" to "ZQX", "period" to "12"))
        assertTrue(result.isSuccess)
        val request = harness.transport.requests.single()
        assertEquals("https://www.acme-funds.example/api/prices", request.url)
        // A single allowed value is filled in by itself; numbers stay numbers.
        assertEquals("""{"code":"ZQX","lang":"TR","period":12}""", request.body)
        assertEquals("application/json", request.headers["Content-Type"])
    }

    @Test fun aPostEndpointCanSendAForm() {
        val harness = Harness()
        harness.installAsk(ASK_JSON.replace("\"body\":[", "\"bodyAs\":\"form\",\"body\":["))
        assertTrue(call(harness, "acme-funds", "prices", mapOf("code" to "ZQX", "period" to "1")).isSuccess)
        val request = harness.transport.requests.single()
        assertEquals("code=ZQX&lang=TR&period=1", request.body)
        assertEquals("application/x-www-form-urlencoded", request.headers["Content-Type"])
    }

    @Test fun aMissingOrWrongBodyValueIsRefusedBeforeAnythingIsSent() {
        val harness = Harness()
        harness.installAsk()
        val bad =
            listOf(
                mapOf("period" to "1"),
                mapOf("code" to "ZQX", "period" to "61"),
                mapOf("code" to "a sentence", "period" to "1"),
                mapOf("code" to "ZQX", "period" to "1", "more" to "x"),
            )
        bad.forEach { assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(call(harness, "acme-funds", "prices", it))) }
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun aRedirectOfAPostIsRefusedAsWell() {
        val harness = Harness { ApiHttpResponse(307, mapOf("location" to "https://elsewhere.example/"), "") }
        harness.installAsk()
        assertEquals(ApiErrorKind.REFUSED, failureKind(call(harness, "acme-funds", "prices", mapOf("code" to "ZQX", "period" to "1"))))
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun queryValuesArePercentEncoded() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(NEWS_JSON).getOrThrow()
        val widened =
            def.copy(
                endpoints =
                    def.endpoints.map { ep ->
                        ep.copy(params = ep.params + ("q" to Param(type = "string")), query = ep.query + "q")
                    },
            )
        check(harness.vault.saveService(widened).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + "acme-news", SENTINEL)
        val result = call(harness, "acme-news", "top", mapOf("lang" to "en", "q" to "a&b=c#d e"))
        assertTrue(result.isSuccess)
        val url = harness.transport.requests.single().url
        assertTrue("url was: $url", url.contains("q=a%26b%3Dc%23d%20e"))
        assertTrue(url.endsWith("&api_key=$SENTINEL"))
    }

    @Test fun unknownServiceAndEndpointAreNotFound() {
        val harness = Harness()
        harness.installWeather()
        assertEquals(ApiErrorKind.NOT_FOUND, failureKind(call(harness, service = "nope")))
        assertEquals(ApiErrorKind.NOT_FOUND, failureKind(call(harness, endpoint = "nope")))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun unknownAndMissingParamsAreInvalidAndUncounted() {
        val harness = Harness()
        harness.installWeather()
        assertEquals(
            ApiErrorKind.INVALID_ARGUMENT,
            failureKind(call(harness, params = mapOf("city" to "Ankara", "bogus" to "1"))),
        )
        assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(call(harness, params = mapOf("days" to "3"))))
        assertEquals(
            ApiErrorKind.INVALID_ARGUMENT,
            failureKind(call(harness, params = mapOf("city" to "Ankara", "days" to "99"))),
        )
        assertEquals(
            ApiErrorKind.INVALID_ARGUMENT,
            failureKind(call(harness, params = mapOf("city" to "Ankara", "days" to "x"))),
        )
        assertTrue(harness.transport.requests.isEmpty())
        assertEquals(0, harness.vault.usage("acme-weather").dailyCount)
    }

    @Test fun authParamNameCannotBeSuppliedByCaller() {
        val harness = Harness()
        harness.installNews()
        val result = call(harness, "acme-news", "top", mapOf("lang" to "tr", "api_key" to "evil"))
        assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(result))
        assertFalse(result.exceptionOrNull()!!.message.orEmpty().contains("evil"))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun pathTraversalValuesAreRejectedEvenWithPermissivePattern() {
        val harness = Harness()
        val json =
            WEATHER_JSON
                .replace("\"pattern\":\"^[A-Za-z ]{1,40}$\"", "\"pattern\":\"^[A-Za-z0-9._%/-]{1,80}$\"")
        val def = ServiceDefinitions.parse(json).getOrThrow()
        check(harness.vault.saveService(def).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + "acme-weather", SENTINEL)
        for (bad in listOf("..", "../secret", "a/b", "a\\b", "a%2e%2e", "%2e%2e", "a&b", "a=b", "a#b", "a%20b")) {
            val result = call(harness, params = mapOf("city" to bad, "days" to "1"))
            assertEquals("value=$bad", ApiErrorKind.INVALID_ARGUMENT, failureKind(result))
        }
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun crLfInValuesIsRejected() {
        val harness = Harness()
        harness.installWeather()
        val result = call(harness, params = mapOf("city" to "Ankara\r\nX-Injected: 1", "days" to "1"))
        assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(result))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun crLfInStoredKeyIsRefusedBeforeAnyRequest() {
        val harness = Harness()
        harness.installWeather()
        harness.secrets.put("api_key.acme-weather", "abc\r\nInjected: 1")
        val result = call(harness)
        assertEquals(ApiErrorKind.REFUSED, failureKind(result))
        assertTrue(harness.transport.requests.isEmpty())
    }

    @Test fun missingKeyYieldsNoKeyErrorWithoutRequest() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        check(harness.vault.saveService(def).isSuccess)
        val result = call(harness)
        assertEquals(ApiErrorKind.NO_KEY, failureKind(result))
        assertTrue(harness.transport.requests.isEmpty())
        assertEquals(0, harness.vault.usage("acme-weather").dailyCount)
    }

    @Test fun dateAndEnumParamsAreValidated() {
        val harness = Harness()
        check(harness.vault.saveService(BuiltInServices.liveFootballApi).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + "live-football-api", SENTINEL)
        harness.clock.advance(61_000L)
        val ok = call(harness, "live-football-api", "matches", mapOf("date" to "2026-12-13", "lang" to "tr"))
        assertTrue("ok failed with: ${ok.exceptionOrNull()}", ok.isSuccess)
        val badDate = call(harness, "live-football-api", "matches", mapOf("date" to "2026-02-30", "lang" to "tr"))
        assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(badDate))
        val badLang = call(harness, "live-football-api", "matches", mapOf("date" to "2026-12-13", "lang" to "de"))
        assertEquals(ApiErrorKind.INVALID_ARGUMENT, failureKind(badLang))
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun keylessCallAttachesNothingAndNeedsNoStoredKey() {
        val harness = Harness()
        harness.installKeyless()
        val result = call(harness, "acme-scores", "top", mapOf("lang" to "tr"))
        assertTrue("keyless failed with: ${result.exceptionOrNull()}", result.isSuccess)
        val request = harness.transport.requests.single()
        assertEquals("https://api.acme-scores.example/v1/top?lang=tr", request.url)
        assertTrue(request.headers.isEmpty())
        assertEquals(1, harness.vault.usage("acme-scores").dailyCount)
    }

    @Test fun keylessServiceStillHonoursTheDailyCap() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(KEYLESS_JSON).getOrThrow()
        check(harness.vault.saveService(def.copy(limits = Limits(dailyRequests = 1, minIntervalMs = 0))).isSuccess)
        assertTrue(call(harness, "acme-scores", "top", mapOf("lang" to "en")).isSuccess)
        val capped = call(harness, "acme-scores", "top", mapOf("lang" to "en"))
        assertEquals(ApiErrorKind.DAILY_LIMIT, failureKind(capped))
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun timeoutFromTransportBecomesUnavailable() {
        val harness = Harness { throw SocketTimeoutException("read timed out") }
        harness.installWeather()
        val result = call(harness)
        assertEquals(ApiErrorKind.UNAVAILABLE, failureKind(result))
        assertEquals(1, harness.transport.requests.size)
        assertEquals(1, harness.vault.usage("acme-weather").dailyCount)
    }
}
