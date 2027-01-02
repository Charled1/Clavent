package dev.clavent.mcp

import dev.clavent.MainActivity
import dev.clavent.policy.AutoPolicy
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * F5/inversion guard (ADR-0065): every registered phone tool must be classified in exactly one of
 * [AutoPolicy.AUTO_OK] / [AutoPolicy.CARD_REQUIRED], so a new tool cannot silently run without asking
 * in Autonomous mode. The scan covers every module's tool definitions (the registry plus the extras
 * KeepAliveService passes in); the Robolectric half checks the live registry the service builds.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ToolRegistryClassificationTest {
    private val classified: Set<String> get() = AutoPolicy.AUTO_OK + AutoPolicy.CARD_REQUIRED

    @Test fun `the two classification sets are disjoint`() {
        assertTrue(
            "overlap: ${AutoPolicy.AUTO_OK intersect AutoPolicy.CARD_REQUIRED}",
            (AutoPolicy.AUTO_OK intersect AutoPolicy.CARD_REQUIRED).isEmpty(),
        )
    }

    @Test fun `every tool defined in any module is classified`() {
        val names = scannedToolNames()
        assertTrue("scan found only ${names.size} tools", names.size > 100)
        // The core's own workbench and web tools go through the engine's gate (DshApprovals), like the older engine's tools of the same names.
        val unclassified = names - classified - setOf("bash", "read", "write", "edit", "glob", "grep", "read_image", "web_search", "web_fetch")
        assertTrue("unclassified tools (add each to AUTO_OK or CARD_REQUIRED): $unclassified", unclassified.isEmpty())
    }

    @Test fun `every tool in the live registry is classified`() {
        val context = RuntimeEnvironment.getApplication()
        val handler = ToolRegistry.handler(context, FakeApprovals())
        val request =
            JsonObject(
                mapOf(
                    "jsonrpc" to JsonPrimitive("2.0"),
                    "id" to JsonPrimitive(1),
                    "method" to JsonPrimitive("tools/list"),
                ),
            )
        val response = runBlocking { handler.handle(request) } as? JsonObject
        val tools = (response?.get("result") as? JsonObject)?.get("tools") as? JsonArray
        val names =
            tools.orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("name")?.let { n -> (n as? JsonPrimitive)?.contentOrNull } }
                .toSet()
        assertTrue("registry listed only ${names.size} tools", names.size > 50)
        val unclassified = names - classified
        assertTrue("unclassified registry tools: $unclassified", unclassified.isEmpty())
    }

    @Test fun `screen_do is registered and tells the model what a step looks like`() {
        val handler = ToolRegistry.handler(RuntimeEnvironment.getApplication(), FakeApprovals())
        val request = Json.parseToJsonElement("""{"jsonrpc":"2.0","id":3,"method":"tools/list"}""")
        val listed = runBlocking { handler.handle(request) } as JsonObject
        val tool =
            listed["result"]!!.jsonObject["tools"]!!.jsonArray.map { it.jsonObject }
                .single { it["name"]!!.jsonPrimitive.content == "screen_do" }
        val step = tool["inputSchema"]!!.jsonObject["properties"]!!.jsonObject["steps"]!!.jsonObject["items"]!!.jsonObject
        assertTrue(step["properties"]!!.jsonObject.keys.containsAll(setOf("action", "target", "value", "expect")))
        assertEquals("write", tool["_meta"]!!.jsonObject["risk"]!!.jsonPrimitive.content)
        // Measured 2026-12-22: looked up on demand it cost a turn, and the model tapped one by one instead.
        assertEquals("loaded from the start", "true", tool["_meta"]!!.jsonObject["entry"]!!.jsonPrimitive.content)
    }

    @Test fun `app_open_screen is registered and navigates through the policy engine`() {
        val context = RuntimeEnvironment.getApplication()
        val handler = ToolRegistry.handler(context, FakeApprovals())

        fun handle(json: String): JsonObject? {
            val request = Json.parseToJsonElement(json)
            return runBlocking { handler.handle(request) } as? JsonObject
        }

        val listed = handle("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        val tools = listed!!["result"]!!.jsonObject["tools"]!!.jsonArray
        val tool =
            tools.map { it.jsonObject }.firstOrNull { it["name"]!!.jsonPrimitive.content == "app_open_screen" }
        assertTrue("app_open_screen is not registered", tool != null)
        val enumValues =
            tool!!["inputSchema"]!!.jsonObject["properties"]!!.jsonObject["screen"]!!.jsonObject["enum"]!!
                .jsonArray.map { it.jsonPrimitive.content }
        assertTrue("diagnostics not in the schema enum: $enumValues", "diagnostics" in enumValues)

        val response =
            handle(
                """{"jsonrpc":"2.0","id":3,"method":"tools/call",""" +
                    """"params":{"name":"app_open_screen","arguments":{"screen":"diagnostics"}}}""",
            )
        assertTrue("call failed: $response", response?.get("error") == null)
        val started = org.robolectric.Shadows.shadowOf(context).nextStartedActivity
        assertEquals(MainActivity::class.java.name, started.component?.className)
        assertEquals("DIAGNOSTICS", started.getStringExtra(MainActivity.EXTRA_TAB))
    }

    private fun scannedToolNames(): Set<String> {
        val root = repoRoot()
        val settings = File(root, "settings.gradle.kts").readText()
        val modules =
            Regex("""include\(([^)]+)\)""")
                .find(settings)
                ?.groupValues
                ?.get(1)
                .orEmpty()
                .split(",")
                .mapNotNull { it.trim().trim('"').removePrefix(":").takeIf { m -> m.isNotEmpty() } }
        val patterns =
            listOf(
                Regex("""override val name\s*=\s*"([a-z][a-z0-9_]*)""""),
                Regex(""":\s*[A-Za-z0-9_]*Tool\(\s*"([a-z][a-z0-9_]*)""""),
                Regex(""":\s*FileTool\([\s\S]{0,120}?"([a-z][a-z0-9_]*)""""),
                // SimpleTool(name = "...") subclass definitions (the current tool style).
                Regex("""SimpleTool\(\s*name\s*=\s*"([a-z][a-z0-9_]*)""""),
            )
        return modules.flatMap { module -> toolNamesIn(File(File(root, module), "src/main"), patterns) }.toSet()
    }

    private fun toolNamesIn(
        dir: File,
        patterns: List<Regex>,
    ): Set<String> {
        if (!dir.isDirectory) return emptySet()
        return dir.walkTopDown()
            .filter { it.extension == "kt" }
            .flatMap { file ->
                val text = file.readText()
                patterns.flatMap { pattern -> pattern.findAll(text).map { it.groupValues[1] } }
            }.toSet()
    }

    private fun repoRoot(): File {
        val up = File("..").canonicalFile
        return if (File(up, "settings.gradle.kts").isFile) up else File(".").canonicalFile
    }

    /**
     * The live half above builds the default registry only; the tools KeepAliveService adds as
     * extras (budget, connectors, mini-apps, tasks, workspace, health, explicit memory) reach the
     * classification check solely through the source scan. Pin one scanned name per extras factory
     * so a scan pattern that stops matching a factory fails here instead of letting its tools
     * slip classification unnoticed.
     */
    @Test fun `the source scan reaches every extras factory`() {
        val names = scannedToolNames()
        val extras =
            setOf(
                "budget_add",
                "connector_save",
                "miniapp_install",
                "task_create",
                "workspace_status",
                "health_record",
                "memory_save",
            )
        assertTrue("scan missed extras tools: ${extras - names}", names.containsAll(extras))
    }
}
