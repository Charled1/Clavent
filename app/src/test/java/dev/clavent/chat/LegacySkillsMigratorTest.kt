package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** One-time copy of Claude Code era skills/commands from the old rootfs into the DSH skill roots. */
class LegacySkillsMigratorTest {
    private val files = Files.createTempDirectory("legacy-skills").toFile()
    private val logs = mutableListOf<String>()
    private val migrator = LegacySkillsMigrator(files) { logs += it }
    private val legacySkills = File(files, "rootfs/root/.claude/skills")
    private val legacyCommands = File(files, "rootfs/root/.claude/commands")
    private val destRoot = File(files, "home/.dsh/skills")
    private val marker = File(files, LegacySkillsMigrator.MARKER_NAME)

    private fun legacySkill(
        name: String,
        text: String,
    ): File =
        File(legacySkills, name).apply {
            mkdirs()
            File(this, "SKILL.md").writeText(text)
        }

    private fun legacyCommand(
        name: String,
        text: String,
    ) {
        legacyCommands.mkdirs()
        File(legacyCommands, "$name.md").writeText(text)
    }

    private fun dshSkill(
        root: File,
        name: String,
        text: String,
    ) {
        File(root, name).apply {
            mkdirs()
            File(this, "SKILL.md").writeText(text)
        }
    }

    @Test fun `legacy skills are copied with their files`() {
        val body = "---\nname: pdf-ozet\ndescription: \"Summarises PDFs\"\n---\n# pdf-ozet\nBody text\n"
        val dir = legacySkill("pdf-ozet", body)
        File(dir, "scripts").mkdirs()
        File(dir, "scripts/run.sh").writeText("echo hi\n")

        val result = migrator.runOnce()

        assertEquals(1, result.copiedSkills)
        assertEquals(0, result.copiedCommands)
        assertEquals(body, File(destRoot, "pdf-ozet/SKILL.md").readText())
        assertEquals("echo hi\n", File(destRoot, "pdf-ozet/scripts/run.sh").readText())
        assertTrue(File(dir, "SKILL.md").isFile)
        assertEquals(listOf("pdf-ozet"), SkillShelf(files).list().map { it.name })
        assertEquals("Summarises PDFs", SkillShelf(files).list().single().description)
        assertTrue(logs.isNotEmpty())
        assertFalse(logs.any { it.contains("Summarises") || it.contains("Body text") })
    }

    @Test fun `legacy commands become dsh skills without their old permissions`() {
        legacyCommand(
            "ozet",
            "---\ndescription: \"Ozete donustur\"\nallowed-tools: Bash, Read\n---\nSummarise \$ARGUMENTS\n",
        )
        legacyCommand("baslik", "# Baslik\nIcerik metni\n")

        val result = migrator.runOnce()

        assertEquals(2, result.copiedCommands)
        val ozet = File(destRoot, "ozet/SKILL.md").readText()
        assertTrue(ozet.startsWith("---\nname: ozet\ndescription: \"Ozete donustur\"\n---\n"))
        assertTrue(ozet.contains("Summarise \$ARGUMENTS"))
        assertFalse(ozet.contains("allowed-tools"))
        val baslik = File(destRoot, "baslik/SKILL.md").readText()
        assertTrue(baslik.startsWith("---\nname: baslik\ndescription: \"Baslik\"\n---\n"))
        assertTrue(baslik.contains("Icerik metni"))
        assertEquals(listOf("baslik", "ozet"), SkillShelf(files).list().map { it.name }.sorted())
    }

    @Test fun `a name clash with an existing dsh skill is skipped and never overwritten`() {
        dshSkill(destRoot, "pdf-ozet", "# dsh surumu\n")
        legacySkill("pdf-ozet", "# legacy surumu\n")
        legacySkill("yeni-skill", "# yeni\n")

        val result = migrator.runOnce()

        assertEquals(1, result.copiedSkills)
        assertEquals(listOf("pdf-ozet"), result.skippedNames)
        assertEquals("# dsh surumu\n", File(destRoot, "pdf-ozet/SKILL.md").readText())
        assertTrue(File(destRoot, "yeni-skill/SKILL.md").isFile)
    }

    @Test fun `a second run does nothing once the marker is written`() {
        legacySkill("pdf-ozet", "# pdf\n")
        val first = migrator.runOnce()
        assertEquals(1, first.copiedSkills)
        assertTrue(marker.isFile)

        legacySkill("sonradan-eklenen", "# gec\n")
        val second = migrator.runOnce()

        assertEquals(0, second.copiedSkills)
        assertEquals(0, second.copiedCommands)
        assertEquals(0, second.skippedNames.size)
        assertFalse(File(destRoot, "sonradan-eklenen").exists())
        assertEquals("# pdf\n", File(destRoot, "pdf-ozet/SKILL.md").readText())
    }

    @Test fun `a missing rootfs is a no-op`() {
        val result = migrator.runOnce()

        assertEquals(0, result.copiedSkills)
        assertEquals(0, result.copiedCommands)
        assertEquals(0, result.skippedNames.size)
        assertEquals(0, result.failed)
        assertFalse(destRoot.exists())
        assertFalse(marker.exists())
    }
}
