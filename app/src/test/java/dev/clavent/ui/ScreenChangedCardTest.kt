package dev.clavent.ui

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-12-06: the screen-changed notice in the approval card area, in both languages, warn tone, gone in 20 s. */
class ScreenChangedCardTest {
    private val keys =
        listOf(
            "screen_changed_title",
            "screen_changed_title_send",
            "screen_changed_other_app",
            "screen_changed_other_app_unknown",
            "screen_changed_gone",
            "screen_changed_different",
            "screen_changed_next",
            "screen_changed_close",
        )

    @Test fun `every line is in English and Turkish`() {
        val en = File("src/main/res/values/strings_chat.xml").readText()
        val tr = File("src/main/res/values-tr/strings_chat.xml").readText()
        keys.forEach { k ->
            assertTrue("en $k", en.contains("name=\"$k\""))
            assertTrue("tr $k", tr.contains("name=\"$k\""))
        }
        assertTrue(tr.contains("Ekran değişti, hiçbir şeye dokunulmadı"))
    }

    @Test fun `the card shows only when no approval waits and clears itself`() {
        val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        val block = chat.substringAfter("fun PendingApprovals(").substringBefore("\n}\n")
        assertTrue(block.contains("approvals.notice.collectAsState()"))
        assertTrue(block.contains("pending.isEmpty()"))
        assertTrue(block.contains("ScreenChangedCard("))
        val card = chat.substringAfter("private fun ScreenChangedCard(").substringBefore("\n}\n")
        assertTrue(card.contains("Cp.colors.warn"))
        assertTrue(card.contains("ApprovalCenter.NOTICE_MS"))
        assertTrue(card.contains("clearNotice("))
    }
}
