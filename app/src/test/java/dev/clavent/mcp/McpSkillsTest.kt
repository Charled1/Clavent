package dev.clavent.mcp

import dev.clavent.chat.SkillDrafts
import dev.clavent.chat.SkillImport
import dev.clavent.chat.SkillShelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The page's one controller: refuses while Clavent works, restarts after each change (plan 2026-11-27-mcp-skills Task 3). */
class McpSkillsTest {
    private val dir = Files.createTempDirectory("mcpskills").toFile()
    private val store = RemoteMcpStore(dir)
    private val secrets = RemoteMcpTokensTest.MapSecrets()
    private val tokens = RemoteMcpTokens(secrets)
    private var busy = false
    private var restarts = 0
    private val drafts = SkillDrafts(dir)
    private val mcp = McpSkills(store, tokens, SkillShelf(dir), { busy }, { restarts++ }, drafts)

    private fun skill(name: String) =
        File(dir, "home/.dsh/skills/$name").apply {
            mkdirs()
            File(this, "SKILL.md").writeText("# $name")
        }

    @Test fun `busy refuses every change`() {
        val s = mcp.saveServer("Docs", "https://a.example/mcp", null)!!
        skill("pdf")
        restarts = 0
        busy = true
        assertNull(mcp.saveServer("Other", "https://b.example/mcp", "k"))
        assertFalse(mcp.setServerEnabled(s.id, false))
        assertFalse(mcp.deleteServer(s.id))
        assertFalse(mcp.setSkillEnabled("pdf", false))
        assertFalse(mcp.deleteSkill("pdf"))
        assertEquals(0, restarts)
        assertEquals(listOf("docs"), store.all().map { it.id })
        assertTrue(store.all().single().enabled)
        assertFalse(tokens.has("other"))
    }

    @Test fun `save with a key stores it and restarts once`() {
        val s = mcp.saveServer("Git Hub", "https://api.example/mcp", "s3cr3t")
        assertNotNull(s)
        assertEquals("github", s!!.id)
        assertTrue(mcp.hasKey("github"))
        assertEquals(1, restarts)
    }

    @Test fun `blank key keeps the old one`() {
        mcp.saveServer("Docs", "https://a.example/mcp", "k1")
        mcp.saveServer("Docs", "https://a2.example/mcp", "  ")
        assertEquals(mapOf("docs" to "k1"), tokens.forServers(store.all()))
        assertEquals("https://a2.example/mcp", store.all().single().url)
    }

    @Test fun `deleting a server forgets its key`() {
        mcp.saveServer("Docs", "https://a.example/mcp", "k1")
        assertTrue(mcp.deleteServer("docs"))
        mcp.saveServer("Docs", "https://a.example/mcp", null)
        assertFalse(mcp.hasKey("docs"))
    }

    @Test fun `invalid url saves nothing and does not restart`() {
        assertNull(mcp.saveServer("Docs", "ftp://nope", "k1"))
        assertTrue(store.all().isEmpty())
        assertFalse(mcp.hasKey("docs"))
        assertEquals(0, restarts)
    }

    @Test fun `skill toggle restarts, a refused toggle does not`() {
        skill("pdf")
        assertTrue(mcp.setSkillEnabled("pdf", false))
        assertEquals(1, restarts)
        assertFalse(mcp.setSkillEnabled("pdf", false))
        assertFalse(mcp.deleteSkill("missing"))
        assertEquals(1, restarts)
        assertFalse(mcp.skills().single().enabled)
    }

    @Test fun `activating a draft restarts once and is refused while Orion works`() {
        drafts.save("weekly", "d", "b")
        busy = true
        val read = mcp.drafts().single().hash
        assertNull(mcp.activateDraft("weekly", overwrite = false, read = read))
        assertEquals(1, mcp.drafts().size)
        busy = false
        assertEquals(SkillDrafts.Activation.DONE, mcp.activateDraft("weekly", overwrite = false, read = read))
        assertEquals(1, restarts)
        assertTrue(mcp.skills().any { it.name == "weekly" })
        assertTrue(mcp.drafts().isEmpty())
    }

    @Test fun `deleting a draft needs no restart`() {
        drafts.save("weekly", "d", "b")
        assertTrue(mcp.deleteDraft("weekly"))
        assertEquals(0, restarts)
    }

    @Test fun `saving a local termux server builds the loopback url and stores its token`() {
        val s = mcp.saveLocalServer("Termux Py", 8800, "/mcp", "tok-1")
        assertNotNull(s)
        assertEquals("termuxpy", s!!.id)
        assertEquals(RemoteMcpKind.LOCAL, s.kind)
        assertEquals("http://127.0.0.1:8800/mcp", s.url)
        assertEquals("tok-1", tokens.get(s.id))
        assertEquals(1, restarts)
        assertTrue(mcp.setServerEnabled(s.id, false))
        assertFalse(store.all().single().enabled)
        assertNull(mcp.saveLocalServer("Bad", 0, "/mcp", null))
        assertEquals(1, store.all().size)
    }

