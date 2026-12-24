package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The add-provider page fills name, id and API format from the address so the user types URL and key only. */
class ProviderDraftTest {
    @Test
    fun `name comes from the address host without www api or the domain suffix`() {
        assertEquals("Opencode", ProviderDraft.suggestName("https://opencode.ai/inference/go/v1"))
        assertEquals("Openrouter", ProviderDraft.suggestName("https://openrouter.ai/api/v1"))
        assertEquals("Deepinfra", ProviderDraft.suggestName("https://api.deepinfra.com/v1/openai"))
        assertEquals("10.0.0.5", ProviderDraft.suggestName("http://10.0.0.5:1234/v1"))
        assertNull(ProviderDraft.suggestName("not a url"))
    }

    @Test
    fun `id is a valid slug of the name and avoids ids already taken`() {
        assertEquals("opencode", ProviderDraft.suggestId("Opencode", emptySet()))
        assertEquals("opencode-2", ProviderDraft.suggestId("Opencode", setOf("opencode")))
        assertEquals("my-local-llm", ProviderDraft.suggestId("My Local LLM!", emptySet()))
        assertEquals("10-0-0-5", ProviderDraft.suggestId("10.0.0.5", emptySet()))
        assertEquals("cag-sirketi", ProviderDraft.suggestId("Çağ Şirketi", emptySet()))
        assertEquals("provider", ProviderDraft.suggestId("日本", emptySet()))
    }

    @Test
    fun `api format follows the address`() {
        assertEquals(ProviderSpec.API_ANTHROPIC, ProviderDraft.suggestApi("https://api.anthropic.com/v1"))
        assertEquals(ProviderSpec.API_CHAT, ProviderDraft.suggestApi("https://opencode.ai/inference/go/v1"))
    }

    /** G1/D4: whether a key is required must follow the endpoint, never the typed key's blankness. */
    @Test
    fun `key requirement follows the endpoint`() {
        assertTrue(ProviderDraft.suggestRequiresKey("https://api.deepseek.com/v1"))
        assertTrue(ProviderDraft.suggestRequiresKey("https://openrouter.ai/api/v1"))
        assertTrue(ProviderDraft.suggestRequiresKey("https://opencode.ai/inference/go/v1"))
        assertTrue(ProviderDraft.suggestRequiresKey("http://172.32.0.1:8080/v1"))
        assertTrue(ProviderDraft.suggestRequiresKey("not a url"))
        assertTrue(ProviderDraft.suggestRequiresKey(""))
    }

    @Test
    fun `local and LAN endpoints do not require a key`() {
        assertFalse(ProviderDraft.suggestRequiresKey("http://localhost:11434/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://127.0.0.1:1234/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://[::1]:8080/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://10.0.0.5:1234/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://10.0.0.2:8080/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://172.16.0.9:8080/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://172.31.255.1:8080/v1"))
        assertFalse(ProviderDraft.suggestRequiresKey("http://macbook.local:11434/v1"))
    }

    @Test
    fun `a pasted address loses spaces and a trailing endpoint path`() {
        assertEquals("https://opencode.ai/inference/go/v1", ProviderDraft.cleanUrl("  https://opencode.ai/inference/go/v1/chat/completions "))
        assertEquals("https://opencode.ai/inference/go/v1", ProviderDraft.cleanUrl("https://opencode.ai/inference/go/v1/models/"))
        assertEquals("https://api.example.com/v1", ProviderDraft.cleanUrl("https://api.example.com/v1/"))
    }
}
