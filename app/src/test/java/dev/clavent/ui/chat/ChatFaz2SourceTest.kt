package dev.clavent.ui.chat

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Design plan Faz 2 wiring: job card with inline approval, decision chip, result box, next steps, typing hint, bar subtitle. */
class ChatFaz2SourceTest {
    private val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
    private val job = File("src/main/java/dev/clavent/ui/chat/JobStepsCard.kt").readText()

    @Test fun `tool steps show as one job card and the approval opens as a sheet`() {
        assertTrue("JobStepsCard(" in chat)
        assertTrue("PendingApprovals(app.approvals)" in chat)
        assertFalse("ApprovalCard(" in job)
        assertTrue("workNow(" in job)
    }

    @Test fun `reply, chip, next steps and preview are wired`() {
        assertTrue("DecisionChip(" in chat)
        assertTrue("ResultFirst.split(" in chat)
        assertTrue("NextSteps.from(" in chat)
        assertTrue("TypingPreview(" in chat)
        assertTrue("subtitle =" in chat)
    }
}
