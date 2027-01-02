package dev.clavent.assistant

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-12-06, mockups 1-2 (B): the sheet's parts. */
class AssistSheetSourceTest {
    private val sheet = File("src/main/java/dev/clavent/assistant/AssistSheet.kt").readText()

    @Test fun `the activity opens over the app and the lock screen`() {
        val m = File("src/main/AndroidManifest.xml").readText()
        val a = m.substringAfter("android:name=\".assistant.AssistSheetActivity\"").substringBefore("/>")
        assertTrue(a.contains("android:showWhenLocked=\"true\""))
        assertTrue(a.contains("android:turnScreenOn=\"true\""))
        assertTrue(a.contains("android:excludeFromRecents=\"true\""))
        assertTrue(File("src/main/java/dev/clavent/assistant/ClaventAssistSession.kt").readText().contains("AssistSheetActivity"))
    }

    @Test fun `listening, context row, chips, approvals, composer and full screen`() {
        assertTrue(sheet.contains("SmallChat(expanded, onClose)"))
        assertTrue(sheet.contains("startWithVoice = true"))
        assertTrue(sheet.contains("R.string.assist_context"))
        assertTrue(sheet.contains("AssistChips.pick("))
        assertTrue(sheet.contains("PendingApprovals("))
        assertTrue(sheet.contains("ChatComposer("))
        assertTrue(sheet.contains("R.string.assist_full"))
        assertTrue(sheet.contains("SmallTalk(shown, busy, expanded, work)"))
    }

    @Test fun `while thinking the chips go away and locked shows no context row`() {
        assertTrue(sheet.contains("if (!busy"))
        assertTrue(sheet.contains("!locked"))
        assertTrue(sheet.contains("if (locked) lockedRows(items) else items"))
        assertTrue(sheet.contains("tools = if (locked) null else"))
    }

    @Test fun `a call waiting for the owner shows the fingerprint button over the system keyguard`() {
        assertTrue(sheet.contains("ownerGate.asking"))
        assertTrue(sheet.contains("requestDismissKeyguard("))
        assertTrue(sheet.contains("ownerPresent()"))
        assertTrue(sheet.contains("declined()"))
        val session = File("src/main/java/dev/clavent/assistant/ClaventAssistSession.kt").readText()
        assertTrue(session.contains("ownerGate.arm()"))
        assertTrue(session.contains("ownerGate.disarm()"))
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        assertTrue(app.contains("ownerGate.mayAutoUnlock()"))
        assertTrue(app.contains("ownerGate = app.ownerGate::allow"))
        assertTrue(app.contains("Intent.ACTION_USER_PRESENT"))
        // Reopened for the owner's fingerprint, the sheet keeps the running conversation.
        assertTrue(app.contains("AssistSheetActivity.EXTRA_OWNER"))
        assertTrue(File("src/main/java/dev/clavent/assistant/AssistSheetActivity.kt").readText().contains("!intent.getBooleanExtra(EXTRA_OWNER, false)"))
        assertTrue(File("src/main/java/dev/clavent/keepalive/KeepAliveService.kt").readText().contains("ownerGate ="))
    }

    @Test fun `a press on a lock screen starts a fresh chat, an open phone goes on in the one chat and locked messages carry the note`() {
        val a = File("src/main/java/dev/clavent/assistant/AssistSheetActivity.kt").readText()
        assertTrue(a.substringAfter("override fun onNewIntent(").contains("talkFor(app, intent)"))
        assertTrue(a.contains("if (AssistContext.Holder.locked) app.chat.newChat() else app.chat.openMain()"))
        assertTrue(sourceText("src/main/java/dev/clavent/chat/ChatSession.kt").contains("var turnPrefix: () -> String"))
        assertTrue(sourceText("src/main/java/dev/clavent/ClaventApp.kt").contains("chat.turnPrefix = { app.ownerGate.lockedNote().orEmpty() }"))
    }

    @Test fun `its words in both languages`() {
        val en = File("src/main/res/values/strings_chat.xml").readText()
        val tr = File("src/main/res/values-tr/strings_chat.xml").readText()
        listOf("assist_listening", "assist_context", "assist_context_app", "assist_context_close", "assist_full", "assist_summarize", "assist_owner_why", "assist_owner_confirm")
            .forEach { k ->
                assertTrue("en $k", en.contains("name=\"$k\""))
                assertTrue("tr $k", tr.contains("name=\"$k\""))
            }
    }
}
