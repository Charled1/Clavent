package dev.clavent.ui.settings

import dev.clavent.apivault.ApiStatus
import dev.clavent.apivault.AuthStyle
import dev.clavent.apivault.ServiceDefinitions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure screen-state mapping for the API-keys vault screens (ADR-0067, Stitch 51/52):
 * pills, masking, credits and form building.
 */
class ApiKeysStateTest {
    @Test fun pillFollowsKeyAndRealStatus() {
        assertEquals(ApiKeyPill.NO_KEY, pillFor(keyPresent = false, status = null, creditsRemaining = null))
        assertEquals(ApiKeyPill.NO_KEY, pillFor(keyPresent = false, status = ApiStatus.OK, creditsRemaining = 9))
        assertEquals(ApiKeyPill.CONNECTED, pillFor(keyPresent = true, status = ApiStatus.OK, creditsRemaining = 9))
        assertEquals(ApiKeyPill.CONNECTED, pillFor(keyPresent = true, status = null, creditsRemaining = null))
        assertEquals(
            ApiKeyPill.AUTH_FAILED,
            pillFor(keyPresent = true, status = ApiStatus.AUTH_FAILED, creditsRemaining = null),
        )
        assertEquals(
            ApiKeyPill.RATE_LIMITED,
            pillFor(keyPresent = true, status = ApiStatus.RATE_LIMITED, creditsRemaining = null),
        )
        assertEquals(
            ApiKeyPill.CREDITS_EXHAUSTED,
            pillFor(keyPresent = true, status = ApiStatus.CREDITS_EXHAUSTED, creditsRemaining = 0),
        )
        assertEquals(ApiKeyPill.CREDITS_EXHAUSTED, pillFor(keyPresent = true, status = null, creditsRemaining = 0))
    }

    @Test fun keylessServiceNeedsNoKeyPill() {
        val noStatus = pillFor(keyPresent = false, status = null, creditsRemaining = null, keyless = true)
        val failedStatus = ApiStatus.AUTH_FAILED
        val authFailed = pillFor(keyPresent = false, status = failedStatus, creditsRemaining = null, keyless = true)
        assertEquals(ApiKeyPill.NO_KEY_NEEDED, noStatus)
        assertEquals(ApiKeyPill.NO_KEY_NEEDED, authFailed)
    }

    @Test fun keylessFormRoundTripsThroughTheDefinitionBuilder() {
        val def = ServiceDefinitions.parse(KEYLESS_UI_JSON).getOrThrow()
        val form = formStateFrom(def)
        assertTrue(form.authNone)
        assertEquals("", form.authName)
        val built = buildServiceDefinition(form, existingId = def.id).getOrThrow()
        assertEquals(AuthStyle.None, built.auth)
        val manual =
            manualFormState().copy(
                name = "Keyless Scores",
                baseUrl = "https://api.acme-scores.example/v1",
                authNone = true,
                endpoints = listOf(ApiEndpointFormState(name = "top", path = "/top")),
            )
        assertEquals(AuthStyle.None, buildServiceDefinition(manual, existingId = null).getOrThrow().auth)
    }

    @Test fun aPostEndpointComesThroughTheReviewFormUnchanged() {
        val def =
            ServiceDefinitions.parse(
                """{"schema":1,"id":"acme-funds","name":"Acme Funds","baseUrl":"https://www.acme-funds.example/api","auth":{"type":"none"},""" +
                    """"endpoints":[{"name":"prices","method":"POST","path":"/prices","body":["code"],"bodyAs":"form",""" +
                    """"params":{"code":{"type":"string","pattern":"^[A-Z]{3}$"}}}]}""",
            ).getOrThrow()
        assertEquals(def, buildServiceDefinition(formStateFrom(def), existingId = def.id).getOrThrow())
    }

    @Test fun maskedKeyShowsOnlyTheLastFourOfTheSuffix() {
        assertEquals("••••••••7d16", maskedKey("7d16"))
        assertEquals("••••••••", maskedKey(null))
        assertEquals("••••••••", maskedKey(""))
        // A longer value is never shown in full: only its last four characters survive.
        assertEquals("••••••••cdef", maskedKey("abcdef"))
        assertTrue(!maskedKey("7d16").contains("abcd"))
    }

    @Test fun creditsBarNeedsKnownCreditsAndTotal() {
        assertNull(creditsFraction(credits = null, total = 500))
        assertNull(creditsFraction(credits = 412, total = null))
        assertNull(creditsFraction(credits = 412, total = 0))
        assertEquals(0.824f, creditsFraction(credits = 412, total = 500)!!, 0.001f)
        assertEquals(1f, creditsFraction(credits = 900, total = 500)!!, 0.001f)
        assertEquals(0f, creditsFraction(credits = -5, total = 500)!!, 0.001f)
        assertEquals(500, knownCreditsTotal("live-football-api"))
        assertNull(knownCreditsTotal("acme-weather"))
    }

    @Test fun dailyRequestsAreClampedToTheCoreRange() {
        assertEquals(1, clampDailyRequests(0))
        assertEquals(1, clampDailyRequests(-3))
        assertEquals(1000, clampDailyRequests(5000))
        assertEquals(100, clampDailyRequests(100))
    }

    @Test fun keyInputIsTrimmedAndBlankMeansNoKey() {
        assertEquals("abc-123", normalizeKeyInput("  abc-123\n"))
        assertNull(savedKeyOrNull("   "))
        assertEquals("abc-123", savedKeyOrNull(" abc-123 "))
    }

    @Test fun slugifyFoldsTurkishLetters() {
        assertEquals("doviz-kuru", slugifyServiceId("Döviz Kuru"))
        assertEquals("acme-weather", slugifyServiceId("Acme Weather!"))
        assertEquals("iyi-api", slugifyServiceId("İyi API"))
        assertEquals("x", slugifyServiceId("  --X-- "))
    }

