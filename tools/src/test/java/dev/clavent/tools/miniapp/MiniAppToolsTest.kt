package dev.clavent.tools.miniapp

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import dev.clavent.runtime.McpUrls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.nio.file.Files

/** miniapp_* agent tools (ADR-0061): risks, outward network installs, summaries, untrusted reads. */
class MiniAppToolsTest {
    private val base = Files.createTempDirectory("miniapp-tools").toFile()
    private val appsRoot = File(base, "apps")
    private val workspaceApps = File(base, "home/workspace/apps")
    private val resolver =
        McpUrls.HostResolver { listOf(InetAddress.getByName("93.184.215.14")) }
    private val store = MiniAppStore(appsRoot, workspaceApps, resolver)

    private fun fakeTool(
        name: String,
        risk: Risk,
        group: String = "fake",
    ): PhoneTool = object : SimpleTool(name = name, group = group, risk = risk, description = "fake") {}

    private class RecordingContext(var answer: Boolean = true) : ToolContext {
        val outwardSeen = mutableListOf<Boolean>()
        val requests = mutableListOf<Pair<String, String>>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            requests += title to detail
            outwardSeen += currentCoroutineContext()[TaskCalls.Outward] != null
            return answer
        }
    }

    private val ctx = RecordingContext()
    private lateinit var tools: Map<String, PhoneTool>

    @Before fun setUp() {
        workspaceApps.mkdirs()
        val registry =
            mapOf(
                "notif_read" to fakeTool("notif_read", Risk.READ, "notify"),
                "notify" to fakeTool("notify", Risk.WRITE, "notify"),
                "send_sms" to fakeTool("send_sms", Risk.SENSITIVE, "comms"),
            )
        tools =
            miniappTools(store, { registry[it] }) { res, arg -> "S$res:${arg.orEmpty()}" }
                .associateBy { it.name }
    }

    private fun manifestJson(
        version: String = "1.0.0",
        tools: List<String> = listOf("notif_read"),
        hosts: List<String> = emptyList(),
    ): String {
        val toolsJson = tools.joinToString(",") { "\"$it\"" }
        val networkJson =
            if (hosts.isEmpty()) {
                ""
            } else {
                ",\"network\":{\"hosts\":[${hosts.joinToString(",") { "\"$it\"" }}]}"
            }
        return "{\"id\":\"fatura\",\"name\":\"Fatura Takip\",\"version\":\"$version\"," +
            "\"tools\":[$toolsJson]$networkJson}"
    }

    private fun writeSource(
        folder: String = "fatura",
        manifest: String = manifestJson(),
    ) {
        val dir = File(workspaceApps, folder)
        dir.mkdirs()
        File(dir, "manifest.json").writeText(manifest)
        File(dir, "index.html").writeText("<html>fatura</html>")
    }

    private fun execute(
        name: String,
        args: JsonObject,
        context: ToolContext = ctx,
    ): ToolResult = runBlocking { tools.getValue(name).execute(args, context) }

    private fun installArgs(
        name: String = "fatura",
        source: String = "fatura",
        expectedVersion: String? = null,
    ): JsonObject =
        buildJsonObject {
            put("name", name)
            put("source", source)
            expectedVersion?.let { put("expectedVersion", it) }
        }

    private fun installTool() = execute("miniapp_install", installArgs())

    @Test fun `risks and group follow the ADR table`() {
        assertEquals(Risk.READ, tools.getValue("miniapp_list").risk)
        assertEquals(Risk.READ, tools.getValue("miniapp_inspect").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("miniapp_install").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("miniapp_rollback").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("miniapp_delete").risk)
        assertEquals(Risk.READ, tools.getValue("miniapp_logs").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("miniapp_storage_clear").risk)
        assertEquals(Risk.READ, tools.getValue("miniapp_kv_get").risk)
        assertEquals(Risk.WRITE, tools.getValue("miniapp_kv_set").risk)
        assertTrue(tools.values.all { it.group == "miniapp" })
        assertEquals(11, tools.size)
    }

    @Test fun `install without network hosts asks nothing extra and installs`() {
        writeSource()
        val result = installTool()
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(ctx.requests.isEmpty())
        assertTrue(File(appsRoot, "fatura/index.html").isFile)
        assertTrue(result.text.contains("Fatura Takip"))
    }

    @Test fun `install with network hosts asks through the outward path`() {
        writeSource(manifest = manifestJson(hosts = listOf("api.example.com")))
        val result = installTool()
        assertEquals(Effect.CHANGED, result.effect)
        assertEquals(listOf(true), ctx.outwardSeen)
        assertEquals(1, ctx.requests.size)
        assertTrue(ctx.requests.single().second.contains("api.example.com"))
    }

    @Test fun `a declined outward network ask installs nothing`() {
        val denying = RecordingContext(answer = false)
        writeSource(manifest = manifestJson(hosts = listOf("api.example.com")))
        val result = execute("miniapp_install", installArgs(), denying)
        assertEquals(Effect.NEEDS_USER, result.effect)
        assertFalse(File(appsRoot, "fatura").exists())
    }

    @Test fun `install summary shows the app name tool groups and hosts`() {
        writeSource(
            manifest =
                manifestJson(
                    tools = listOf("notif_read", "notify"),
                    hosts = listOf("api.example.com"),
                ),
        )
        val summary = tools.getValue("miniapp_install").summarize(installArgs())
        assertTrue(summary.contains("Fatura Takip"))
        assertTrue(summary.contains("notif_read"))
        assertTrue(summary.contains("Değiştirir"))
        assertTrue(summary.contains("notify"))
        assertTrue(summary.contains("Dışarı gönderir"))
        assertTrue(summary.contains("api.example.com"))
    }

    @Test fun `install summary never throws on a missing source`() {
        val summary = tools.getValue("miniapp_install").summarize(installArgs(source = "yok"))
        assertTrue(summary.contains("miniapp_install"))
    }

    @Test fun `install with an unknown manifest tool fails and installs nothing`() {
        writeSource(manifest = manifestJson(tools = listOf("no_such_tool")))
        val result = installTool()
        assertEquals(Effect.FAILED, result.effect)
        assertFalse(File(appsRoot, "fatura").exists())
    }

    @Test fun `install with a traversal name fails before any path use`() {
        val result = execute("miniapp_install", installArgs(name = "../x", source = "fatura"))
        assertEquals(Effect.FAILED, result.effect)
    }

    @Test fun `list shows the installed app and inspect shows versions`() {
        writeSource()
        installTool()
        val listing = execute("miniapp_list", JsonObject(emptyMap()))
        assertEquals(Effect.NO_CHANGE, listing.effect)
        assertTrue(listing.text.contains("fatura"))
        assertTrue(listing.text.contains("Fatura Takip"))
        assertTrue(listing.text.contains("<untrusted"))
        val inspected =
            execute("miniapp_inspect", buildJsonObject { put("name", "fatura") })
        assertTrue(inspected.text.contains("1.0.0"))
        assertTrue(inspected.text.contains("<untrusted"))
    }

    @Test fun `update then rollback through the tools`() {
        writeSource()
        installTool()
        writeSource(manifest = manifestJson(version = "1.1.0"))
        assertEquals(Effect.CHANGED, installTool().effect)
        val rolled =
            execute(
                "miniapp_rollback",
                buildJsonObject {
                    put("name", "fatura")
                    put("version", "1.0.0")
                },
            )
        assertEquals(Effect.CHANGED, rolled.effect)
        val inspected = execute("miniapp_inspect", buildJsonObject { put("name", "fatura") })
        assertTrue(inspected.text.contains("1.0.0"))
    }

    @Test fun `kv set and get round trip and get is untrusted`() {
        writeSource()
        installTool()
        val set =
            execute(
                "miniapp_kv_set",
                buildJsonObject {
                    put("name", "fatura")
                    put("key", "usul")
                    put("value", "sessiz")
                },
            )
        assertEquals(Effect.CHANGED, set.effect)
        val get =
            execute(
                "miniapp_kv_get",
                buildJsonObject {
                    put("name", "fatura")
                    put("key", "usul")
                },
            )
        assertEquals(Effect.NO_CHANGE, get.effect)
        assertTrue(get.text.contains("<untrusted"))
        assertTrue(get.text.contains("sessiz"))
        val missing =
            execute(
                "miniapp_kv_get",
                buildJsonObject {
                    put("name", "fatura")
                    put("key", "yok")
                },
            )
        assertEquals(Effect.FAILED, missing.effect)
    }

    @Test fun `logs are wrapped untrusted and limited to the last lines`() {
        writeSource()
        installTool()
        store.data.appendLog("fatura", "bir")
        store.data.appendLog("fatura", "iki")
        val logs =
            execute(
                "miniapp_logs",
                buildJsonObject {
                    put("name", "fatura")
                    put("lines", 1)
                },
            )
        assertTrue(logs.text.contains("<untrusted"))
        assertTrue(logs.text.contains("iki"))
        assertFalse(logs.text.contains("bir"))
    }

    @Test fun `storage clear empties kv and delete removes the app`() {
        writeSource()
        installTool()
        execute(
            "miniapp_kv_set",
            buildJsonObject {
                put("name", "fatura")
                put("key", "k")
                put("value", "v")
            },
        )
        val cleared =
            execute("miniapp_storage_clear", buildJsonObject { put("name", "fatura") })
        assertEquals(Effect.CHANGED, cleared.effect)
        val missing =
            execute(
                "miniapp_kv_get",
                buildJsonObject {
                    put("name", "fatura")
                    put("key", "k")
                },
            )
        assertEquals(Effect.FAILED, missing.effect)
        val deleted = execute("miniapp_delete", buildJsonObject { put("name", "fatura") })
        assertEquals(Effect.CHANGED, deleted.effect)
        assertFalse(File(appsRoot, "fatura").exists())
        val again = execute("miniapp_delete", buildJsonObject { put("name", "fatura") })
        assertEquals(Effect.FAILED, again.effect)
    }

    @Test fun `delete and rollback summaries name the app`() {
        writeSource()
        installTool()
        val deleteSummary =
            tools.getValue("miniapp_delete").summarize(buildJsonObject { put("name", "fatura") })
        assertTrue(deleteSummary.contains("Fatura Takip"))
        val rollbackSummary =
            tools.getValue("miniapp_rollback").summarize(
                buildJsonObject {
                    put("name", "fatura")
                    put("version", "1.0.0")
                },
            )
        assertTrue(rollbackSummary.contains("fatura"))
        assertTrue(rollbackSummary.contains("1.0.0"))
    }
}
