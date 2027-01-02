package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** E9 (spec 2026-11-28-skill-lifecycle-design): the model proposes, the user activates. */
class SkillDraftsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun repairMustHandleBothSignaturesBeforeReplacingTheLiveSkill() {
        val d = drafts()
        d.save("weather", "Look up", "Read {{input:city}}")
        assertEquals(SkillDrafts.Activation.DONE, d.activate("weather", false, shown()))
        d.save("weather", "Look up", "Read {{input:place}}")
        assertEquals(SkillDrafts.Activation.BLOCKED, d.activate("weather", true, shown()))
        assertTrue(File(live, "weather/SKILL.md").readText().contains("input:city"))
        val repair = "Read {{input:place|city}}"
        d.save("weather", "Look up", repair)
        assertEquals(SkillDrafts.Activation.DONE, d.activate("weather", true, shown()))
        for (field in listOf("city", "place")) assertEquals("Read Athens", SkillInputs.render(repair, mapOf(field to "Athens")) { it })
        assertNull(SkillInputs.render(repair, mapOf("city" to "A", "place" to "B")) { it })
    }

    @Test fun fileTransferKeepsDeclarationsOutOfLiveInstructions() {
        val file = "---\nname: weather\ndescription: Test\nsource: local\nversion: 3\npermissions: [network]\n---\nRead"
        val first = (SkillImport.parse(file.toByteArray()) as SkillImport.Result.Ok).preview
        drafts().importPreview(first)
        val copy = SkillImport.export(drafts().list().single())
        val next = (SkillImport.parse(copy.toByteArray()) as SkillImport.Result.Ok).preview
        assertEquals(first.permissions, next.permissions)
        assertEquals(first.version, next.version)
        assertEquals(first.declaredSource, next.declaredSource)
        val second = SkillDrafts(tmp.newFolder())
        second.importPreview(next)
        assertFalse(File(second.filesDir, "dsh-home/skills/weather").exists())
        assertFalse(File(second.filesDir, "skill-drafts/weather/SKILL.md").readText().contains("permissions:"))
    }

    private fun drafts() = SkillDrafts(tmp.root)

    /** The hash of the draft the user has on the screen. */
    private fun shown() = drafts().list().single().hash

    private val live get() = File(tmp.root, "dsh-home/skills")

    @Test
    fun `a proposal lands as a draft outside every skill folder`() {
        val r = drafts().save("weekly-report", "Builds the weekly report", "Step 1: open the sheet.")
        assertEquals(SkillDrafts.Saved, r)
        val md = File(tmp.root, "skill-drafts/weekly-report/SKILL.md").readText()
        assertTrue(md.startsWith("---\nname: weekly-report\ndescription: Builds the weekly report\n---\n"))
        assertTrue(md.endsWith("Step 1: open the sheet.\n"))
        assertFalse(live.exists())
        val d = drafts().list().single()
        assertEquals("weekly-report", d.name)
        assertEquals("Builds the weekly report", d.description)
        assertEquals("Step 1: open the sheet.", d.body)
        assertEquals(12, d.hash.length)
    }

    @Test
    fun `names bodies and descriptions are checked`() {
        val s = drafts()
        assertEquals(SkillDrafts.Rejected.NAME, s.save("../x", "d", "b"))
        assertEquals(SkillDrafts.Rejected.NAME, s.save("a b", "d", "b"))
        assertEquals(SkillDrafts.Rejected.NAME, s.save("x".repeat(41), "d", "b"))
        assertEquals(SkillDrafts.Saved, s.save("x".repeat(40), "d", "b"))
        assertEquals(SkillDrafts.Rejected.BODY, s.save("ok", "d", "b".repeat(SkillDrafts.MAX_BODY + 1)))
        assertEquals(SkillDrafts.Rejected.BODY, s.save("ok", "d", "  "))
        assertEquals(SkillDrafts.Rejected.DESCRIPTION, s.save("ok", " ", "b"))
        assertEquals(SkillDrafts.Rejected.DESCRIPTION, s.save("ok", "d".repeat(SkillDrafts.MAX_DESCRIPTION + 1), "b"))
    }

    @Test
    fun `a description cannot break out of the front matter`() {
        drafts().save("x", "line one\n---\nname: evil", "b")
        assertEquals("line one --- name: evil", drafts().list().single().description)
    }

    @Test
    fun `the same name overwrites the earlier draft`() {
        drafts().save("x", "d", "first")
        drafts().save("x", "d", "second")
        assertEquals("second", drafts().list().single().body)
    }

    @Test
    fun `activating moves the draft into the engine's skill folder`() {
        drafts().save("x", "d", "b")
        assertEquals(SkillDrafts.Activation.DONE, drafts().activate("x", overwrite = false, read = shown()))
        assertTrue(File(live, "x/SKILL.md").isFile)
        assertTrue(drafts().list().isEmpty())
    }

    @Test
    fun `an existing skill of that name is only replaced when the user says so`() {
        File(live, "x").mkdirs()
        File(live, "x/SKILL.md").writeText("old")
        drafts().save("x", "d", "new")
        assertEquals(SkillDrafts.Activation.EXISTS, drafts().activate("x", overwrite = false, read = shown()))
        assertEquals("old", File(live, "x/SKILL.md").readText())
        assertEquals(SkillDrafts.Activation.DONE, drafts().activate("x", overwrite = true, read = shown()))
        assertTrue(File(live, "x/SKILL.md").readText().endsWith("new\n"))
    }

    @Test
    fun `a draft rewritten while the user reads it is not activated`() {
        File(live, "x").mkdirs()
        File(live, "x/SKILL.md").writeText("old")
        drafts().save("x", "d", "what the user read")
        val read = shown()
        drafts().save("x", "d", "something else")
        assertEquals(SkillDrafts.Activation.CHANGED, drafts().activate("x", overwrite = true, read = read))
        assertEquals("old", File(live, "x/SKILL.md").readText())
        assertEquals("something else", drafts().list().single().body)
    }

    @Test
    fun `a turned-off skill of that name counts as existing`() {
        File(tmp.root, "dsh-home/skills-disabled/x").mkdirs()
        File(tmp.root, "dsh-home/skills-disabled/x/SKILL.md").writeText("old")
        drafts().save("x", "d", "new")
        assertEquals(SkillDrafts.Activation.EXISTS, drafts().activate("x", overwrite = false, read = shown()))
        assertEquals(SkillDrafts.Activation.DONE, drafts().activate("x", overwrite = true, read = shown()))
        assertFalse(File(tmp.root, "dsh-home/skills-disabled/x").exists())
    }

    @Test
    fun `missing drafts and deletes`() {
        assertEquals(SkillDrafts.Activation.MISSING, drafts().activate("nope", overwrite = true, read = ""))
        drafts().save("x", "d", "b")
        assertTrue(drafts().delete("x"))
        assertNull(drafts().list().firstOrNull())
        assertFalse(drafts().delete("../dsh-home"))
    }

    @Test
    fun `a saved skill_propose step names its draft`() {
        val saved = ChatItem.Tool("t1", "skill_propose", "name: weekly", result = "Draft \"weekly\" saved.")
        assertEquals("weekly", skillProposeDraftName(saved))
        val bySummary = ChatItem.Tool("t2", "mcp__phone__skill_propose", "name: daily-brief")
        assertEquals("daily-brief", skillProposeDraftName(bySummary.copy(result = "saved")))
        assertNull(skillProposeDraftName(saved.copy(isError = true)))
        assertNull(skillProposeDraftName(saved.copy(result = null)))
        assertNull(skillProposeDraftName(saved.copy(name = "file_write")))
    }

    @Test
    fun `draft notices come only from this turn's saved proposals`() {
        val items =
            listOf<ChatItem>(
                ChatItem.User("u1", "propose a skill"),
                ChatItem.Tool("t1", "skill_propose", "name: old", result = "Draft \"old\" saved."),
                ChatItem.User("u2", "again"),
                ChatItem.Tool("t2", "skill_propose", "name: new", result = "Draft \"new\" saved."),
                ChatItem.Tool("t3", "skill_propose", "name: new", result = "Draft \"new\" saved."),
                ChatItem.Tool("t4", "screen_read", "name: x", result = "ok"),
            )
        assertEquals(listOf("new"), skillDraftsSavedInLastTurn(items))
    }
}