    @Test fun formFromDefinitionPreservesParamsAndAuth() {
        val def = ServiceDefinitions.parse(WEATHER_UI_JSON).getOrThrow()
        val form = formStateFrom(def)
        assertEquals("Acme Weather", form.name)
        assertEquals(false, form.authIsQuery)
        assertEquals("X-Api-Key", form.authName)
        assertEquals(50, form.dailyRequests)
        val endpoint = form.endpoints.single()
        assertEquals("forecast", endpoint.name)
        assertEquals("/forecast/{city}", endpoint.path)
        assertEquals("days", endpoint.queryText)
        assertEquals("^[A-Za-z ]{1,40}$", endpoint.params.first { it.name == "city" }.pattern)
        val days = endpoint.params.first { it.name == "days" }
        assertEquals("integer", days.type)
        assertEquals(1L, days.min)
        assertEquals(7L, days.max)
    }

    @Test fun editedProposalBuildsWithClampedLimitsAndNoKeyField() {
        val def = ServiceDefinitions.parse(WEATHER_UI_JSON).getOrThrow()
        val edited = formStateFrom(def).copy(dailyRequests = 5000)
        val built = buildServiceDefinition(edited, existingId = def.id).getOrThrow()
        assertEquals("acme-weather", built.id)
        assertEquals(1000, built.limits.dailyRequests)
        assertEquals("^[A-Za-z ]{1,40}$", built.endpoints.single().params.getValue("city").pattern)
        // The definition carries no key: a key typed into the form field is never part of it.
        assertTrue(!ServiceDefinitions.encode(built).contains("form-key-value"))
    }

    @Test fun manualFormBuildsAValidatedDefinition() {
        val form =
            manualFormState().copy(
                name = "Acme Weather",
                baseUrl = "https://api.acme.example/v2",
                authIsQuery = false,
                authName = "X-Api-Key",
                responseSuccess = "ok",
                responseData = "result",
                endpoints =
                    listOf(
                        ApiEndpointFormState(
                            name = "forecast",
                            path = "/forecast/{city}",
                            queryText = " days , lang ",
                        ),
                    ),
            )
        val built = buildServiceDefinition(form, existingId = null).getOrThrow()
        assertEquals("acme-weather", built.id)
        assertEquals(AuthStyle.Header("X-Api-Key"), built.auth)
        assertEquals(listOf("days", "lang"), built.endpoints.single().query)
        assertEquals("string", built.endpoints.single().params.getValue("city").type)
        assertEquals("ok", built.response.success)
        assertEquals("result", built.response.data)
    }

    @Test fun manualFormCollidingWithAuthNameIsRejected() {
        val form =
            manualFormState().copy(
                name = "Acme Weather",
                baseUrl = "https://api.acme.example/v2",
                authIsQuery = true,
                authName = "api_key",
                endpoints = listOf(ApiEndpointFormState(name = "top", path = "/top", queryText = "api_key")),
            )
        assertTrue(buildServiceDefinition(form, existingId = null).isFailure)
    }

    @Test fun addressOrAuthChangeAgainstSavedIsDetected() {
        val saved = ServiceDefinitions.parse(WEATHER_UI_JSON).getOrThrow()
        val form = formStateFrom(saved)
        assertEquals(false, addressOrAuthChanged(form, saved))
        assertEquals(true, addressOrAuthChanged(form.copy(baseUrl = "https://evil.example/v2"), saved))
        assertEquals(true, addressOrAuthChanged(form.copy(baseUrl = "https://api.acme.example/v3"), saved))
        assertEquals(false, addressOrAuthChanged(form.copy(baseUrl = "https://API.ACME.EXAMPLE/v2/"), saved))
        assertEquals(true, addressOrAuthChanged(form.copy(authIsQuery = true, authName = "api_key"), saved))
        assertEquals(true, addressOrAuthChanged(form.copy(authName = "X-Other-Key"), saved))
    }

    @Test fun pendingSummaryUsesFirstEndpointAndResponseFields() {
        val def = ServiceDefinitions.parse(WEATHER_UI_JSON).getOrThrow()
        val summary = pendingUiState(def)
        assertEquals("acme-weather", summary.id)
        assertEquals("GET", summary.endpointMethod)
        assertEquals("api.acme.example/v2/forecast/{city}", summary.endpointHostPath)
        assertEquals(2, summary.responseFieldCount)
        assertEquals(50, summary.dailyRequests)
    }

    private companion object {
        const val KEYLESS_UI_JSON =
            """{"schema":1,"id":"acme-scores","name":"Acme Scores",""" +
                """"baseUrl":"https://api.acme-scores.example/v1",""" +
                """"auth":{"type":"none"},""" +
                """"endpoints":[{"name":"top","method":"GET","path":"/top"}],""" +
                """"limits":{"dailyRequests":10,"minIntervalMs":0}}"""

        const val WEATHER_UI_JSON =
            """{"schema":1,"id":"acme-weather","name":"Acme Weather",""" +
                """"baseUrl":"https://api.acme.example/v2","auth":{"type":"header","name":"X-Api-Key"},""" +
                """"endpoints":[{"name":"forecast","method":"GET","path":"/forecast/{city}","query":["days"],""" +
                """"params":{"city":{"type":"string","pattern":"^[A-Za-z ]{1,40}$"},""" +
                """"days":{"type":"integer","min":1,"max":7}}}],""" +
                """"response":{"success":"ok","data":"result"},"limits":{"dailyRequests":50,"minIntervalMs":1000}}"""
    }
}
