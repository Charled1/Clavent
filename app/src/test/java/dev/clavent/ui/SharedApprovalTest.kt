package dev.clavent.ui

import dev.clavent.policy.ApprovalCenter
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedApprovalTest {
    @Test fun sameDecisionHasSameCardRegardlessOfOrigin() {
        for (tool in listOf("notif_reply", "transfer", "sign", "delete")) {
            val task = ApprovalCenter.Pending(1, tool, "title", "detail", CompletableDeferred())
            val chat = task.copy(session = "chat", id = 2)
            val draft = task.copy(id = 3, turnKey = "draft")
            val expected = approvalPresentation(task)
            assertEquals(expected, approvalPresentation(chat))
            assertEquals(expected, approvalPresentation(draft))
            assertEquals(ApprovalLook.needsBiometric(ApprovalLook.kind(tool)), expected.biometric)
            assertEquals(ApprovalLook.quietable(ApprovalLook.kind(tool)), expected.quietable)
            assertEquals(task.options, expected.options)
            assertFalse(task.answer.isCompleted)
        }
    }

    @Test fun onlyConfirmedAnswersShowAcknowledgement() {
        val answer = CompletableDeferred<Boolean>()
        assertFalse(confirmedApproval(answer))
        answer.complete(true)
        assertTrue(confirmedApproval(answer))
        assertFalse(confirmedApproval(CompletableDeferred(false)))
        assertFalse(confirmedApproval(CompletableDeferred<Boolean>().also { it.cancel() }))
    }
}