    @Test fun `skill content stays readable while Orion works`() {
        skill("pdf")
        File(dir, "home/.dsh/skills/pdf/SKILL.md").appendText("\nbody line")
        busy = true
        val text = mcp.skillContent("pdf")
        assertTrue(text!!.contains("body line"))
        assertEquals(0, restarts)
    }

    private fun preview(name: String = "pdf-ozetleyici"): SkillImport.Preview =
        SkillImport.Preview(
            name = name,
            description = "Pdf özeti çıkarır.",
            body = "Adımlar.",
            rawText = "---\nname: $name\ndescription: Pdf özeti çıkarır.\n---\n\nAdımlar.",
            sha256 = "0".repeat(64),
            warnings = emptyList(),
            ignoredKeys = emptyList(),
            fromPackage = false,
        )

    @Test fun `importing lands a draft and never activates or restarts`() {
        assertEquals(McpSkills.ImportResult.SAVED, mcp.importDraft(preview(), overwriteDraft = false))
        assertEquals(0, restarts)
        assertTrue(mcp.drafts().any { it.name == "pdf-ozetleyici" })
        assertTrue(mcp.skills().none { it.name == "pdf-ozetleyici" })
        assertFalse(File(dir, "dsh-home/skills/pdf-ozetleyici").exists())
    }

    @Test fun `a duplicate draft name asks for replacement first`() {
        assertEquals(McpSkills.ImportResult.SAVED, mcp.importDraft(preview(), overwriteDraft = false))
        assertEquals(McpSkills.ImportResult.NEEDS_REPLACE, mcp.importDraft(preview(), overwriteDraft = false))
        assertEquals("Adımlar.", mcp.drafts().single().body)
        assertEquals(
            McpSkills.ImportResult.SAVED,
            mcp.importDraft(preview().copy(body = "Yeni adımlar."), overwriteDraft = true),
        )
        assertEquals("Yeni adımlar.", mcp.drafts().single().body)
        assertEquals(0, restarts)
    }

    @Test fun `importing is refused while Orion works`() {
        busy = true
        assertEquals(McpSkills.ImportResult.REFUSED, mcp.importDraft(preview(), overwriteDraft = true))
        assertTrue(mcp.drafts().isEmpty())
        assertEquals(0, restarts)
    }

    @Test fun `GitHub is linked by name and unlinked without a trace`() {
        assertTrue(mcp.setGithub(true))
        val server = store.all().single()
        assertEquals(listOf("github", VaultRef.GITHUB_MCP, VaultRef.GITHUB), listOf(server.id, server.url, server.auth))
        assertFalse(mcp.hasKey("github"))
        assertTrue(mcp.setGithub(false))
        assertTrue(store.all().isEmpty())
        assertEquals(2, restarts)
        assertTrue(mcp.setGithub(false))
        assertEquals(2, restarts)
        busy = true
        assertFalse(mcp.setGithub(true))
        assertFalse(mcp.setGithub(false))
    }

    @Test fun `a GitHub server the user had added with a key gets it back`() {
        mcp.saveServer("Kod", VaultRef.GITHUB_MCP, "ghp_mine")
        assertTrue(mcp.setGithub(true))
        assertEquals(VaultRef.GITHUB, store.all().single().auth)
        assertTrue(tokens.forServers(store.all()).isEmpty())
        assertTrue(mcp.setGithub(false))
        assertEquals(mapOf("kod" to "ghp_mine"), tokens.forServers(store.all()))
    }

    @Test fun `another server called github keeps its name`() {
        mcp.saveServer("github", "https://a.example/mcp", "k1")
        assertTrue(mcp.setGithub(true))
        assertEquals(mapOf("github" to null, "github-2" to VaultRef.GITHUB), store.all().associate { it.id to it.auth })
    }

    @Test fun `a typed key or another address ends the use of the sign-in`() {
        fun auth() = store.all().single().auth
        mcp.setGithub(true)
        mcp.saveServer("github", VaultRef.GITHUB_MCP, "")
        assertEquals(VaultRef.GITHUB, auth())
        mcp.saveServer("github", "https://a.example/mcp", "")
        assertNull(auth())
        mcp.deleteServer("github")
        mcp.setGithub(true)
        mcp.saveServer("github", VaultRef.GITHUB_MCP, "ghp_mine")
        assertNull(auth())
        assertTrue(mcp.hasKey("github"))
    }
}
