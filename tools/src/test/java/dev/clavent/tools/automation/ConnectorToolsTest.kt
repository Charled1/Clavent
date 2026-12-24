package dev.clavent.tools.automation

import dev.clavent.automation.ConnectorEngine
import dev.clavent.automation.ConnectorStore
import dev.clavent.automation.ConnectorTools
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.notify.NotificationEntry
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
import java.nio.file.Files

/** connector_list/save/delete (ADR-0004): the agent creates YAML connectors only through the policy gate. */
class ConnectorToolsTest {
    private val dir = Files.createTempDirectory("connector-tools").toFile()
    private val store = ConnectorStore(dir)
    private val risks =
        mapOf(
            "notification_read" to Risk.READ,
            "notify" to Risk.WRITE,
            "notify_user" to Risk.WRITE,
            "files_save" to Risk.WRITE,
            "send_sms" to Risk.SENSITIVE,
            "dangerous_tool" to Risk.DANGEROUS,
            "connector_list" to Risk.READ,
            "connector_save" to Risk.SENSITIVE,
            "connector_delete" to Risk.SENSITIVE,
        )
    private lateinit var tools: Map<String, PhoneTool>
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = true
        }

    @Before fun setUp() {
        tools = connectorTools(store) { risks[it] }.associateBy { it.name }
    }

    private fun yaml(
        name: String = "fatura-takip",
        trigger: String = "{type: notification, pkg: com.whatsapp, contains: fatura}",
        steps: String = "  - tool: notify\n    args: {text: \"saved\"}\n",
    ): String = "name: $name\ntrigger: $trigger\nsteps:\n$steps"

    private fun execute(
        name: String,
        args: JsonObject,
    ): ToolResult = runBlocking { tools.getValue(name).execute(args, ctx) }

    private fun save(text: String): ToolResult = execute("connector_save", buildJsonObject { put("yaml", text) })

    private fun listed(): String = execute("connector_list", JsonObject(emptyMap())).text

    @Test fun `risks are READ for list and SENSITIVE for save and delete`() {
        assertEquals(Risk.READ, tools.getValue("connector_list").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("connector_save").risk)
        assertEquals(Risk.SENSITIVE, tools.getValue("connector_delete").risk)
        assertEquals("automation", tools.getValue("connector_save").group)
    }

    @Test fun `save writes slug yaml and list shows name trigger steps and file`() {
        val result = save(yaml())
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(File(dir, "fatura-takip.yaml").isFile)
        assertEquals(yaml(), File(dir, "fatura-takip.yaml").readText())
        val listing = listed()
        assertTrue(listing.contains("fatura-takip"))
        assertTrue(listing.contains("notification"))
        assertTrue(listing.contains("com.whatsapp"))
        assertTrue(listing.contains("notify"))
        assertTrue(listing.contains("fatura-takip.yaml"))
    }

    @Test fun `empty store lists no connectors`() {
        assertEquals(Effect.NO_CHANGE, execute("connector_list", JsonObject(emptyMap())).effect)
    }

    @Test fun `bad yaml fails and writes nothing`() {
        val result = save("name: [unclosed")
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test fun `blank name fails and writes nothing`() {
        val result = save(yaml(name = "\"   \""))
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `no steps fails and writes nothing`() {
        val text = "name: empty\ntrigger: {type: daily, time: \"09:00\"}\nsteps: []\n"
        assertEquals(Effect.FAILED, save(text).effect)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `unknown step tool fails and writes nothing`() {
        assertEquals(Effect.FAILED, save(yaml(steps = "  - tool: no_such_tool\n")).effect)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `DANGEROUS step tool fails and writes nothing`() {
        val result = save(yaml(steps = "  - tool: dangerous_tool\n"))
        assertEquals(Effect.FAILED, result.effect)
        assertTrue(result.text.contains("dangerous_tool"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun `connector_save and connector_delete cannot be steps`() {
        assertEquals(Effect.FAILED, save(yaml(steps = "  - tool: connector_save\n")).effect)
        assertEquals(Effect.FAILED, save(yaml(steps = "  - tool: connector_delete\n")).effect)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `manual and interval triggers are rejected with a clear message`() {
        val manual = save(yaml(trigger = "{type: manual}"))
        assertEquals(Effect.FAILED, manual.effect)
        assertTrue(manual.text.contains("manual"))
        val interval = save(yaml(trigger = "{type: interval, minutes: 30}"))
        assertEquals(Effect.FAILED, interval.effect)
        assertTrue(interval.text.contains("interval"))
        assertTrue(store.all().isEmpty())
    }

    @Test fun `oversized yaml fails and writes nothing`() {
        val big = yaml(steps = "  - tool: notify\n    args: {text: \"" + "x".repeat(17 * 1024) + "\"}\n")
        assertEquals(Effect.FAILED, save(big).effect)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `the connector cap refuses new names but allows replacing one`() {
        repeat(50) { i ->
            val created =
                save(
                    yaml(
                        name = "c$i",
                        trigger = "{type: daily, time: \"09:00\"}",
                        steps = "  - tool: notify\n",
                    ),
                )
            assertEquals(Effect.CHANGED, created.effect)
        }
        assertEquals(50, store.all().size)
        assertEquals(Effect.FAILED, save(yaml(name = "one-more")).effect)
        assertEquals(Effect.CHANGED, save(yaml(name = "c0")).effect)
        assertEquals(50, store.all().size)
    }

    @Test fun `summarize shows name trigger and step tools and says replace for an existing name`() {
        val tool = tools.getValue("connector_save")
        val args = buildJsonObject { put("yaml", yaml()) }
        val first = tool.summarize(args)
        assertTrue(first.contains("fatura-takip"))
        assertTrue(first.contains("notification"))
        assertTrue(first.contains("com.whatsapp"))
        assertTrue(first.contains("notify"))
        assertFalse(first.contains("replace"))
        save(yaml())
        assertTrue(tool.summarize(args).contains("replace"))
    }

    @Test fun `summarize never throws on bad yaml`() {
        val tool = tools.getValue("connector_save")
        val summary = tool.summarize(buildJsonObject { put("yaml", "::: not yaml") })
        assertTrue(summary.contains("connector_save"))
    }

    @Test fun `delete removes the connector and missing names fail`() {
        save(yaml())
        val deleted = execute("connector_delete", buildJsonObject { put("name", "fatura-takip") })
        assertEquals(Effect.CHANGED, deleted.effect)
        assertFalse(File(dir, "fatura-takip.yaml").exists())
        assertTrue(store.all().isEmpty())
        val again = execute("connector_delete", buildJsonObject { put("name", "fatura-takip") })
        assertEquals(Effect.FAILED, again.effect)
        assertTrue(again.text.contains("fatura-takip"))
    }

    @Test fun `delete summarize names the connector`() {
        save(yaml())
        val summary = tools.getValue("connector_delete").summarize(buildJsonObject { put("name", "fatura-takip") })
        assertTrue(summary.contains("fatura-takip"))
        assertTrue(summary.contains("notify"))
    }

    @Test fun `the running engine sees a connector saved through the tool`() {
        save(yaml())
        val calls = mutableListOf<String>()
        val engine =
            ConnectorEngine(
                store,
                ConnectorTools { tool, _ ->
                    calls += tool
                    "ok"
                },
                toolRisk = { risks[it] },
            )
        runBlocking {
            engine.onNotification(NotificationEntry("k1", "com.whatsapp", "fatura", "yeni fatura", 1))
        }
        assertEquals(listOf("notify"), calls)
    }

    @Test fun `notification-triggered connector with a notify_user step saves`() {
        val result =
            save(
                yaml(
                    steps = "  - tool: notify_user\n    args: {title: Fatura, text: \"Bildirim alındı\"}\n",
                ),
            )
        assertEquals(Effect.CHANGED, result.effect)
        assertTrue(store.all().single().steps.single().tool == "notify_user")
    }

    @Test fun `save description carries a minimal YAML example`() {
        val description = tools.getValue("connector_save").description
        assertTrue(description.contains("name:"))
        assertTrue(description.contains("trigger:"))
        assertTrue(description.contains("notification"))
        assertTrue(description.contains("steps:"))
        assertTrue(description.contains("Policy:"))
    }
}
