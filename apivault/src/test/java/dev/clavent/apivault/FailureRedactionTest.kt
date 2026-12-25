package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FailureRedactionTest {
    private fun call(harness: Harness): Result<ApiResponse> =
        runBlocking {
            harness.executor().call("acme-weather", "forecast", mapOf("city" to "Ankara", "days" to "1"))
        }

    private fun exceptionOf(result: Result<ApiResponse>): ApiException = result.exceptionOrNull() as ApiException

    @Test fun unauthorizedMarksAuthFailedAndLeaksNothing() {
        val body = """{"ok":false,"message":"bad key $SENTINEL"}"""
        val harness = Harness { ApiHttpResponse(HTTP_UNAUTHORIZED, JSON_HEADERS, body) }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.AUTH_FAILED, ex.kind)
        assertEquals(HTTP_UNAUTHORIZED, ex.httpStatus)
        assertFalse(ex.message.orEmpty().contains(SENTINEL))
        assertEquals(ApiStatus.AUTH_FAILED, harness.vault.usage("acme-weather").status)
        assertTrue(harness.auditLines.none { it.contains(SENTINEL) })
    }

    @Test fun paymentRequiredExhaustsCredits() {
        val harness = Harness { ApiHttpResponse(HTTP_PAYMENT, JSON_HEADERS, """{"ok":false}""") }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.CREDITS_EXHAUSTED, ex.kind)
        assertEquals(0, harness.vault.creditsRemaining("acme-weather"))
        assertEquals(
            ApiErrorKind.CREDITS_EXHAUSTED,
            (
                runBlocking {
                    harness.executor().call("acme-weather", "forecast", mapOf("city" to "Ankara", "days" to "1"))
                }.exceptionOrNull() as ApiException
            ).kind,
        )
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun serverErrorIsUnavailableWithSingleAttempt() {
        val harness = Harness { ApiHttpResponse(HTTP_SERVER, JSON_HEADERS, """{"ok":false}""") }
        harness.installWeather()
        assertEquals(ApiErrorKind.UNAVAILABLE, exceptionOf(call(harness)).kind)
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun other4xxIsFailedWithStatus() {
        val harness = Harness { ApiHttpResponse(HTTP_NOT_FOUND, JSON_HEADERS, """{"ok":false}""") }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.FAILED, ex.kind)
        assertEquals(HTTP_NOT_FOUND, ex.httpStatus)
    }

    @Test fun oversizedBodyIsUnavailable() {
        val big = "x".repeat(1024 * 1024 + 1)
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, big) }
        harness.installWeather()
        assertEquals(ApiErrorKind.UNAVAILABLE, exceptionOf(call(harness)).kind)
    }

    @Test fun nonJsonContentTypeIsUnavailableWithTruncatedRawBody() {
        val harness =
            Harness {
                ApiHttpResponse(HTTP_OK, mapOf("content-type" to "text/html"), "<html>login page</html>")
            }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.UNAVAILABLE, ex.kind)
        assertTrue(ex.untrustedBody.orEmpty().contains("login page"))
    }

    @Test fun unparsableJsonIsUnavailableWithTruncatedRawBody() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, "this is not json") }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.UNAVAILABLE, ex.kind)
        assertEquals("this is not json", ex.untrustedBody)
    }

    @Test fun successFalseCarriesProviderMessage() {
        val harness =
            Harness {
                ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":false,"message":"unknown city"}""")
            }
        harness.installWeather()
        val ex = exceptionOf(call(harness))
        assertEquals(ApiErrorKind.FAILED, ex.kind)
        assertEquals("unknown city", ex.untrustedBody)
    }

    @Test fun echoedKeyInSuccessBodyIsRedacted() {
        val body = """{"ok":true,"result":"echo $SENTINEL and api_key=$SENTINEL&done"}"""
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, body) }
        harness.installWeather()
        val response = call(harness).getOrThrow()
        assertFalse(response.body.contains(SENTINEL))
        assertTrue(response.body.contains("[redacted]"))
        assertFalse(response.body.contains("api_key=$SENTINEL"))
    }

    @Test fun queryStyleKeyEchoIsRedactedFromBody() {
        val harness =
            Harness {
                ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":true,"result":"https://x/?api_key=$SENTINEL"}""")
            }
        harness.installNews()
        val response =
            runBlocking {
                harness.executor().call("acme-news", "top", mapOf("lang" to "tr"))
            }.getOrThrow()
        assertFalse(response.body.contains(SENTINEL))
        assertTrue(response.body.contains("api_key=[redacted]"))
    }

    @Test fun auditLineCarriesOnlyServiceEndpointStatusAndResult() {
        val harness = Harness()
        harness.installWeather()
        assertTrue(call(harness).isSuccess)
        assertEquals(
            listOf("api_call service=acme-weather endpoint=forecast status=200 result=OK"),
            harness.auditLines,
        )
    }

    @Test fun percentEncodedAndJsonEscapedKeyEchoesAreRedacted() {
        val key = "a/b c+d=e"
        val encodedUpper = "a%2Fb%20c%2Bd%3De"
        val encodedLower = "a%2fb%20c%2bd%3de"
        val out = ApiRedaction.redact("raw=$key up=$encodedUpper low=$encodedLower end", key, "api_key")
        assertFalse(out.contains(key))
        assertFalse(out.contains(encodedUpper))
        assertFalse(out.contains(encodedLower))
        assertTrue(out.contains("[redacted]"))
        val messyKey = "a\"b\\c"
        val escaped = "a\\\"b\\\\c"
        val out2 = ApiRedaction.redact("echo $escaped end", messyKey, null)
        assertFalse(out2.contains(escaped))
        assertFalse(out2.contains(messyKey))
        assertEquals("echo [redacted] end", out2)
    }

    @Test fun echoedPercentEncodedKeyInSuccessBodyIsRedacted() {
        val key = "a/b c+d=e"
        val body = """{"ok":true,"result":"echo a%2Fb%20c%2Bd%3De end"}"""
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, body) }
        harness.installWeather()
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + "acme-weather", key)
        val response = call(harness).getOrThrow()
        assertFalse(response.body.contains("a%2Fb%20c%2Bd%3De"))
        assertFalse(response.body.contains(key))
        assertTrue(response.body.contains("[redacted]"))
    }

    @Test fun ioExceptionCauseCarriesNoKeyFromUrlOrChain() {
        val inner =
            IOException("inner https://api.acme.example/v1/top?lang=tr&api_key=$SENTINEL failed")
        val outer =
            IOException(
                "GET https://api.acme.example/v1/top?api_key=$SENTINEL failed",
                inner,
            )
        val harness = Harness { throw outer }
        harness.installNews()
        val ex = exceptionOf(callNews(harness))
        assertEquals(ApiErrorKind.UNAVAILABLE, ex.kind)
        assertFalse(ex.message.orEmpty().contains(SENTINEL))
        var chain: Throwable? = ex.cause
        var sawCause = false
        while (chain != null) {
            sawCause = true
            assertFalse(chain.message.orEmpty().contains(SENTINEL))
            chain = chain.cause
        }
        assertTrue(sawCause)
        assertFalse(ex.cause!!.message.orEmpty().contains("api_key=$SENTINEL"))
        assertTrue(ex.cause!!.message.orEmpty().contains("api_key=[redacted]"))
    }

    private fun callNews(harness: Harness): Result<ApiResponse> =
        runBlocking {
            harness.executor().call("acme-news", "top", mapOf("lang" to "tr"))
        }

    @Test fun redactHelperHandlesLiteralAndPattern() {
        val out = ApiRedaction.redact("k=$SENTINEL api_key=other&x=1", SENTINEL, "api_key")
        assertEquals("k=[redacted] api_key=[redacted]&x=1", out)
        assertEquals("nothing here", ApiRedaction.redact("nothing here", null, null))
        assertEquals("nothing here", ApiRedaction.redact("nothing here", "", ""))
    }
}
