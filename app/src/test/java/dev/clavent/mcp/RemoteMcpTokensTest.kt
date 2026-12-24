package dev.clavent.mcp

import dev.clavent.engine.AppLayerPatch
import dev.clavent.engine.EngineEnv
import dev.clavent.settings.ProviderSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** Optional keys for remote MCP servers reach the engine only through its env (plan 2026-11-27-mcp-skills Task 2). */
class RemoteMcpTokensTest {
    class MapSecrets(val map: MutableMap<String, String> = mutableMapOf()) : ProviderSecrets {
        override fun get(name: String) = map[name]

        override fun put(
            name: String,
            value: String?,
        ) {
            if (value == null) map.remove(name) else map[name] = value
        }

        override fun has(name: String) = name in map
    }

    @Test fun `env names are distinct per id`() {
        assertNotEquals(mcpTokenEnvName("a-b"), mcpTokenEnvName("a_b"))
        assertEquals("DSH_MCP_DOCS_AUTHORIZATION", mcpTokenEnvName("docs"))
        assertEquals("DSH_MCP_A_2D_B_AUTHORIZATION", mcpTokenEnvName("a-b"))
        assertEquals("DSH_MCP_A_5F_B_AUTHORIZATION", mcpTokenEnvName("a_b"))
    }

    @Test fun `env names are lossless for non-ASCII ids (G0 S4)`() {
        // U+015F truncated to one byte used to collide with a literal underscore.
        assertNotEquals(mcpTokenEnvName("ş"), mcpTokenEnvName("_"))
        assertEquals("DSH_MCP__C5__9F__AUTHORIZATION", mcpTokenEnvName("ş"))
        // A surrogate pair must not collide with the two single-byte chars it used to truncate to.
        assertNotEquals(mcpTokenEnvName("😀"), mcpTokenEnvName("=\u0000"))
    }

    @Test fun `env names use only env-safe characters and stay distinct`() {
        val ids = listOf("docs", "a-b", "a_b", "şirket", "aşı", "a_i", "sunucu 1", "mcp.v2", "a/b", "😀", "x")
        val names = ids.map(::mcpTokenEnvName)
        names.forEach { name -> assertTrue("$name must be env-safe", name.matches(Regex("[A-Z0-9_]+"))) }
        assertEquals(ids.size, names.toSet().size)
    }

    @Test fun `forServers skips disabled and keyless servers`() {
        val t = RemoteMcpTokens(MapSecrets())
        t.put("docs", "k1")
        t.put("off", "k2")
        t.put("blank", "  ")
        val servers =
            listOf(
                RemoteMcpServer("docs", "Docs", "https://a.example/mcp"),
                RemoteMcpServer("off", "Off", "https://b.example/mcp", enabled = false),
                RemoteMcpServer("plain", "Plain", "https://c.example/mcp"),
                RemoteMcpServer("blank", "Blank", "https://d.example/mcp"),
            )
        assertEquals(mapOf("docs" to "k1"), t.forServers(servers))
        assertFalse(t.has("blank"))
    }

    @Test fun `key never enters the yaml`() {
        val out =
            AppLayerPatch.render(
                emptyList(),
                "http://127.0.0.1:1/mcp",
                listOf(RemoteMcpServer("docs", "Docs", "https://a.example/mcp"), RemoteMcpServer("plain", "Plain", "https://c.example/mcp")),
                keyed = setOf("docs"),
            )
        val docs = out.substringAfter("id: mcp-docs").substringBefore("- insert:")
        assertTrue(docs.contains("Authorization: !!js \"process.env.DSH_MCP_DOCS_AUTHORIZATION\""))
        assertFalse(out.substringAfter("id: mcp-plain").contains("headers:"))
        assertFalse(out.contains("s3cr3t"))
    }

    @Test fun `env carries the bearer value`() {
        val d = Files.createTempDirectory("env").toFile()
        val e = EngineEnv.env(d, d, d, "UTC", "en", "tok", emptyMap(), mcpTokens = mapOf("docs" to "s3cr3t"))
        assertEquals("Bearer s3cr3t", e["DSH_MCP_DOCS_AUTHORIZATION"])
    }
}
