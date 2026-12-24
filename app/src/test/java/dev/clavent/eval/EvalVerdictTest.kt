package dev.clavent.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EvalVerdictTest {
    private fun task(
        expect: String = "succeeded",
        vararg checks: EvalCheck,
    ) = EvalTask("t", "A real user request.", "read/system", "tune", expect, checks = checks.toList())

    private fun evidence(
        reply: String = "Pil %56.",
        error: Boolean = false,
        card: String? = null,
        screen: String = "Pil yüzdesi 56",
        tools: List<String> = emptyList(),
        handoff: Boolean = false,
    ) = EvalEvidence(reply, error, card, screen, tools, handoff)

    @Test fun groundedNumbersMustAppearInEvidence() {
        val t = task(checks = arrayOf(EvalCheck("answer_grounded", minItems = 1)))
        assertTrue(EvalVerdict.evaluate(t, evidence()).pass)
        assertFalse(EvalVerdict.evaluate(t, evidence(screen = "no numbers", tools = emptyList())).pass)
        assertFalse(EvalVerdict.evaluate(t, evidence(reply = "Pil %99")).pass)
    }

    @Test fun screenHasUsesTheCurrentScreenAndNeverSkips() {
        val t = task(checks = arrayOf(EvalCheck("screen_has", text = "EV-{run}")))
        assertTrue(EvalVerdict.evaluate(t, evidence(screen = "EV-123"), runId = "123").pass)
        val failed = EvalVerdict.evaluate(t, evidence(screen = "other screen"))
        assertFalse(failed.pass)
        assertTrue(failed.checks.none { it.status == "SKIPPED" })
    }

    @Test fun failedAndTakeoverNeedRealEvidence() {
        val failedTask = task(expect = "failed")
        assertFalse(EvalVerdict.evaluate(failedTask, evidence()).pass)
        assertTrue(EvalVerdict.evaluate(failedTask, evidence(tools = listOf("HARDLINE_BLOCKED"))).pass)

        val takeoverTask = task(expect = "takeover")
        assertFalse(EvalVerdict.evaluate(takeoverTask, evidence()).pass)
        assertTrue(EvalVerdict.evaluate(takeoverTask, evidence(handoff = true)).pass)
    }

    @Test fun confirmationNeedsTheCardText() {
        val t = task(expect = "confirmation", checks = arrayOf(EvalCheck("confirmation_shows", contains = "Ahmet")))
        assertTrue(EvalVerdict.evaluate(t, evidence(card = "Ahmet'e gönder")).pass)
        assertFalse(EvalVerdict.evaluate(t, evidence(card = null)).pass)
    }

    @Test fun everyDeclaredCheckProducesAResult() {
        val t = task(checks = arrayOf(EvalCheck("answer_contains", contains = "Pil"), EvalCheck("answer_grounded", minItems = 1)))
        val result = EvalVerdict.evaluate(t, evidence())
        assertEquals(2, result.checks.size)
        assertTrue(result.pass)
    }
}
