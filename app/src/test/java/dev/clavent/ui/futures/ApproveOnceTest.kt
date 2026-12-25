package dev.clavent.ui.futures

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Approve must lock before the prompt opens (HyperOS opens it late; a second tap gave a second prompt and order attempt). */
class ApproveOnceTest {
    private val screen = File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText()
    private val once = screen.substringAfter("fun once(").substringBefore("fun approve(")
    private val approve = screen.substringAfter("fun approve(proposal: Proposal)").substringBefore("val act =")

    @Test
    fun approve_locks_before_the_prompt_and_ignores_a_second_tap() {
        assertTrue(once.contains("if (busy) return"))
        assertTrue(once.indexOf("busy = true") in 0 until once.indexOf("scope.launch"))
        assertTrue(approve.contains("if (proposal.id in handled) return"))
        assertTrue(approve.indexOf("once {") in 0 until approve.indexOf("ConfirmGate.tap("))
    }

    @Test
    fun approve_confirms_the_stored_proposal_not_the_page_copy() {
        val read = approve.indexOf("store.proposal(proposal.id)")
        assertTrue(read in 0 until approve.indexOf("ConfirmGate.tap("))
        assertTrue(approve.contains("ActionBinding.proposal(current)"))
    }

    @Test
    fun the_wait_after_confirming_is_shown_in_both_languages() {
        assertTrue(screen.contains("R.string.futures_checking"))
        listOf("values", "values-tr").forEach { d ->
            assertTrue(d, File("src/main/res/$d/strings.xml").readText().contains("name=\"futures_checking\""))
        }
    }

    @Test
    fun a_card_leaves_the_screen_when_its_attempt_ends_without_waiting_for_the_reload() {
        assertTrue(approve.contains("handled += proposal.id"))
        assertTrue(screen.contains("it.id in handled"))
    }

    /** A hanging order must not hold the emergency stop back. */
    @Test
    fun the_emergency_stop_does_not_wait_for_another_action() {
        val settings = sourceText("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt")
        val stop = settings.substringAfter("stopAll = {").substringBefore("part = onPart")
        assertTrue(stop.contains("scope.launch"))
        assertTrue(stop.contains("emergencyStop()"))
        assertTrue(!stop.contains("once {"))
    }
}
