package dev.clavent.engine

import dev.clavent.mcp.PauseGate
import dev.clavent.mcp.RemoteMcpKind
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.RunDeadline
import dev.clavent.policy.ApprovalCenter
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLayerPatchTest {
    private val kimi = Provider("kimi", "Kimi", "https://api.moonshot.cn/v1/", "openai-chat-completions", listOf("kimi-k3"), true)
    private val url = "http://127.0.0.1:8765/mcp"

    @Test fun patchContainsNoSecret() {
        val out = AppLayerPatch.render(listOf(kimi), url)
        assertTrue(out.contains("\"apiKeyEnv\":\"DSH_ANDROID_KEY_KIMI\""))
        assertTrue(out.contains("\"baseURL\":\"https://api.moonshot.cn/v1\""))
        assertFalse(out.contains("tok123"))
        assertFalse(out.contains("sk-secret-value"))
        assertFalse(out.contains("Bearer"))
    }

    @Test fun phoneMcpRowUsesEnvHeader() {
        val out = AppLayerPatch.render(emptyList(), url)
        assertTrue(out.contains("id: mcp-phone"))
        assertTrue(out.contains("name: '@deepseek-ai/dsh-mcp-client'"))
        assertTrue(out.contains("url: \"$url\""))
        assertTrue(out.contains("Authorization: !!js \"process.env.DSH_MCP_PHONE_AUTHORIZATION\""))
    }

    /** F2 (ADR-0065): without a verified phone-mcp endpoint the patch carries no phone server row at all. */
    @Test fun noPhoneUrlMeansNoPhoneRow() {
        val out = AppLayerPatch.render(listOf(kimi), null)
        assertFalse(out.contains("mcp-phone"))
        assertFalse(out.contains("DSH_MCP_PHONE_AUTHORIZATION"))
        assertTrue(out.contains("\"apiKeyEnv\":\"DSH_ANDROID_KEY_KIMI\""))
    }

    /** D.14: a phone call may wait for a pause (10 min), an approval (1 min) and its own asked wait; dsh's 60 s default would cut it. */
    @Test fun phoneToolCallsOutliveAPauseOnly() {
        val remote = RemoteMcpServer("docs", "Docs", "https://mcp.example.com/mcp")
        val out = AppLayerPatch.render(emptyList(), url, listOf(remote))
        val phone = out.substringAfter("id: mcp-phone").substringBefore("id: mcp-docs")
        // The longest wait a phone tool may be asked for (notification wait, 30 min) plus its run margin must fit too.
        assertTrue(phone, phone.contains("toolCallTimeoutMs: 2550000"))
        val longest =
            RunDeadline.limitFor(
                kotlinx.serialization.json.buildJsonObject {
                    put("timeoutMs", JsonPrimitive(RunDeadline.MAX_WAIT_MS))
                },
                RunDeadline.LIMIT_MS,
            )
        assertTrue(AppLayerPatch.PHONE_TOOL_CALL_TIMEOUT_MS > PauseGate.MAX_PAUSE_MS + longest + ApprovalCenter.TIMEOUT_MS)
        assertFalse(out.substringAfter("id: mcp-docs").contains("toolCallTimeoutMs"))
    }

    @Test fun keyedProviderWithoutAKeyIsOmitted() {
        val bare = Provider("empty", "Empty", "https://x.example/v1", "openai-chat-completions", listOf("m"), false)
        val out = AppLayerPatch.render(listOf(bare), url)
        assertFalse(out.contains("llm-service-lite"))
        assertFalse(out.contains("empty"))
    }

    @Test fun visionProviderDeclaresImageModality() {
        val vision =
            Provider(
                "vision",
                "Vision",
                "https://x.example/v1",
                "openai-chat-completions",
                listOf("v1"),
                true,
                requiresKey = true,
                vision = true,
            )
        val out = AppLayerPatch.render(listOf(vision), url)
        assertTrue(out.contains("\"modalities\":[\"text\",\"image\"]"))
    }

    @Test fun remoteMcpRowsAreGeneratedWithoutCredentials() {
        val remote = RemoteMcpServer("docs", "Docs", "https://mcp.example.com/mcp")
        val out = AppLayerPatch.render(emptyList(), url, listOf(remote))
        assertTrue(out.contains("id: mcp-docs"))
        assertTrue(out.contains("serverName: \"docs\""))
        assertTrue(out.contains("transport: streamable-http"))
        assertTrue(out.contains("url: \"https://mcp.example.com/mcp\""))
        assertFalse(out.substringAfter("id: mcp-docs").contains("headers:"))
    }

    @Test fun openEndpointWithModelsHasNoApiKeyEnv() {
        val ollama =
            Provider(
                "ollama",
                "Ollama",
                "http://10.0.0.5:11434/v1",
                "openai-responses",
                listOf("qwen"),
                false,
                requiresKey = false,
            )
        val out = AppLayerPatch.render(listOf(ollama), url)
        assertTrue(out.contains("llm-service-lite"))
        assertFalse(out.contains("apiKeyEnv"))
        assertFalse(out.contains("includeUsage"))
    }

    @Test fun openCodeRouteSendsTheSessionHeaderItsGatewayRequires() {
        // OpenCode Go rejects requests without x-opencode-session ("cannot be routed efficiently"), seen on the phone.
        val go =
            Provider("opencode-go", "OpenCode Go", "https://opencode.ai/inference/go/v1", "openai-chat-completions", listOf("glm"), true)
        val out = AppLayerPatch.render(listOf(go, kimi), url)
        assertTrue(out.contains("\"opencode-go\":{"))
        assertTrue(out.contains("\"sessionHeader\":\"x-opencode-session\""))
        // Only the OpenCode route: other providers get no extra header.
        assertTrue(out.split("\"sessionHeader\"").size == 2)
    }

    @Test fun enabledLocalServerGetsARemoteRowAndADisabledOneDoesNot() {
        val local =
            RemoteMcpServer(
                "termux",
                "Termux",
                "http://127.0.0.1:8800/mcp",
                kind = RemoteMcpKind.LOCAL,
            )
        val on = AppLayerPatch.render(emptyList(), url, listOf(local), keyed = setOf("termux"))
        assertTrue(on.contains("id: mcp-termux"))
        assertTrue(on.contains("serverName: \"termux\""))
        assertTrue(on.contains("url: \"http://127.0.0.1:8800/mcp\""))
        assertTrue(on.contains("process.env.DSH_MCP_TERMUX_AUTHORIZATION"))
        assertTrue(on.substringAfter("id: mcp-termux").contains("failOnStartupError: false"))
        val off = AppLayerPatch.render(emptyList(), url, listOf(local.copy(enabled = false)))
        assertFalse(off.contains("mcp-termux"))
        assertFalse(off.contains("8800"))
    }

    @Test fun lookalikeHostDoesNotGetTheOpenCodeHeader() {
        val fake =
            Provider("fake", "Fake", "https://opencode.ai.evil.example/v1", "openai-chat-completions", listOf("m"), true)
        assertFalse(AppLayerPatch.render(listOf(fake), url).contains("sessionHeader"))
    }
}
