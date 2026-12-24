package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class CapsTest {
    private fun limitedHarness(
        daily: Int,
        intervalMs: Long,
    ): Harness {
        val harness = Harness()
        val def =
            ServiceDefinitions.parse(WEATHER_JSON).getOrThrow().copy(
                limits = Limits(dailyRequests = daily, minIntervalMs = intervalMs),
            )
        check(harness.vault.saveService(def).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + def.id, SENTINEL)
        return harness
    }

    private fun call(
        harness: Harness,
        service: String = "acme-weather",
    ): Result<ApiResponse> =
        runBlocking {
            harness.executor().call(service, "forecast", mapOf("city" to "Ankara", "days" to "1"))
        }

    private fun kindOf(result: Result<ApiResponse>): ApiErrorKind = (result.exceptionOrNull() as ApiException).kind

    @Test fun dailyCapBlocksWithoutExternalCallAndResetsNextDay() {
        val harness = limitedHarness(daily = 2, intervalMs = 0L)
        assertTrue(call(harness).isSuccess)
        assertTrue(call(harness).isSuccess)
        assertEquals(ApiErrorKind.DAILY_LIMIT, kindOf(call(harness)))
        assertEquals(2, harness.transport.requests.size)
        val tomorrow = Instant.parse("2026-12-14T00:00:01Z").toEpochMilli()
        harness.clock.nowMs = tomorrow
        assertTrue(call(harness).isSuccess)
        assertEquals(1, harness.vault.usage("acme-weather").dailyCount)
    }

    @Test fun minIntervalBlocksTooSoonCalls() {
        val harness = limitedHarness(daily = 100, intervalMs = 60_000L)
        assertTrue(call(harness).isSuccess)
        assertEquals(ApiErrorKind.TOO_SOON, kindOf(call(harness)))
        harness.clock.advance(59_999L)
        assertEquals(ApiErrorKind.TOO_SOON, kindOf(call(harness)))
        harness.clock.advance(1L)
        assertTrue(call(harness).isSuccess)
        assertEquals(2, harness.transport.requests.size)
    }

    @Test fun creditsRemainingIsStoredAndZeroBlocksFurtherCalls() {
        val harness = Harness { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":true,"credits_remaining":0}""") }
        check(harness.vault.saveService(BuiltInServices.liveFootballApi).isSuccess)
        harness.secrets.put(ProviderSecrets.API_KEY_PREFIX + "live-football-api", SENTINEL)
        harness.clock.advance(61_000L)
        val first =
            runBlocking {
                harness.executor().call("live-football-api", "leagues", emptyMap())
            }
        assertTrue(first.isSuccess)
        assertEquals(0, first.getOrThrow().creditsRemaining)
        assertEquals(0, harness.vault.creditsRemaining("live-football-api"))
        harness.clock.advance(61_000L)
        val second =
            runBlocking {
                harness.executor().call("live-football-api", "leagues", emptyMap())
            }
        assertEquals(ApiErrorKind.CREDITS_EXHAUSTED, kindOf(second))
        assertEquals(1, harness.transport.requests.size)
    }

    @Test fun retryAfterSecondsIsStoredAndEnforced() {
        val harness = Harness { ApiHttpResponse(HTTP_TOO_MANY, mapOf("retry-after" to "120"), """{"ok":false}""") }
        harness.installWeather()
        val ex = call(harness).exceptionOrNull() as ApiException
        assertEquals(ApiErrorKind.RATE_LIMITED, ex.kind)
        assertEquals(120_000L, ex.retryAfterMs)
        assertEquals(ApiStatus.RATE_LIMITED, harness.vault.usage("acme-weather").status)
        assertEquals(ApiErrorKind.RATE_LIMITED, kindOf(call(harness)))
        assertEquals(1, harness.transport.requests.size)
        harness.transport.respond = { ApiHttpResponse(HTTP_OK, JSON_HEADERS, """{"ok":true,"result":[]}""") }
        harness.clock.advance(121_000L)
        assertTrue(call(harness).isSuccess)
    }

    @Test fun retryAfterHttpDateIsParsed() {
        val whenMs = START_MS + 30_000L
        val httpDate =
            ZonedDateTime.ofInstant(Instant.ofEpochMilli(whenMs), ZoneOffset.UTC)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME.withLocale(Locale.US))
        val harness = Harness { ApiHttpResponse(HTTP_TOO_MANY, mapOf("retry-after" to httpDate), """{"ok":false}""") }
        harness.installWeather()
        val ex = call(harness).exceptionOrNull() as ApiException
        assertEquals(ApiErrorKind.RATE_LIMITED, ex.kind)
        val retry = ex.retryAfterMs ?: -1L
        assertTrue("retry-after was $retry", retry in 29_000L..30_000L)
    }

    @Test fun missingRetryAfterDefaultsToSixtySeconds() {
        val harness = Harness { ApiHttpResponse(HTTP_TOO_MANY, JSON_HEADERS, """{"ok":false}""") }
        harness.installWeather()
        val ex = call(harness).exceptionOrNull() as ApiException
        assertEquals(60_000L, ex.retryAfterMs)
        harness.clock.advance(59_000L)
        assertEquals(ApiErrorKind.RATE_LIMITED, kindOf(call(harness)))
        harness.clock.advance(2_000L)
        assertEquals(ApiErrorKind.RATE_LIMITED, kindOf(call(harness)))
        assertEquals(2, harness.transport.requests.size)
    }

    @Test fun concurrentCallsCannotExceedTheDailyCap() {
        val harness = limitedHarness(daily = 1, intervalMs = 0L)
        val slowResolver =
            HostResolver {
                Thread.sleep(75L)
                listOf(ipv4(93, 184, 216, 34))
            }
        val executor = harness.executor(slowResolver)
        val results =
            runBlocking {
                (1..8).map {
                    async(Dispatchers.Default) {
                        executor.call("acme-weather", "forecast", mapOf("city" to "Ankara", "days" to "1"))
                    }
                }.awaitAll()
            }
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(
            7,
            results.count { (it.exceptionOrNull() as? ApiException)?.kind == ApiErrorKind.DAILY_LIMIT },
        )
        assertEquals(1, harness.transport.requests.size)
        assertEquals(1, harness.vault.usage("acme-weather").dailyCount)
    }

    @Test fun errorResponsesStillCountTowardTheDailyCap() {
        val harness = Harness { ApiHttpResponse(HTTP_SERVER, JSON_HEADERS, """{"ok":false}""") }
        harness.installWeather()
        assertEquals(ApiErrorKind.UNAVAILABLE, kindOf(call(harness)))
        assertEquals(1, harness.vault.usage("acme-weather").dailyCount)
        assertEquals(1, harness.transport.requests.size)
    }
}
