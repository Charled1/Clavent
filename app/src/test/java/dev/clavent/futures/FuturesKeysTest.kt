package dev.clavent.futures

import dev.clavent.futures.FuturesSettingsTest.FakePrefs
import dev.clavent.futures.FuturesSettingsTest.FakeSecrets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** H1: the real account and the Binance Demo account each keep their own key. */
class FuturesKeysTest {
    private fun legacy(
        secrets: FakeSecrets,
        key: String = "old-key",
        secret: String = "old-secret",
    ) {
        secrets.stored["binance_futures_key"] = key
        secrets.stored["binance_futures_secret"] = secret
    }

    private fun proposal() =
        Proposal(
            "p1", Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 94.0, "trend", "reason",
            emptyList(), emptyMap(), emptyList(), 1L, 2L,
            GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.OPEN, contextId = "c",
        )

    @Test fun legacyKeyMovesToTheSelectedEnvironmentOnce() {
        val prefs = FakePrefs()
        val secrets = FakeSecrets()
        legacy(secrets)
        val settings = FuturesSettings(prefs, secrets, InMemoryFuturesStore())
        assertEquals(FuturesEnv.DEMO, settings.activeEnv)
        assertEquals("old-key" to "old-secret", settings.credentials(FuturesEnv.DEMO))
        assertNull(settings.credentials(FuturesEnv.REAL))
        assertFalse(secrets.stored.containsKey("binance_futures_key"))
        assertFalse(secrets.stored.containsKey("binance_futures_secret"))
        FuturesSettings(prefs, secrets, InMemoryFuturesStore())
        assertEquals("old-key" to "old-secret", settings.credentials())
    }

    @Test fun legacyKeyGoesToRealWhenRealIsSelected() {
        val prefs = FakePrefs()
        prefs.values["use_testnet"] = false
        val secrets = FakeSecrets()
        legacy(secrets)
        val settings = FuturesSettings(prefs, secrets, InMemoryFuturesStore())
        assertEquals(FuturesEnv.REAL, settings.activeEnv)
        assertEquals("old-key" to "old-secret", settings.credentials(FuturesEnv.REAL))
        assertFalse(settings.hasCredentials(FuturesEnv.DEMO))
        assertTrue(settings.hasCredentials())
    }

    @Test fun migrationNeverOverwritesAnExistingKey() {
        val secrets = FakeSecrets()
        legacy(secrets)
        secrets.stored["binance_demo_key"] = "demo-key"
        secrets.stored["binance_demo_secret"] = "demo-secret"
        val settings = FuturesSettings(FakePrefs(), secrets, InMemoryFuturesStore())
        assertEquals("demo-key" to "demo-secret", settings.credentials(FuturesEnv.DEMO))
        assertFalse(secrets.stored.containsKey("binance_futures_key"))
    }

    @Test fun eachEnvironmentKeepsItsOwnKey() =
        runBlocking {
            val settings = FuturesSettings(FakePrefs(), FakeSecrets(), InMemoryFuturesStore())
            settings.setKey(FuturesEnv.REAL, " real-key ", "real-secret")
            settings.setKey(FuturesEnv.DEMO, "demo-key", "demo-secret")
            assertEquals("real-key" to "real-secret", settings.credentials(FuturesEnv.REAL))
            assertEquals("demo-key" to "demo-secret", settings.credentials())
            settings.setUseTestnet(false, confirmed = true)
            assertEquals("real-key" to "real-secret", settings.credentials())
        }

    @Test fun changingTheInactiveKeyKeepsOpenProposals() =
        runBlocking {
            val store = InMemoryFuturesStore()
            val settings = FuturesSettings(FakePrefs(), FakeSecrets(), store)
            store.saveProposal(proposal())
            settings.setKey(FuturesEnv.REAL, "real-key", "real-secret")
            assertEquals(ProposalStatus.OPEN, store.proposal("p1")!!.status)
            settings.setKey(FuturesEnv.DEMO, "demo-key", "demo-secret")
            assertEquals(ProposalStatus.BLOCKED, store.proposal("p1")!!.status)
        }
}
