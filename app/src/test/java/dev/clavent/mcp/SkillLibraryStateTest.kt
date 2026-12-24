package dev.clavent.mcp

import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillLibraryState
import dev.clavent.chat.SkillShelf
import dev.clavent.chat.SkillSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Library state through the page controller: preview blocking, source, bundled delete only disables. */
class SkillLibraryStateTest {
    private val dir = Files.createTempDirectory("library-state").toFile()
    private val store = RemoteMcpStore(dir)
    private val tokens = RemoteMcpTokens(RemoteMcpTokensTest.MapSecrets())
    private var busy = false
    private var restarts = 0
    private val drafts = SkillDrafts(dir)
    private val shelf = SkillShelf(dir)
    private val risks: (String) -> Risk? =
        { name ->
            mapOf(
                "notif_read" to Risk.READ,
                "budget_status" to Risk.WRITE,
                "memory_save" to Risk.SENSITIVE,
            )[name]
        }
    private val mcp = McpSkills(store, tokens, shelf, { busy }, { restarts++ }, drafts).also { it.toolRisk = risks }

    private fun installed(
        name: String,
        body: String,
        description: String = "Açıklama",
    ) {
        val folder = File(dir, "home/.dsh/skills/$name").apply { mkdirs() }
        File(folder, "SKILL.md").writeText("---\nname: $name\ndescription: $description\n---\n\n$body\n")
    }

    @Test fun `the library lists installed and draft skills with source, tools and risk`() {
        installed("vadeli-analiz", "1. `budget_status` oku.")
        drafts.save("oneri", "Ajan önerisi", "1. `memory_save` ile kaydet.")
        val items = mcp.library()
        val vadeli = items.single { it.name == "vadeli-analiz" }
        assertEquals(SkillLibraryState.ENABLED, vadeli.state)
        assertEquals(SkillSource.BUNDLED, vadeli.source)
        assertEquals(Risk.WRITE, vadeli.risk)
        val draft = items.single { it.name == "oneri" }
        assertEquals(SkillLibraryState.DRAFT, draft.state)
        assertEquals(SkillSource.PROPOSED, draft.source)
        assertEquals(Risk.SENSITIVE, draft.risk)
        assertTrue(draft.tools.single().cardRequired)
    }

    @Test fun `a draft naming an unknown tool cannot be activated`() {
        drafts.save("gizli", "Gizli iş", "1. `gizli_arac` çağır.")
        assertEquals(SkillDrafts.Activation.BLOCKED, mcp.activateDraft("gizli", overwrite = false, read = drafts.list().single { it.name == "gizli" }.hash))
        assertTrue(drafts.list().any { it.name == "gizli" })
        assertTrue(mcp.skills().none { it.name == "gizli" })
        assertEquals(0, restarts)
    }

    @Test fun `an installed disabled skill naming an unknown tool cannot be enabled`() {
        installed("gizli-kurulu", "1. `gizli_arac` çağır.")
        assertTrue(mcp.setSkillEnabled("gizli-kurulu", false))
        restarts = 0
        assertFalse(mcp.setSkillEnabled("gizli-kurulu", true))
        assertFalse(mcp.skills().single().enabled)
        assertEquals(0, restarts)
    }

    @Test fun `deleting a bundled skill only disables it`() {
        installed("vadeli-analiz", "1. `budget_status` oku.")
        assertTrue(mcp.deleteSkill("vadeli-analiz"))
        assertTrue(File(dir, "home/.dsh/skills-disabled/vadeli-analiz/SKILL.md").isFile)
        assertFalse(shelf.list().single().enabled)
    }

    @Test fun `deleting a non-bundled skill removes it and disabling an enabled one restarts`() {
        installed("pdf-ozet", "1. `notif_read` oku.")
        assertTrue(mcp.setSkillEnabled("pdf-ozet", false))
        assertEquals(1, restarts)
        assertTrue(mcp.setSkillEnabled("pdf-ozet", true))
        assertEquals(2, restarts)
        assertTrue(mcp.deleteSkill("pdf-ozet"))
        assertTrue(mcp.skills().isEmpty())
        assertFalse(File(dir, "home/.dsh/skills/pdf-ozet").exists())
    }
}
