package dev.clavent.settings

import dev.clavent.engine.ModelLimits
import dev.clavent.engine.ModelProfile
import dev.clavent.engine.ProviderCatalog
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Cold start (perf report #3): asking "is a key saved?" runs during composition and the setup-wizard
 * decision on the main thread, so it must never decrypt (Android Keystore). Presence is enough there;
 * decryptability is proven when the engine actually launches with the keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class DshProvidersHasKeyTest {
    private class FakeSecrets(
        val stored: MutableMap<String, String> = mutableMapOf(),
    ) : ProviderSecrets {
        var gets = 0

        override fun get(name: String): String? {
            gets++
            return stored[name]
        }

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value.isNullOrBlank()) stored.remove(name) else stored[name] = value
        }

        override fun has(name: String): Boolean = stored.containsKey(name)
    }

    private fun providers(secrets: FakeSecrets): DshProviders {
        return DshProviders(RuntimeEnvironment.getApplication(), secrets)
    }

    @Test fun hasKeyIsPresenceOnlyAndNeverDecrypts() {
        val secrets = FakeSecrets(mutableMapOf(ProviderCatalog.keyName("deepseek") to "sk-test"))
        val providers = providers(secrets)
        assertTrue(providers.hasKey("deepseek"))
        assertEquals(0, secrets.gets)
    }

    @Test fun hasKeyStaysFalseWithoutDecryptingWhenNothingIsStored() {
        val secrets = FakeSecrets()
        val providers = providers(secrets)
        assertFalse(providers.hasKey("deepseek"))
        assertEquals(0, secrets.gets)
    }

    @Test fun keyStillDecryptsOnDemand() {
        val secrets = FakeSecrets(mutableMapOf(ProviderCatalog.keyName("deepseek") to "sk-test"))
        val providers = providers(secrets)
        assertEquals("sk-test", providers.key("deepseek"))
        assertEquals(1, secrets.gets)
    }

    @Test fun onlyConfiguredModelLimitsSurviveReloadAndRemovedLimitsDisappear() {
        val secrets = FakeSecrets()
        val id = "deepseek-api"
        val source = providers(secrets)
        source.saveModels(id, listOf("small", "unknown"))
        val profile = ModelProfile(contextTokens = 8192, outputTokens = 512)
        source.profiles.scanned(id, mapOf("small" to profile, "extra" to profile))
        val reloaded = providers(secrets)
        val tasks = dev.clavent.engine.engineProviders(RuntimeEnvironment.getApplication(), reloaded)

        fun limits() = tasks.engineProviders().single { it.id == id }.limitsByModel
        assertEquals(mapOf("small" to ModelLimits(8192, 512)), limits())
        reloaded.profiles.scanned(id, mapOf("small" to ModelProfile()))
        assertTrue(limits().isEmpty())
        assertTrue(providers(secrets).engineProviders().single { it.id == id }.limitsByModel.isEmpty())
    }

    @Test fun modelVisionSurvivesReloadAndRefresh() {
        val secrets = FakeSecrets()
        val id = "deepseek-api"
        val models = listOf("hydrojen")
        providers(secrets).saveModels(id, models, mapOf("hydrojen" to true))
        val reloaded = providers(secrets)
        assertEquals(true, reloaded.engineProviders().single { it.id == id }.visionByModel["hydrojen"])
        reloaded.saveModels(id, models)
        assertTrue(providers(secrets).engineProviders().single { it.id == id }.visionByModel.isEmpty())
    }
}
