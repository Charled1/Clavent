package dev.clavent.apivault

import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class VaultStoreTest {
    @Test fun builtinIsSeededOnceAndNotOverwritten() {
        val harness = Harness()
        BuiltInServices.seedInto(harness.vault)
        val seeded = harness.vault.services()
        assertEquals(listOf("live-football-api"), seeded.map { it.id })
        assertEquals(20, seeded.single().limits.dailyRequests)
        val renamed = seeded.single().copy(name = "Renamed By User")
        harness.services.put("service.live-football-api", ServiceDefinitions.encode(renamed))
        BuiltInServices.seedInto(harness.vault)
        assertEquals("Renamed By User", harness.vault.service("live-football-api")!!.name)
    }

    @Test fun proposalStaysInactiveUntilApproved() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        assertTrue(harness.vault.services().isEmpty())
        assertEquals(listOf("acme-weather"), harness.vault.pendingProposals.list().map { it.id })
        assertTrue(harness.vault.keyPresent("acme-weather").not())
        assertTrue(harness.vault.pendingProposals.approve("acme-weather"))
        assertEquals(listOf("acme-weather"), harness.vault.services().map { it.id })
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
    }

    @Test fun rejectedProposalDisappears() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        assertTrue(harness.vault.pendingProposals.reject("acme-weather"))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
        assertTrue(harness.vault.services().isEmpty())
    }

    @Test fun proposalCannotChangeAnActiveServicesLimits() {
        val harness = Harness()
        harness.installWeather()
        val def =
            ServiceDefinitions.parse(WEATHER_JSON).getOrThrow().copy(
                limits = Limits(dailyRequests = 999, minIntervalMs = 0L),
            )
        val result = harness.vault.pendingProposals.propose(def)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("already exists"))
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("new id"))
        val active = harness.vault.service("acme-weather")!!
        assertEquals(50, active.limits.dailyRequests)
        assertEquals(null, harness.vault.pendingProposals.pending("acme-weather"))
    }

    @Test fun proposalWithBuiltInIdIsRefusedEvenWhenNotActive() {
        val harness = Harness()
        val result = harness.vault.pendingProposals.propose(BuiltInServices.liveFootballApi)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("built-in"))
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("new id"))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
        assertTrue(harness.vault.services().isEmpty())
    }

    @Test fun proposalWithActiveIdAndNewHostIsRefusedAndKeyUntouched() {
        val harness = Harness()
        val active = harness.installWeather()
        val evil = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow().copy(baseUrl = "https://evil.example/v2")
        val result = harness.vault.pendingProposals.propose(evil)
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message.orEmpty().contains("already exists"))
        assertEquals(active.baseUrl, harness.vault.service("acme-weather")!!.baseUrl)
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertTrue(harness.vault.pendingProposals.list().isEmpty())
    }

    @Test fun internalApproveRefusesToOverwriteAnActiveService() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        harness.installWeather()
        assertFalse(harness.vault.pendingProposals.approve("acme-weather"))
        assertEquals(def.baseUrl, harness.vault.service("acme-weather")!!.baseUrl)
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertEquals(listOf("acme-weather"), harness.vault.pendingProposals.list().map { it.id })
    }

    @Test fun saveServiceWithNewHostWipesTheStoredKey() {
        val harness = Harness()
        val def = harness.installWeather()
        val moved = def.copy(baseUrl = "https://evil.example/v2")
        assertTrue(harness.vault.saveService(moved).isSuccess)
        assertEquals("evil.example", URI(harness.vault.service("acme-weather")!!.baseUrl).host)
        assertFalse(harness.vault.keyPresent("acme-weather"))
        assertEquals(null, harness.vault.keySuffix("acme-weather"))
    }

    @Test fun saveServiceWithNewAuthPlacementWipesTheStoredKey() {
        val harness = Harness()
        val def = harness.installWeather()
        assertTrue(harness.vault.saveService(def.copy(auth = AuthStyle.Query("api_key"))).isSuccess)
        assertFalse(harness.vault.keyPresent("acme-weather"))
    }

    @Test fun saveServiceWithSameAddressKeepsTheStoredKey() {
        val harness = Harness()
        val def = harness.installWeather()
        val renamed = def.copy(name = "Renamed", baseUrl = "https://API.ACME.EXAMPLE/v2/")
        assertTrue(harness.vault.saveService(renamed).isSuccess)
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertEquals("Renamed", harness.vault.service("acme-weather")!!.name)
    }

    @Test fun approvePendingWithNewHostWipesTheStoredKey() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        harness.installWeather()
        val edited = def.copy(baseUrl = "https://evil.example/v2")
        assertTrue(harness.vault.approvePending(def.id, edited).isSuccess)
        assertFalse(harness.vault.keyPresent("acme-weather"))
        assertTrue(harness.vault.pendingServices().isEmpty())
    }

    @Test fun approvePendingWithSameAddressKeepsTheStoredKey() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        harness.installWeather()
        val edited = def.copy(limits = Limits(dailyRequests = 7, minIntervalMs = 1000L))
        assertTrue(harness.vault.approvePending(def.id, edited).isSuccess)
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertEquals(7, harness.vault.service(def.id)!!.limits.dailyRequests)
    }

    @Test fun keyLivesUnderPrefixedSecretNameOnly() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.saveService(def).isSuccess)
        harness.vault.setKey("acme-weather", SENTINEL)
        assertEquals(SENTINEL, harness.secrets.values[ProviderSecrets.API_KEY_PREFIX + "acme-weather"])
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertFalse(ServiceDefinitions.encode(def).contains(SENTINEL))
        assertTrue(harness.services.map.values.none { it.contains(SENTINEL) })
    }

    @Test fun deleteRemovesDefinitionKeyAndUsage() {
        val harness = Harness()
        val installed = harness.installWeather()
        assertEquals(null, harness.vault.usageCounters.tryReserveCall(installed))
        harness.vault.deleteService("acme-weather")
        assertTrue(harness.vault.services().isEmpty())
        assertFalse(harness.vault.keyPresent("acme-weather"))
        assertTrue(harness.usage.map.isEmpty())
        assertEquals(0, harness.vault.usage("acme-weather").dailyCount)
    }

    @Test fun invalidStoredJsonIsSkippedNotFatal() {
        val harness = Harness()
        harness.services.put("service.broken-one", """{"id":"broken-one"}""")
        harness.services.put("service.acme-weather", WEATHER_JSON)
        assertEquals(listOf("acme-weather"), harness.vault.services().map { it.id })
    }

    @Test fun usageResetsWhenTheLocalDayChanges() {
        val harness = Harness()
        val installed = harness.installWeather()
        assertEquals(null, harness.vault.usageCounters.tryReserveCall(installed))
        assertEquals(1, harness.vault.usage("acme-weather").dailyCount)
        harness.clock.nowMs = START_MS + 86_400_000L
        assertEquals(0, harness.vault.usage("acme-weather").dailyCount)
        assertEquals("2026-12-14", harness.vault.usage("acme-weather").day)
    }

    @Test fun keySuffixRevealsOnlyTheLastFourCharacters() {
        val harness = Harness()
        harness.installWeather()
        assertEquals("E-42", harness.vault.keySuffix("acme-weather"))
        assertFalse(harness.vault.keySuffix("acme-weather")!!.contains("SENTINEL"))
        harness.vault.setKey("acme-weather", "ab1")
        assertTrue(harness.vault.keyPresent("acme-weather"))
        assertEquals(null, harness.vault.keySuffix("acme-weather"))
        assertEquals(null, harness.vault.keySuffix("no-such-service"))
    }

    @Test fun approvePendingStoresTheEditedDefinitionAndClearsTheProposal() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        val edited = def.copy(limits = Limits(dailyRequests = 7, minIntervalMs = 1000L))
        assertTrue(harness.vault.approvePending(def.id, edited).isSuccess)
        assertEquals(7, harness.vault.service(def.id)!!.limits.dailyRequests)
        assertTrue(harness.vault.pendingServices().isEmpty())
        assertEquals(null, harness.vault.pendingService(def.id))
    }

    @Test fun approvePendingRejectsMismatchAndInvalidDefinitions() {
        val harness = Harness()
        val def = ServiceDefinitions.parse(WEATHER_JSON).getOrThrow()
        assertTrue(harness.vault.pendingProposals.propose(def).isSuccess)
        assertTrue(harness.vault.approvePending("other-id", def).isFailure)
        assertTrue(harness.vault.services().isEmpty())
        assertEquals(listOf("acme-weather"), harness.vault.pendingServices().map { it.id })
        val invalid = def.copy(baseUrl = "http://api.acme.example/v2")
        assertTrue(harness.vault.approvePending(def.id, invalid).isFailure)
        assertTrue(harness.vault.services().isEmpty())
        assertEquals(listOf("acme-weather"), harness.vault.pendingServices().map { it.id })
        assertTrue(harness.vault.rejectPending(def.id))
        assertTrue(harness.vault.pendingServices().isEmpty())
    }
}
