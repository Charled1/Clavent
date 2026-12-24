package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SkillInstallerTest {
    private fun home() = Files.createTempDirectory("futures-skill").toFile()

    @Test fun `installs the skill when missing`() {
        val home = home()
        val result = SkillInstaller.install(home, "skill v1")
        assertEquals(SkillInstallResult.INSTALLED, result)
        assertEquals("skill v1", SkillInstaller.file(home).readText())
    }

    @Test fun `overwrites a changed skill`() {
        val home = home()
        SkillInstaller.install(home, "skill v1")
        val result = SkillInstaller.install(home, "skill v2")
        assertEquals(SkillInstallResult.UPDATED, result)
        assertEquals("skill v2", SkillInstaller.file(home).readText())
    }

    @Test fun `leaves an identical skill untouched`() {
        val home = home()
        SkillInstaller.install(home, "same")
        val before = SkillInstaller.file(home).lastModified()
        val result = SkillInstaller.install(home, "same")
        assertEquals(SkillInstallResult.UNCHANGED, result)
        assertEquals(before, SkillInstaller.file(home).lastModified())
        assertTrue(SkillInstaller.file(home).isFile)
        assertFalse(SkillInstaller.file(home).name.isEmpty())
    }

    @Test fun `a disabled managed skill stays disabled`() {
        val home = home()
        val disabled = java.io.File(home, ".dsh/skills-disabled/vadeli-analiz").apply { mkdirs() }
        java.io.File(disabled, "SKILL.md").writeText("old")
        SkillInstaller.install(home, "new")
        assertEquals("new", java.io.File(disabled, "SKILL.md").readText())
        assertFalse(java.io.File(home, ".dsh/skills/vadeli-analiz").exists())
    }

    @Test fun `installs a named skill like the futures skill`() {
        val home = home()
        val result = SkillInstaller.install(home, "skill v1", "api-servis-tanimi")
        assertEquals(SkillInstallResult.INSTALLED, result)
        assertEquals(
            java.io.File(home, ".dsh/skills/api-servis-tanimi/SKILL.md"),
            SkillInstaller.file(home, "api-servis-tanimi"),
        )
        assertEquals("skill v1", SkillInstaller.file(home, "api-servis-tanimi").readText())
    }

    @Test fun `a disabled named skill stays disabled`() {
        val home = home()
        val disabled = java.io.File(home, ".dsh/skills-disabled/api-servis-tanimi").apply { mkdirs() }
        java.io.File(disabled, "SKILL.md").writeText("old")
        SkillInstaller.install(home, "new", "api-servis-tanimi")
        assertEquals("new", java.io.File(disabled, "SKILL.md").readText())
        assertFalse(java.io.File(home, ".dsh/skills/api-servis-tanimi").exists())
    }
}
