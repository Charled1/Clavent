package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CrewToolTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { SubagentTemplateStore(tmp.root) }
    private val quiet =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = false
        }

    private fun add(
        name: String,
        tools: String,
    ): ToolResult =
        runBlocking {
            val args = """{"name":"$name","job":"Her cuma kitap indirimlerine bak","instructions":"Look at book sales.","tools":[$tools]}"""
            crewTools(store, { setOf("web_search", "web_fetch", "sms_send", "futures_open") }).single().execute(Json.parseToJsonElement(args).jsonObject, quiet)
        }

    @Test fun `a sentence becomes an agent with its few tools`() {
        assertEquals(Effect.CHANGED, add("Kitapçı", "\"web_search\",\"web_fetch\"").effect)
        val made = store.userTemplates().single()
        assertEquals("Kitapçı", made.name)
        assertEquals("Her cuma kitap indirimlerine bak", made.description)
        assertEquals(listOf("web_search", "web_fetch"), made.allowedTools)
        assertTrue("hand it back" in made.instructions)
    }

    @Test fun `it can hold nothing that sends, pays or trades, nothing made up and no crew name`() {
        for (t in listOf(
            "sms_send",
            "futures_open",
            "android_shell",
            "contribute_offer",
            "crew_add",
            "calendar_delete",
            "uydurma_arac",
        )) assertEquals(t, Effect.FAILED, add("Kitapçı", "\"$t\"").effect)
        assertEquals(Effect.FAILED, add("Kitapçı", "").effect)
        assertEquals(Effect.FAILED, add("Risk", "\"web_search\"").effect)
        assertTrue(store.userTemplates().isEmpty())
    }
}
