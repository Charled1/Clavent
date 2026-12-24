package dev.clavent.tools.system

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** PLAN 2026-12-04 §2 diagnostics: approval_status, mcp_server_status, quota_status (read-only, no secrets). */
class StatusToolsTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private val day = LocalDate.of(2026, 12, 5)
    private val tools =
        statusTools(
            approval = {
                ApprovalSnapshot(
                    autonomous = true,
                    fullApproval = false,
                    pending = listOf("sms_read" to "Orion: read SMS from Ali about the rent"),
                    paused = true,
                    protectedScreen = false,
                    disabledGroups = setOf("futures"),
                )
            },
            mcp = {
                McpSnapshot(
                    phonePort = 8765,
                    remote = listOf(RemoteState("docs", "Docs", "https://mcp.example.com/mcp?key=s3cret", enabled = true, hasToken = true)),
                )
            },
            usage = { n -> (n - 1 downTo 0).map { day.minusDays(it.toLong()) to (if (it == 0L.toInt()) 4 to 12_000L else 1 to 500L) } },
        ).associateBy { it.name }

    private fun run(name: String): JsonObject {
        val r = runBlocking { tools.getValue(name).execute(JsonObject(emptyMap()), ctx) }
        assertEquals(Effect.NO_CHANGE, r.effect)
        return Json.parseToJsonElement(r.text).jsonObject
    }

    @Test
    fun `all three are reads`() {
        assertEquals(setOf("approval_status", "mcp_server_status", "quota_status"), tools.keys)
        assertTrue(tools.values.all { it.risk == Risk.READ })
    }

    @Test
    fun `approval status gives the mode, pause and waiting cards by tool only`() {
        val o = run("approval_status")
        assertEquals("autonomous", o["mode"]!!.jsonPrimitive.content)
        assertFalse(o["full_approval"]!!.jsonPrimitive.boolean)
        assertTrue(o["paused"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("sms_read"), o["waiting"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("card text must not leak", o.toString().contains("rent"))
        assertEquals(listOf("futures"), o["groups_off"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `mcp status shows the phone server and remote hosts without query or tokens`() {
        val o = run("mcp_server_status")
        assertEquals(8765, o["phone"]!!.jsonObject["port"]!!.jsonPrimitive.int)
        val docs = o["remote"]!!.jsonArray.single().jsonObject
        assertEquals("mcp.example.com", docs["host"]!!.jsonPrimitive.content)
        assertTrue(docs["token_saved"]!!.jsonPrimitive.boolean)
        assertFalse(o.toString().contains("s3cret"))
    }

    @Test
    fun `quota status gives today and the last 7 days`() {
        val o = run("quota_status")
        assertEquals(12_000L, o["today"]!!.jsonObject["tokens"]!!.jsonPrimitive.long)
        assertEquals(4, o["today"]!!.jsonObject["turns"]!!.jsonPrimitive.int)
        assertEquals(7, o["days"]!!.jsonArray.size)
        assertEquals(12_000L + 6 * 500L, o["week_tokens"]!!.jsonPrimitive.long)
    }
}
