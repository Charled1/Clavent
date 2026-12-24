package dev.clavent.apivault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Update safety (docs/update-safety.md): definitions and usage counters written into `api_services` /
 * `api_usage` by an older build must still read back after an in-place update — fields the old build did
 * not write take their model defaults, and garbage counters degrade to clean zeros instead of crashing.
 */
class LegacyVaultStoreTest {
    /** As the first vault build wrote it: no `schema`, `response` or `limits`, bare endpoints. */
    private val oldJson =
        """{"id":"old-svc","name":"Old Svc","baseUrl":"https://api.old.example/v1",""" +
            """"auth":{"type":"query","name":"api_key"},""" +
            """"endpoints":[{"name":"top","method":"GET","path":"/top"}]}"""

    @Test fun aDefinitionWrittenBeforeLimitsAndResponseExistedStillParses() {
        val harness = Harness()
        harness.services.put("service.old-svc", oldJson)

        val def = harness.vault.service("old-svc")!!
        assertEquals(1, def.schema)
        assertEquals("Old Svc", def.name)
        assertEquals(ResponseShape(), def.response)
        assertEquals(Limits(), def.limits)
        assertEquals(emptyList<String>(), def.endpoints.single().query)
        assertTrue(def.endpoints.single().params.isEmpty())
        assertEquals(listOf("old-svc"), harness.vault.services().map { it.id })
    }

    @Test fun aStoredDefinitionWithASmuggledKeyFieldIsRefusedNotFatal() {
        val harness = Harness()
        harness.services.put("service.old-svc", oldJson.replaceFirst("{", """{"apiKey":"smuggled",""""))

        assertNull(harness.vault.service("old-svc"))
        assertTrue(harness.vault.services().isEmpty())
    }

    @Test fun garbageUsageCountersReadAsCleanDefaults() {
        val harness = Harness()
        harness.usage.put("day.old-svc", "2026-12-13")
        harness.usage.put("count.old-svc", "abc")
        harness.usage.put("credits.old-svc", "12x")
        harness.usage.put("status.old-svc", "BOGUS")
        harness.usage.put("retry_after.old-svc", "soon")
        harness.usage.put("last.old-svc", "never")

        val usage = harness.vault.usage("old-svc")
        assertEquals(0, usage.dailyCount)
        assertNull(usage.creditsRemaining)
        assertNull(usage.status)
        assertEquals(0L, usage.retryAfterRemainingMs)
        assertNull(usage.lastCallAtMs)
        assertNull(harness.vault.creditsRemaining("old-svc"))
    }

    @Test fun validStoredCountersSurviveTheUpgradeRead() {
        val harness = Harness()
        harness.usage.put("day.old-svc", "2026-12-13")
        harness.usage.put("count.old-svc", "7")
        harness.usage.put("credits.old-svc", "42")
        harness.usage.put("status.old-svc", "OK")
        harness.usage.put("last.old-svc", "123")

        val usage = harness.vault.usage("old-svc")
        assertEquals(7, usage.dailyCount)
        assertEquals(42, usage.creditsRemaining)
        assertEquals(ApiStatus.OK, usage.status)
        assertEquals(123L, usage.lastCallAtMs)
    }
}
