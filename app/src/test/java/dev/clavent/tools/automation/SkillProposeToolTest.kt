package dev.clavent.tools.automation

import dev.clavent.chat.SkillDrafts
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** E9: the model writes skills only as drafts; the user activates them in Settings. */
class SkillProposeToolTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = error("a draft needs no approval")
        }

    private fun call(vararg kv: Pair<String, String>) =
        runBlocking { SkillProposeTool(SkillDrafts(tmp.root)).execute(buildJsonObject { kv.forEach { (k, v) -> put(k, JsonPrimitive(v)) } }, ctx) }

    @Test
    fun `a proposal is saved as a draft and the model is told the user activates it`() {
        val r = call("name" to "weekly", "description" to "Weekly report", "body" to "Do it.")
        assertEquals(Effect.CHANGED, r.effect)
        assertTrue(r.text, r.text.contains("Settings"))
        assertTrue(File(tmp.root, "skill-drafts/weekly/SKILL.md").isFile)
        assertTrue(!File(tmp.root, "dsh-home/skills/weekly").exists())
    }

    @Test
    fun `a bad name comes back as a failure that says what to fix`() {
        val r = call("name" to "a/b", "description" to "d", "body" to "b")
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, r.text.contains("name"))
    }

    @Test
    fun `it is a low-risk tool with a policy line`() {
        val t = SkillProposeTool(SkillDrafts(tmp.root))
        assertEquals("skill_propose", t.name)
        assertEquals(Risk.READ, t.risk)
        assertTrue(t.description.contains("Policy:"))
    }
}
