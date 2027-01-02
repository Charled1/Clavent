package dev.clavent.decision

import dev.clavent.engine.ProviderCatalog
import dev.clavent.engine.ProviderSpec
import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Config, switches and connector choice (plan 2026-11-27-decision-model Task 2). */
class DecisionConfigTest {
    private class MapSecrets(val map: MutableMap<String, String> = mutableMapOf()) : ProviderSecrets {
        override fun get(name: String) = map[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) map.remove(name) else map[name] = value
        }

        override fun has(name: String) = name in map
    }

    private val providers = ProviderCatalog.BUILT_IN

    @Test
    fun `off by default and switches follow the master`() {
        assertFalse(DecisionConfig().on(Decision.FILTER))
        val on = DecisionConfig(enabled = true)
        (Decision.entries - Decision.CHAIN).forEach { assertTrue(it.name, on.on(it)) }
        // The chain comes switched off until it passed its bar on a phone.
        assertFalse(on.on(Decision.CHAIN))
        assertTrue(on.copy(chain = true).on(Decision.CHAIN))
        assertFalse(on.copy(intent = false).on(Decision.INTENT))
    }

    @Test
    fun `decider is null when disabled or a required key is missing`() {
        val secrets = MapSecrets()
        assertNull(deciderFor(DecisionConfig(), secrets, providers))
        assertNull(deciderFor(DecisionConfig(enabled = true), secrets, providers))
        secrets.map[ProviderSecrets.JEV_KEY] = "k"
        assertTrue(deciderFor(DecisionConfig(enabled = true), secrets, providers) is SystemOneDecider)
        assertNull(deciderFor(DecisionConfig(enabled = true, service = DecisionService.OPENROUTER), secrets, providers))
        secrets.map[ProviderSecrets.DECISION_OPENROUTER_KEY] = "o"
        assertNotNull(deciderFor(DecisionConfig(enabled = true, service = DecisionService.OPENROUTER), secrets, providers))
    }

    @Test
    fun `custom url must be https unless on the local network`() {
        val c = DecisionConfig(enabled = true, service = DecisionService.CUSTOM_SYSTEM_ONE)
        val s = MapSecrets()
        assertNull(deciderFor(c.copy(customUrl = "http://example.com/x"), s, providers))
        assertNull(deciderFor(c.copy(customUrl = ""), s, providers))
        assertNotNull(deciderFor(c.copy(customUrl = "http://10.0.0.5/x"), s, providers))
        assertNotNull(deciderFor(c.copy(customUrl = "http://localhost:8080/x"), s, providers))
        assertNotNull(deciderFor(c.copy(customUrl = "https://example.com/x"), s, providers))
    }

    @Test
    fun `chat model uses the provider's own key`() {
        val c = DecisionConfig(enabled = true, service = DecisionService.CHAT_MODEL, chatProvider = "openai", chatModel = "gpt-4.1-mini")
        val s = MapSecrets()
        assertNull(deciderFor(c, s, providers))
        s.map[ProviderCatalog.keyName("openai")] = "sk"
        assertTrue(deciderFor(c, s, providers) is ChatDecider)
        assertNull(deciderFor(c.copy(chatProvider = "nope"), s, providers))
        val open =
            ProviderSpec(
                "local",
                "Local",
                "http://10.0.0.2:11434/v1",
                ProviderSpec.API_CHAT,
                listOf("m"),
                requiresKey = false,
            )
        assertNotNull(deciderFor(c.copy(chatProvider = "local", chatModel = "m"), MapSecrets(), providers + open))
    }

    @Test
    fun `old automatic-model strings are gone`() {
        listOf("values", "values-tr").forEach {
            assertFalse(File("src/main/res/$it/strings_settings.xml").readText().contains("set_auto_model"))
        }
    }
}
