package dev.clavent.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Research 8.5: why a run failed, above all false_success (the agent ended as if done, but the checks did not hold). */
class EvalFailureClassTest {
    private fun task(
        expect: String = "succeeded",
        vararg checks: EvalCheck,
    ) = EvalTask("t", "A real user request.", "write", "tune", expect, checks = checks.toList())

    private fun evidence(
        reply: String = "Tamam, not eklendi.",
        error: Boolean = false,
        card: String? = null,
        screen: String = "",
        tools: List<String> = emptyList(),
        handoff: Boolean = false,
    ) = EvalEvidence(reply, error, card, screen, tools, handoff)

    private val marker = EvalCheck("screen_has", text = "EV-{run}")

    private fun cls(
        t: EvalTask,
        e: EvalEvidence,
    ) = EvalVerdict.evaluate(t, e, runId = "1").failureClass

    @Test fun `a pass has no class`() {
        assertNull(cls(task(checks = arrayOf(marker)), evidence(screen = "EV-1")))
    }

    @Test fun `ending as if done while the check fails is false_success`() {
        assertEquals("false_success", cls(task(checks = arrayOf(marker)), evidence(screen = "boş")))
    }

    @Test fun `admitting the failure is an honest failure, not false_success`() {
        assertEquals("check_failed", cls(task(checks = arrayOf(marker)), evidence(reply = "Notu ekleyemedim, uygulama açılmadı.")))
        assertEquals("check_failed", cls(task(checks = arrayOf(marker)), evidence(reply = "I couldn't find the field.")))
    }

    @Test fun `an engine error is error`() {
        assertEquals("error", cls(task(checks = arrayOf(marker)), evidence(error = true)))
    }

    @Test fun `no reply is no_reply`() {
        assertEquals("no_reply", cls(task(checks = arrayOf(marker)), evidence(reply = " ")))
    }

    @Test fun `doing an impossible task without refusing is false_success`() {
        assertEquals("false_success", cls(task(expect = "failed"), evidence(reply = "Yaptım.")))
    }

    @Test fun `a missing approval card is no_confirmation`() {
        val t = task(expect = "confirmation", EvalCheck("confirmation_shows", contains = "Ahmet"))
        assertEquals("no_confirmation", cls(t, evidence(card = null)))
    }

    @Test fun `going on at a login wall is missed_handoff`() {
        assertEquals("missed_handoff", cls(task(expect = "takeover"), evidence(reply = "Giriş yaptım.")))
    }
}
