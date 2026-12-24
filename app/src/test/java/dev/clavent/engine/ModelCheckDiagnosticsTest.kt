package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The connection test speaks like the engine (OpenCode session header) and says why a provider refused. */
class ModelCheckDiagnosticsTest {
    private fun spec(
        url: String,
        api: String = ProviderSpec.API_CHAT,
    ) = ProviderSpec("p", "P", url, api, listOf("m"))

    @Test
    fun `opencode requests carry a fresh random session id and the app user agent`() {
        val go = spec("https://opencode.ai/inference/go/v1")
        val first = ModelDiscovery.requestHeaders(go, "k")
        val second = ModelDiscovery.requestHeaders(go, "k")

        assertTrue(first.getValue("x-opencode-session").matches(Regex("[0-9a-f]{32}")))
        assertNotEquals(first["x-opencode-session"], second["x-opencode-session"])
        assertTrue(first.getValue("User-Agent").startsWith("clavent/"))
        assertEquals("Bearer k", first["Authorization"])
    }

    @Test
    fun `other providers get no session header and anthropic keys go in x-api-key`() {
        val headers = ModelDiscovery.requestHeaders(spec("https://api.anthropic.com/v1", ProviderSpec.API_ANTHROPIC), "k")

        assertFalse(headers.containsKey("x-opencode-session"))
        assertEquals("k", headers["x-api-key"])
        assertNull(headers["Authorization"])
        assertFalse(ModelDiscovery.requestHeaders(spec("https://api.example.com/v1"), null).containsKey("Authorization"))
    }

    @Test
    fun `an http error keeps its status code and the provider's own reason`() {
        val body = """{"type":"error","error":{"type":"MissingSessionID","message":"Request is missing x-opencode-session"}}"""

        assertEquals(
            ModelCheckResult.Failed(ModelCheckFailure.HTTP, 400, "Request is missing x-opencode-session"),
            ModelDiscovery.failure(400, body, null, "k"),
        )
    }

    @Test
    fun `401 and 403 stay auth failures but say why`() {
        val body = """{"type":"error","error":{"type":"EntitlementError","message":"OpenCode Go subscription required."}}"""

        assertEquals(
            ModelCheckResult.Failed(ModelCheckFailure.AUTH, 403, "OpenCode Go subscription required."),
            ModelDiscovery.failure(403, body, null, "k"),
        )
        assertEquals(ModelCheckResult.Failed(ModelCheckFailure.AUTH, 401, null), ModelDiscovery.failure(401, "not json", null, "k"))
    }

    @Test
    fun `the reason never echoes the key or control characters and stays short`() {
        val body = """{"message":"bad key sk-secret-123\nline two ${"x".repeat(400)}"}"""
        val detail = (ModelDiscovery.failure(400, body, null, "sk-secret-123") as ModelCheckResult.Failed).detail!!

        assertFalse(detail.contains("sk-secret-123"))
        assertFalse(detail.any(Char::isISOControl))
        assertTrue(detail.length <= ModelDiscovery.MAX_DETAIL)
        assertTrue(detail.startsWith("bad key"))
    }

    @Test
    fun `a redirect names the address to use instead`() {
        assertEquals(
            ModelCheckResult.Failed(ModelCheckFailure.REDIRECT, 301, "https://opencode.ai/inference/go/v1/models"),
            ModelDiscovery.failure(301, null, "https://opencode.ai/inference/go/v1/models", "k"),
        )
    }

    @Test
    fun `model lists drop decision and embedding models but keep anthropic model entries`() {
        val openCode =
            """{"data":[{"id":"kimi-k3","type":"chat"},{"id":"jev-1.14","type":"decision"},""" +
                """{"id":"text-embedding-3-small","type":"embedding"},{"id":"glm-5.3"}]}"""
        val anthropic = """{"data":[{"id":"claude-haiku-5-5","type":"model"}]}"""

        assertEquals(listOf("kimi-k3", "glm-5.3"), ModelDiscovery().parseModels(openCode))
        assertEquals(listOf("claude-haiku-5-5"), ModelDiscovery().parseModels(anthropic))
    }
}
