package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** DSH skills: list, toggle by moving to skills-disabled, delete (plan 2026-11-27-mcp-skills Task 1). */
class SkillShelfTest {
    private val files = Files.createTempDirectory("shelf").toFile()
    private val shelf = SkillShelf(files)
    private val user = File(files, "home/.dsh/skills")
    private val bundled = File(files, "dsh-home/skills")

    private fun skill(
        root: File,
        name: String,
        description: String? = null,
    ): File =
        File(root, name).apply {
            mkdirs()
            File(this, "SKILL.md").writeText(
                if (description == null) "# $name\n" else "---\nname: $name\ndescription: \"$description\"\n---\n# $name\n",
            )
        }

    @Test fun `lists skills from every dsh root with their description`() {
        skill(bundled, "base")
        skill(user, "pdf-ozet", "Summarises PDFs")
        val list = shelf.list()
        assertEquals(listOf("base", "pdf-ozet"), list.map { it.name })
        assertEquals("Summarises PDFs", list[1].description)
        assertTrue(list.all { it.enabled })
    }

    @Test fun `toggle moves the folder and back`() {
        skill(user, "pdf-ozet")
        assertTrue(shelf.setEnabled("pdf-ozet", false))
        assertTrue(File(files, "home/.dsh/skills-disabled/pdf-ozet/SKILL.md").isFile)
        assertFalse(File(user, "pdf-ozet").exists())
        assertFalse(shelf.list().single().enabled)
        assertTrue(shelf.setEnabled("pdf-ozet", true))
        assertTrue(File(user, "pdf-ozet/SKILL.md").isFile)
        assertTrue(shelf.list().single().enabled)
    }

    @Test fun `toggle refuses when the target exists`() {
        skill(user, "pdf-ozet", "new")
        skill(File(files, "home/.dsh/skills-disabled"), "pdf-ozet", "old")
        assertFalse(shelf.setEnabled("pdf-ozet", false))
        assertTrue(File(user, "pdf-ozet/SKILL.md").readText().contains("new"))
        assertTrue(File(files, "home/.dsh/skills-disabled/pdf-ozet/SKILL.md").readText().contains("old"))
    }

    @Test fun `managed skill toggles but never deletes`() {
        skill(user, "vadeli-analiz")
        assertTrue(shelf.list().single().managed)
        assertFalse(shelf.delete("vadeli-analiz"))
        assertTrue(File(user, "vadeli-analiz").isDirectory)
        assertTrue(shelf.setEnabled("vadeli-analiz", false))
    }

    @Test fun `the api skill is managed and toggles but never deletes`() {
        skill(user, "api-servis-tanimi")
        assertTrue(shelf.list().single().managed)
        assertFalse(shelf.delete("api-servis-tanimi"))
        assertTrue(File(user, "api-servis-tanimi").isDirectory)
        assertTrue(shelf.setEnabled("api-servis-tanimi", false))
    }

    @Test fun `delete removes the folder`() {
        skill(user, "pdf-ozet")
        File(user, "pdf-ozet/scripts").mkdirs()
        File(user, "pdf-ozet/scripts/run.sh").writeText("echo")
        assertTrue(shelf.delete("pdf-ozet"))
        assertFalse(File(user, "pdf-ozet").exists())
        assertTrue(shelf.list().isEmpty())
    }

    @Test fun `links out of the root are ignored`() {
        val outside = skill(Files.createTempDirectory("outside").toFile(), "evil")
        user.mkdirs()
        val linked = runCatching { Files.createSymbolicLink(File(user, "evil").toPath(), outside.toPath()) }.isSuccess
        assumeTrue(linked)
        assertTrue(shelf.list().isEmpty())
        assertFalse(shelf.delete("evil"))
        assertTrue(File(outside, "SKILL.md").isFile)
    }

    @Test fun `content returns the full skill text from every root`() {
        skill(user, "pdf-ozet", "Summarises PDFs")
        File(user, "pdf-ozet/SKILL.md").appendText("step one\nstep two\n")
        val text = shelf.content("pdf-ozet")!!
        assertTrue(text.contains("Summarises PDFs"))
        assertTrue(text.contains("step one"))
        assertTrue(text.contains("step two"))
        assertTrue(shelf.setEnabled("pdf-ozet", false))
        assertTrue(shelf.content("pdf-ozet")!!.contains("step one"))
        assertEquals(null, shelf.content("missing"))
    }

    @Test fun `content refuses a marker symlink even when its target stays inside the root`() {
        // C-2: the scan's inside() check passes for a marker symlink whose target is still in
        // the root, so content() must re-verify and read without following links: a swapped-in
        // symlink must never be served as the skill text.
        val target = skill(user, "target-skill", "inside target")
        val linkedDir = File(user, "linked-skill").apply { mkdirs() }
        val linked =
            runCatching {
                Files.createSymbolicLink(File(linkedDir, "SKILL.md").toPath(), File(target, "SKILL.md").toPath())
            }.isSuccess
        assumeTrue(linked)
        assertEquals(null, shelf.content("linked-skill"))
        assertTrue(shelf.content("target-skill")!!.contains("inside target"))
    }

    @Test fun `content of a linked skill outside the root stays hidden`() {
        val outside = skill(Files.createTempDirectory("outside").toFile(), "evil")
        user.mkdirs()
        val linked = runCatching { Files.createSymbolicLink(File(user, "evil").toPath(), outside.toPath()) }.isSuccess
        assumeTrue(linked)
        assertEquals(null, shelf.content("evil"))
    }
}
