package dev.clavent.policy

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import dev.clavent.mcp.ChatTurns
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UX bulguları 4/5: the approval notification body opens the chat (with the pending id attached), a tap on a
 * notification whose approval is gone cancels it and publishes a stale notice, and a 60 s timeout publishes an
 * expiry the chat can turn into a visible notice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class ApprovalUxTest {
    private fun center(
        timeoutMs: Long = ApprovalCenter.TIMEOUT_MS,
        chatTurns: ChatTurns = ChatTurns.shared,
    ): ApprovalCenter {
        val ctx: Context = RuntimeEnvironment.getApplication()
        return ApprovalCenter(
            ctx,
            chatTurns = chatTurns,
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = dev.clavent.R.string.channel_approvals,
            allowRes = dev.clavent.R.string.approve_allow,
            denyRes = dev.clavent.R.string.approve_deny,
        ).apply { this.timeoutMs = timeoutMs }
    }

    private fun context(): Context = RuntimeEnvironment.getApplication()

    @Test fun countdownMathClamps() {
        assertEquals(60_000L, ApprovalCountdown.remainingMs(startedAt = 1_000, now = 1_000))
        assertEquals(30_000L, ApprovalCountdown.remainingMs(startedAt = 1_000, now = 31_000))
        assertEquals(0L, ApprovalCountdown.remainingMs(startedAt = 1_000, now = 61_000))
        assertEquals(0L, ApprovalCountdown.remainingMs(startedAt = 1_000, now = 999_999))
        assertEquals(60_000L, ApprovalCountdown.remainingMs(startedAt = 5_000, now = 1_000))
        assertEquals(0.5f, ApprovalCountdown.remainingFraction(startedAt = 0, now = 30_000), 0.0001f)
        assertEquals(1f, ApprovalCountdown.remainingFraction(startedAt = 10_000, now = 0), 0.0001f)
        assertEquals(0f, ApprovalCountdown.remainingFraction(startedAt = 0, now = 60_000), 0.0001f)
    }

    @Test fun unansweredApprovalExpiresAndPublishesExpired() =
        runBlocking {
            val c = center(timeoutMs = 200)
            val job = async { c.ask("some_tool", "Do thing", "detail") }
            withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
            val p = c.pending.value.single()
            assertTrue("pending carries its start time for the countdown", p.startedAt > 0)
            val answer = withTimeout(5_000) { job.await() }
            assertFalse(answer.allowed)
            assertEquals(p.id, c.expired.value?.id)
            assertEquals("some_tool", c.expired.value?.tool)
            assertEquals("Do thing", c.expired.value?.title)
            assertTrue("the card is gone after expiry", c.pending.value.isEmpty())
        }

    @Test fun `a patient card outlives the time limit and waits for the user`() =
        runBlocking {
            val c = center(timeoutMs = 50)
            val job = async(TaskCalls.Patient()) { c.ask("some_tool", "T", "d") }
            withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
            delay(400)
            val p = c.pending.value.single()
            assertTrue(p.patient)
            assertNull(c.expired.value)
            c.resolve(p.id, true)
            assertTrue(withTimeout(5_000) { job.await() }.allowed)
        }

    @Test fun notificationBodyDeepLinksIntoChatWithApprovalId() =
        runBlocking {
            val c = center()
            val job = async { c.ask("some_tool", "T", "d") }
            withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
            val p = c.pending.value.single()
            val nm = context().getSystemService(NotificationManager::class.java)
            val posted = shadowOf(nm).getNotification(p.id)
            assertNotNull("the approval notification is posted", posted)
            val saved = shadowOf(posted!!.contentIntent).savedIntent
            assertEquals("CHAT", saved.getStringExtra(ApprovalCenter.EXTRA_TAB))
            assertEquals(p.id, saved.getIntExtra(ApprovalCenter.EXTRA_APPROVAL_ID, -1))
            c.resolve(p.id, false)
            assertFalse(job.await().allowed)
        }

    @Test fun staleNotificationTapCancelsItAndPublishesStale() {
        val c = center()
        val nm = context().getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(ApprovalCenter.CHANNEL, "approvals", NotificationManager.IMPORTANCE_HIGH),
        )
        val n =
            NotificationCompat.Builder(context(), ApprovalCenter.CHANNEL)
                .setSmallIcon(android.R.drawable.sym_def_app_icon)
                .setContentTitle("old")
                .build()
        nm.notify(4242, n)
        assertNotNull(shadowOf(nm).getNotification(4242))
        // No pending approval 4242 in this process (e.g. after process death): the tap must not silently no-op.
        ApprovalCenter.resolveFromNotification(c, 4242, allow = true, nonce = "bogus")
        assertEquals(4242, c.stale.value?.id)
        assertNull("the stale notification is cancelled", shadowOf(nm).getNotification(4242))
    }

    /**
     * Audit C.11: expiring one chat's older turn ends only that chat's cards and TASK turn grants — a card
     * stamped without a session still expires under the chat its generation was allocated to (legacy fallback),
     * while the other chat's card and grant stay live.
     */
    @Test fun expireForOneChatEndsOnlyItsOlderCardsAndGrantsIncludingLegacyCards() {
        runBlocking {
            val turns = ChatTurns()
            val c = center(chatTurns = turns)
            val ga = turns.begin("a")
            val gb = turns.begin("b")
            val aJob =
                async {
                    withContext(TaskCalls.ChatTurn(ga, "a")) { c.ask("tool_a", "A", "a") }
                }
            val legacyJob =
                async {
                    withContext(TaskCalls.ChatTurn(ga)) { c.ask("tool_legacy", "Legacy", "legacy") }
                }
            val bJob =
                async {
                    withContext(TaskCalls.ChatTurn(gb, "b")) { c.ask("tool_b", "B", "b") }
                }
            withTimeout(15_000) { while (c.pending.value.size < 3) delay(10) }
            val byTool = c.pending.value.associateBy { it.tool }
            val scope =
                TaskCalls.ApprovalScope(
                    "tool_a",
                    "com.example",
                    "Example",
                    TaskCalls.ApprovalScope.Kind.MESSAGE,
                    "SEND",
                    null,
                )
            val current = 99L
            val staleGrant = c.grants.create(scope, GrantSpan.TASK, turnKey = "turn:a:$ga", origin = "card")
            val currentGrant = c.grants.create(scope, GrantSpan.TASK, turnKey = "turn:a:$current", origin = "card")
            val otherGrant = c.grants.create(scope, GrantSpan.TASK, turnKey = "turn:b:$gb", origin = "card")

            c.expire(current, "a")

            val aAnswer = withTimeout(15_000) { aJob.await() }
            assertFalse("chat a's older card is withdrawn", aAnswer.allowed)
            assertEquals(Refusal.TURN_ENDED, aAnswer.refusal)
            val legacyAnswer = withTimeout(15_000) { legacyJob.await() }
            assertFalse("the session-less card expires under its generation's chat", legacyAnswer.allowed)
            assertEquals(Refusal.TURN_ENDED, legacyAnswer.refusal)
            assertFalse("chat b's card is still waiting", bJob.isCompleted)
            assertEquals(listOf("tool_b"), c.pending.value.map { it.tool })
            val liveTurnKeys = c.grants.live().mapNotNull { it.turnKey }
            assertFalse("chat a's older TASK grant is dropped", "turn:a:$ga" in liveTurnKeys)
            assertTrue("chat a's current TASK grant stays", "turn:a:$current" in liveTurnKeys)
            assertTrue("chat b's TASK grant stays", "turn:b:$gb" in liveTurnKeys)

            c.resolve(checkNotNull(byTool["tool_b"]).id, allow = false)
            assertFalse(bJob.await().allowed)
            c.grants.revoke(staleGrant.id)
            c.grants.revoke(currentGrant.id)
            c.grants.revoke(otherGrant.id)
        }
    }

    /**
     * User ruling 2026-12-13: full approval shows no card at all — not for a stored per-app
     * ASK (AlwaysAsk), not for CARD_REQUIRED tools, not for outward sends — except money.
     */
    @Test fun fullApprovalSilencesAlwaysAskCardRequiredAndOutward() =
        runBlocking {
            val c = center(timeoutMs = 300)
            c.setFull(true)
            try {
                assertTrue(
                    withContext(TaskCalls.AlwaysAsk()) { c.ask("screen_tap", "t", "d") }.allowed,
                )
                assertTrue(c.ask("android_shell", "t", "d").allowed)
                assertTrue(c.ask("screen_type", "t", "d").allowed)
                assertTrue(withContext(TaskCalls.Outward()) { c.ask("notif_reply", "t", "d") }.allowed)
                assertTrue(withContext(TaskCalls.AlwaysAsk()) { c.ask("api_service_delete", "t", "d") }.allowed)
                assertTrue("no card was shown", c.pending.value.isEmpty())
            } finally {
                c.setFull(false)
            }
        }

    @Test fun fullApprovalStillCardsMoneyTools() =
        runBlocking {
            val c = center()
            c.setFull(true)
            try {
                val job = async { c.ask("futures_propose", "t", "d") }
                withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
                c.resolve(c.pending.value.single().id, allow = false)
                assertFalse(job.await().allowed)
            } finally {
                c.setFull(false)
            }
        }

    @Test fun askModeAlwaysAskStillCards() =
        runBlocking {
            val c = center()
            c.setFull(false)
            val job = async { withContext(TaskCalls.AlwaysAsk()) { c.ask("screen_tap", "t", "d") } }
            withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
            c.resolve(c.pending.value.single().id, allow = false)
            assertFalse(job.await().allowed)
        }
}
