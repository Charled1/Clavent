package dev.clavent.tools.apps

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.Verification
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** `app_open_screen` only navigates to an allowlisted screen of this app. */
class AppOpenScreenToolTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = true
        }

    private var opened: String? = null
    private var opening = ScreenOpening.SHOWN
    private val tool =
        AppOpenScreenTool { destination ->
            opened = destination
            opening
        }

    @Test fun `schema lists the allowlist and requires screen`() {
        assertEquals("app_open_screen", tool.name)
        assertEquals(Risk.READ, tool.risk)
        assertEquals("apps", tool.group)
        assertFalse(tool.needsUnlock)
        val screen = tool.inputSchema["properties"]!!.jsonObject["screen"]!!.jsonObject
        assertEquals(OpenScreens.ids, screen["enum"]!!.jsonArray.map { it.jsonPrimitive.content })
        val required = tool.inputSchema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertTrue("screen is not required", "screen" in required)
        assertFalse(tool.inputSchema["additionalProperties"]!!.jsonPrimitive.boolean)
        assertTrue(tool.description.trim().endsWith("Policy: read runs directly."))
    }

    @Test fun `opens the mapped destination and reports the switch`() {
        val r = runBlocking { tool.execute(buildJsonObject { put("screen", "diagnostics") }, ctx) }
        assertEquals("diagnostics", opened)
        assertEquals(Effect.SWITCHED_APP, r.effect)
        assertTrue(r.text, r.text.contains("diagnostics"))
    }

    @Test fun `a screen that did not come is not claimed`() {
        opening = ScreenOpening.ASKED
        val r = runBlocking { tool.execute(buildJsonObject { put("screen", "budget") }, ctx) }
        assertEquals(Verification.UNVERIFIED, r.verification)
        assertFalse(r.text, r.text.contains("Opened"))
        opening = ScreenOpening.FAILED
        assertEquals(Effect.FAILED, runBlocking { tool.execute(buildJsonObject { put("screen", "budget") }, ctx) }.effect)
    }

    @Test fun `every allowlisted screen maps to a destination name`() {
        for (id in OpenScreens.ids) {
            opened = null
            val r = runBlocking { tool.execute(buildJsonObject { put("screen", id) }, ctx) }
            assertEquals(id, Effect.SWITCHED_APP, r.effect)
            assertTrue("$id did not open", opened != null)
        }
    }

    @Test fun `a failed launch is reported`() {
        val failing = AppOpenScreenTool { ScreenOpening.FAILED }
        val r = runBlocking { failing.execute(buildJsonObject { put("screen", "budget") }, ctx) }
        assertEquals(Effect.FAILED, r.effect)
    }

    @Test fun `unknown, missing or extra arguments are rejected`() {
        assertThrows(ToolArgumentException::class.java) {
            runBlocking { tool.execute(buildJsonObject { put("screen", "nope") }, ctx) }
        }
        assertThrows(ToolArgumentException::class.java) {
            runBlocking { tool.execute(buildJsonObject { }, ctx) }
        }
        assertThrows(ToolArgumentException::class.java) {
            runBlocking {
                tool.execute(
                    buildJsonObject {
                        put("screen", "budget")
                        put("text", "send this")
                    },
                    ctx,
                )
            }
        }
        assertEquals(null, opened)
    }

    @Test fun `mcp-skills keeps its screen id so the settings sub-page survives`() {
        val r = runBlocking { tool.execute(buildJsonObject { put("screen", "mcp-skills") }, ctx) }
        assertEquals("mcp-skills", opened)
        assertEquals(Effect.SWITCHED_APP, r.effect)
        assertTrue(r.text, r.text.contains("mcp-skills"))
    }
}
