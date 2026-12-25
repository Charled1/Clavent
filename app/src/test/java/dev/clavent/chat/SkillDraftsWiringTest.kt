package dev.clavent.chat

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E9: drafts are reachable — the tool is served, the page shows them, every line is in both languages. */
class SkillDraftsWiringTest {
    private fun src(p: String) = File("src/main/java/dev/clavent/$p").readText()

    @Test
    fun `skill_propose is served and the app hands McpSkills the drafts`() {
        assertTrue(src("keepalive/KeepAliveService.kt").contains("SkillProposeTool(SkillDrafts(filesDir))"))
        assertTrue(sourceText("src/main/java/dev/clavent/ClaventApp.kt").contains("skillDrafts = SkillDrafts(filesDir)"))
    }

    @Test
    fun `the drafts section uses only translated lines`() {
        val page = src("ui/settings/McpSkillsPage.kt")
        val keys = listOf("skill_drafts", "skill_drafts_note", "skill_draft_hash", "skill_draft_activate", "skill_draft_replace", "skill_draft_replace_confirm")
        keys.forEach { k ->
            assertTrue(k, page.contains("R.string.$k"))
            listOf("values", "values-tr").forEach { d ->
                assertTrue("$d $k", File("src/main/res/$d/strings_settings.xml").readText().contains("name=\"$k\""))
            }
        }
    }

    @Test
    fun `viewing drafts and skills is never gated on busy`() {
        val page = src("ui/settings/McpSkillsPage.kt")
        assertTrue(
            "draft rows must open while busy",
            page.contains("DraftRow(") && page.contains("{ onPreview(draft) }"),
        )
        assertTrue("no gated draft row", !page.contains("DraftRow(draft, enabled"))
        assertTrue("skill rows open their detail", page.contains("onView = { name ->"))
        assertTrue(
            "the page consumes the handoff keyed by request",
            page.contains("draftPreviewFor(app.skillDraftOpen, drafts)"),
        )
        assertTrue("the busy reason sits by the draft actions", page.contains("R.string.mcp_skills_busy"))
        val screen = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        assertTrue("the chat offers to open the draft", screen.contains("NoticeAction.OPEN_SKILL_DRAFT"))
        assertTrue("opening the draft uses the handoff", screen.contains("app.skillDraftOpen.offer("))
        val session = sourceText("src/main/java/dev/clavent/chat/ChatSession.kt")
        assertTrue("a saved proposal leaves a notice in the chat", session.contains("NoticeAction.OPEN_SKILL_DRAFT"))
        val judge = src("chat/ChatTurnJudge.kt")
        assertTrue(
            "the judge failure path is guarded",
            judge.contains("judgeTurn(") && judge.contains("decision failed; sending without it"),
        )
    }
}
