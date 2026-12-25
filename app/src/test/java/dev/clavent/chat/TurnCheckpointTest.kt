package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class TurnCheckpointTest {
    @Test fun blankReceiptIsUnknownButAttachmentsAreResults() {
        val items =
            listOf(
                ChatItem.User("1", "message"),
                ChatItem.Tool("2", "write", "", " "),
                ChatItem.Tool("3", "capture", "", "", image = "image/png" to "data"),
                ChatItem.Tool("4", "export", "", filePath = "report.pdf"),
            )
        assertEquals(TurnCheckpoint(2, 0, 1), turnCheckpoint(items))
    }

    @Test fun queuedMessagesAndNonErrorFailuresPreserveRecoveryEvidence() {
        val items =
            listOf(
                ChatItem.User("1", "first"),
                ChatItem.Tool("2", "write", "", "effect: CHANGED, verification: UNVERIFIED"),
                ChatItem.User("3", "next", queued = true),
                ChatItem.Tool("4", "write", "", "effect: FAILED"),
                ChatItem.Tool("5", "read", "", "effect: NEEDS_USER"),
                ChatItem.Tool("6", "open", "", "effect: SWITCHED_APP, verification: VERIFIED"),
            )
        assertEquals(TurnCheckpoint(1, 1, 2), turnCheckpoint(items))
        assertEquals(true, turnEvidence(items).needsCheck)
    }

    @Test fun theResumePromptCarriesTheMarkTheEngineLooksFor() {
        assertEquals("[DSH] restarted.", resumePrompt("restarted."))
        assertEquals("[DSH] restarted. 2 results.", resumePrompt("restarted.", "2 results."))
    }

    @Test fun aReopenedChatShowsTheListTheInterruptedTurnWroteLast() {
        val old = StreamEvent.Steps(1, 1, listOf(Step("old", StepState.DONE)))
        val last = StreamEvent.Steps(1, 2, listOf(Step("a", StepState.DONE), Step("b", StepState.PENDING)))
        val user = StreamEvent.UserText("send it")
        assertEquals(last, interruptedSteps(listOf(old, user, old, last, StreamEvent.Text("working"))))
        assertEquals("a list of an earlier request", null, interruptedSteps(listOf(last, user, StreamEvent.Text("hi"))))
        assertEquals("a cleared list", null, interruptedSteps(listOf(user, last, StreamEvent.Steps(0, 0))))
    }

    @Test fun aRefusedTaskDoneIsNoReasonToCheckTheResult() {
        val items =
            listOf(
                ChatItem.User("1", "message"),
                ChatItem.Tool("2", "read", "", "ok"),
                ChatItem.Tool("3", "task_done", "", "Error: task_done was refused: 1 item still open.", isError = true),
                ChatItem.Tool("4", "todo_write", "", "Updated todo list"),
            )
        assertEquals(false, turnEvidence(items).needsCheck)
        assertEquals(true, turnEvidence(items + ChatItem.Tool("5", "write", "", "failed", isError = true)).needsCheck)
    }

    @Test fun countsOnlyTheLatestRequestAndSeparatesUnknowns() {
        val items =
            listOf(
                ChatItem.Tool("0", "old", "prior"),
                ChatItem.User("1", "message"),
                ChatItem.Tool("2", "read", "", "ok"),
                ChatItem.Tool("3", "write", "", "failed", isError = true),
                ChatItem.Tool("4", "send", ""),
            )
        assertEquals(TurnCheckpoint(1, 1, 1), turnCheckpoint(items))
        assertEquals(TurnCheckpoint(0, 0, 0), turnCheckpoint(items.take(1)))
    }
}
