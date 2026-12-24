package dev.clavent.automation

import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.policy.AutoPolicy
import dev.clavent.policy.TaskCalls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A queued background run always carries `notify_user` (owner-only, quiet-respecting) on top of its
 * snapshot allow-list, so a run can reach its owner even when the task was saved without it.
 */
class TaskRunNotifyUserTest {
    @Test fun dependentStepsRequireAResultAndAMetCondition() {
        assertFalse(canAdvanceChain(true, " Koşul sağlanmadı! "))
        assertFalse(canAdvanceChain(true, "   "))
        assertFalse(canAdvanceChain(false, "data"))
        assertTrue(canAdvanceChain(true, "Dosya hazır"))
    }

    @Test fun `empty allow-list still exposes notify_user and nothing else`() {
        assertEquals(setOf("notify_user"), taskRunTools(emptyList()))
    }

    @Test fun `an unrelated allow-list gains only notify_user`() {
        val allowed = listOf("notif_read", "bash")
        assertEquals(allowed.toSet() + "notify_user", taskRunTools(allowed))
    }

    @Test fun `an already listed notify_user is not duplicated`() {
        assertEquals(setOf("notify_user"), taskRunTools(listOf("notify_user")))
        val prefixed = taskRunTools(setOf("mcp__phone__notify_user"))
        assertEquals(setOf("notify_user"), prefixed.map { it.removePrefix("mcp__phone__") }.toSet())
    }

    @Test fun `notify_user still answers to the task grant verdict`() {
        val calls = TaskCalls()
        val grant = TaskCalls.Grant("t1", taskRunTools(emptyList()))
        assertEquals(
            TaskCalls.Verdict.APPROVE,
            calls.verdict("notify_user", autoActive = false, fullActive = false, grant = grant, phoneMcp = true),
        )
        assertEquals(
            TaskCalls.Verdict.DENY,
            calls.verdict("notif_reply", autoActive = true, fullActive = true, grant = grant, phoneMcp = true),
        )
        assertEquals(
            TaskCalls.Verdict.DENY,
            calls.verdict("sms_send", autoActive = true, fullActive = true, grant = grant, phoneMcp = true),
        )
    }

    @Test fun `auto-approve still needs the notify_user listing`() {
        assertTrue(AutoPolicy.approves("notify_user", autoActive = true, fullActive = false))
        assertFalse(AutoPolicy.approves("notify_user", autoActive = false, fullActive = false))
    }

    @Test fun `a retry is told which steps the last attempt finished`() {
        val steps = listOf(Step("dosyayı bul", StepState.DONE), Step("Ali'ye gönder", StepState.ACTIVE), Step("özet yaz", StepState.PENDING))
        val prompt = taskRunPrompt("gönder", retry = true, previous = steps)
        assertTrue(prompt, prompt.contains("1. [tamam] dosyayı bul\n2. [yarım] Ali'ye gönder\n3. [bekliyor] özet yaz"))
        assertFalse("a first run has no last attempt", taskRunPrompt("gönder", previous = steps).contains("dosyayı bul"))
    }

    @Test fun `a retry prompt stays bounded on a very long list`() {
        val steps = List(500) { Step("x".repeat(1000), StepState.PENDING) }
        assertTrue(taskRunPrompt("gönder", retry = true, previous = steps).length < 10_000)
    }

    @Test fun `run prompt keeps the task prompt and names notify_user`() {
        val prompt = taskRunPrompt("kontrol et")
        assertTrue(prompt.startsWith("kontrol et"))
        assertTrue(prompt.contains("notify_user"))
    }
}
