package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A proposal lives 15 minutes: the user must hear about it in time, once more before it dies, and not after. */
class ProposalNoticeTest {
    private val created = 1_000_000L

    private fun proposal(
        source: Source = Source.SCAN,
        status: ProposalStatus = ProposalStatus.OPEN,
    ) = Proposal(
        "p1", source, "XRPUSDT", Side.SHORT, 0.938, 0.966, 0.861, 0.96, "s", "r", emptyList(), emptyMap(), emptyList(),
        created, created + Proposal.VALID_FOR_MS,
        GateResult(true, emptyList(), emptyList(), emptyList(), Sizing(21.8, 20.4, 4.1, 0.61, 1.68, 0.02, 2.63)), status,
    )

    @Test
    fun a_scan_proposal_always_alerts_and_a_chat_one_only_while_the_app_is_not_visible() {
        assertTrue(ProposalNotice.alerts(proposal(), appVisible = true))
        assertTrue(ProposalNotice.alerts(proposal(Source.CHAT), appVisible = false))
        assertFalse(ProposalNotice.alerts(proposal(Source.CHAT), appVisible = true))
        assertFalse(ProposalNotice.alerts(proposal(status = ProposalStatus.BLOCKED), appVisible = false))
    }

    @Test
    fun it_reminds_once_five_minutes_before_the_end_only_while_still_open() {
        val p = proposal()
        assertEquals(p.expiresAt - 5 * 60_000L, ProposalNotice.remindAt(p))
        assertTrue(ProposalNotice.reminds(p, p.expiresAt - 60_000L))
        assertFalse(ProposalNotice.reminds(p, p.expiresAt))
        assertFalse(ProposalNotice.reminds(p.copy(status = ProposalStatus.SKIPPED), p.expiresAt - 60_000L))
        assertFalse(ProposalNotice.reminds(null, created))
    }

    @Test
    fun the_notice_counts_down_leaves_at_expiry_and_cannot_approve() {
        val src = File("src/main/java/dev/clavent/futures/FuturesNotifier.kt").readText()
        listOf("setChronometerCountDown(true)", "setTimeoutAfter(", "setWhen(proposal.expiresAt)", "IMPORTANCE_HIGH", "setExactAndAllowWhileIdle(").forEach {
            assertTrue(it, src.contains(it))
        }
        // One action takes a rule change back, the other copies an address; nothing here approves an order.
        assertFalse(src.substringBefore("fun ruleChanged(").contains("addAction("))
        assertEquals(2, src.split("addAction(").size - 1)
    }

    @Test
    fun the_receiver_is_private_and_the_screen_clears_settled_notices() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.substringAfter(".futures.ProposalReminderReceiver").substringBefore("/>").contains("android:exported=\"false\""))
        val screen = File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText()
        assertTrue(screen.contains("onProposalSettled(proposal.id)"))
        assertTrue(screen.contains("onProposalSettled(p.id)"))
    }
}
