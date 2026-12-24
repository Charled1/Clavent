package dev.clavent.agents

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * ADR-0031: external CLI agents (jcode, Qwen, OpenCode…) are out of the product UI and the tool list.
 * A merge brought them back once (a776b8a); this guard keeps them out.
 */
class DshOnlyScanTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    @Test fun `agent tools are not registered`() {
        assertFalse(src("keepalive/KeepAliveService.kt").contains("agentTools("))
    }

    @Test fun `settings has no external agent section`() {
        val s = src("ui/SettingsScreen.kt")
        assertFalse(s.contains("AgentsSection"))
        assertFalse(s.contains("AgentRegistry.PRESETS"))
    }
}
