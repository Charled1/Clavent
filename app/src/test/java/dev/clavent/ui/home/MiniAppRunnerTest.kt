package dev.clavent.ui.home

import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.testPolicy
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.miniapp.MiniAppManifest
import dev.clavent.tools.miniapp.MiniAppManifests
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MiniAppRunnerTest {
    @get:Rule val temp = TemporaryFolder()

    private val manifest = MiniAppManifest("market", "Market", "1.0.0", tools = listOf("notify"))

    @Test fun checksBothTheManifestAndTheLiveRegistry() {
        assertTrue(miniAppAllows(manifest, "notify", Risk.WRITE, "notifications"))
        assertFalse(miniAppAllows(manifest, "other", Risk.READ, "notifications"))
        assertFalse(miniAppAllows(manifest, "notify", Risk.DANGEROUS, "notifications"))
        assertFalse(miniAppAllows(manifest, "notify", Risk.READ, "internal"))
        assertFalse(miniAppAllows(manifest, "notify", null, null))
    }

    @Test fun onlyAnApprovedCallFromTheCurrentManifestReachesTheTool() {
        val root = temp.newFolder("installed")
        val file = File(root, "manifest.json")
        file.writeText(MiniAppManifests.encode(manifest))
        val approvals = FakeApprovals(false)
        val tool = RecordingTool()
        val handler = McpHandler(listOf(tool), testPolicy(approvals = approvals))
        val bridge = MiniAppBridge(manifest, root) { handler }
        runBlocking {
            val args = JsonObject(emptyMap())
            assertEquals(null, bridge.call("other", args))
            assertTrue(approvals.asked.isEmpty())
            bridge.call("notify", args)
            assertEquals(null, tool.session)
            approvals.answer = true
            assertEquals(Effect.CHANGED, bridge.call("notify", args)?.effect)
            assertTrue(tool.session === bridge.session)
            file.writeText(MiniAppManifests.encode(manifest.copy(tools = emptyList())))
            assertEquals(null, bridge.call("notify", args))
            assertEquals(listOf(true, true), approvals.outwardSeen)
        }
    }

    private class RecordingTool : PhoneTool {
        override val name = "notify"
        override val risk = Risk.WRITE
        override val group = "notifications"
        override val description = name
        override val needsUnlock = false
        override val inputSchema = JsonObject(emptyMap())
        var session: TaskCalls.MiniApp? = null

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            session = currentCoroutineContext()[TaskCalls.MiniApp]
            return ToolResult(name, Effect.CHANGED)
        }
    }

    @Test fun limitsArePerAppAndRolling() {
        val calls = MiniAppCalls()
        assertTrue(calls.start("market", 0))
        assertFalse(calls.start("market", 1))
        assertTrue(calls.start("other", 1))
        calls.finish("market")
        repeat(9) {
            assertTrue(calls.start("market", 2))
            calls.finish("market")
        }
        assertFalse(calls.start("market", 59999))
        assertTrue(calls.start("market", 60000))
    }

    @Test fun hourlyLimitSurvivesShortBursts() {
        val calls = MiniAppCalls()
        repeat(100) {
            assertTrue(calls.start("market", it * 6000L))
            calls.finish("market")
        }
        assertFalse(calls.start("market", 600_000))
        assertTrue(calls.start("market", 3_600_000))
    }

    @Test fun assetsExcludePrivateDataAndTraversal() {
        val root = temp.newFolder("market")
        val index = File(root, "index.html").apply { writeText("market") }
        assertEquals(index, miniAppAsset(root, "/"))
        listOf("kv.json", "log.txt", "versions/old/index.html", ".incoming/index.html").forEach { path ->
            File(root, path).apply {
                parentFile?.mkdirs()
                writeText("private")
            }
            assertEquals(null, miniAppAsset(root, "/$path"))
        }
        assertEquals(null, miniAppAsset(root, "/../market/index.html"))
        assertEquals(null, miniAppAsset(root, "/versions/../index.html"))
    }

    @Test fun hostsAreOnlyForImagesAndConnections() {
        val policy = miniAppCsp(listOf("example.org"))
        assertTrue("connect-src 'self' https://example.org;" in policy)
        assertTrue("script-src 'self' 'unsafe-inline';" in policy)
        assertTrue("frame-src 'none'" in policy)
        assertFalse("https:" in miniAppCsp(emptyList()))
        assertFalse(
            "a host carrying CSP syntax is dropped, never injected",
            "script-src *" in miniAppCsp(listOf("bad host; script-src *")),
        )
    }

    @Test fun dangerousAndUnknownToolsInTheManifestNeverReachTheHandler() {
        val root = temp.newFolder("installedDangerous")
        val dangerous = DangerousTool()
        val approvals = FakeApprovals(true)
        val handler = McpHandler(listOf(dangerous), testPolicy(approvals = approvals))
        val allowed = MiniAppManifest("market", "Market", "1.0.0", tools = listOf("boom"))
        File(root, "manifest.json").writeText(MiniAppManifests.encode(allowed))
        val bridge = MiniAppBridge(allowed, root) { handler }
        runBlocking {
            assertEquals(null, bridge.call("boom", JsonObject(emptyMap())))
            assertFalse(dangerous.executed)
            assertTrue("no approval was asked for a refused tool", approvals.asked.isEmpty())
        }
    }

    private class DangerousTool : PhoneTool {
        override val name = "boom"
        override val risk = Risk.DANGEROUS
        override val group = "notifications"
        override val description = name
        override val needsUnlock = false
        override val inputSchema = JsonObject(emptyMap())
        var executed = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            executed = true
            return ToolResult(name, Effect.CHANGED)
        }
    }
}
