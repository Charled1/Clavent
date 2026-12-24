package dev.clavent.tools.automation

import dev.clavent.chat.SkillDrafts
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** skill_list mirrors the Settings library: installed, disabled and draft skills with their source. */
class SkillListToolTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ) = error("a read needs no approval")
        }

    private fun installed(
        name: String,
        body: String,
    ) {
        val folder = File(tmp.root, "home/.dsh/skills/$name").apply { mkdirs() }
        File(folder, "SKILL.md").writeText("---\nname: $name\ndescription: Kurulu açıklama\n---\n\n$body\n")
    }

    @Test fun `it lists drafts and installed skills with state, source, risk and tools`() {
        SkillDrafts(tmp.root).save("oneri", "Ajan önerisi", "1. `notif_read` oku.")
        installed("kurulu", "1. `budget_status` bak.")
        val tool =
            SkillListTool(tmp.root) { name ->
                mapOf("notif_read" to Risk.READ, "budget_status" to Risk.WRITE)[name]
            }
        val result = runBlocking { tool.execute(JsonObject(emptyMap()), ctx) }
        assertEquals(Effect.NO_CHANGE, result.effect)
        assertTrue(result.text, result.text.contains("oneri"))
        assertTrue(result.text, result.text.contains("draft"))
        assertTrue(result.text, result.text.contains("kurulu"))
        assertTrue(result.text, result.text.contains("enabled"))
        assertTrue(result.text, result.text.contains("budget_status"))
        assertTrue(result.text, result.text.contains("WRITE"))
    }

    @Test fun `it is a read tool in automation with a policy line`() {
        val tool = SkillListTool(tmp.root)
        assertEquals("skill_list", tool.name)
        assertEquals(Risk.READ, tool.risk)
        assertEquals("automation", tool.group)
        assertTrue(tool.description.contains("Policy:"))
    }
}
