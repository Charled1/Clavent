package dev.clavent.policy

import android.content.Context
import dev.clavent.mcp.ChatTurns
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Stitch 38: a mini-app call cards in the runner unless that same app remembered that same tool.
 * Chat scoped grants and the quiet window never answer a mini-app call, a must-ask (AlwaysAsk) card
 * beats a remembered tool, and money tools can never be remembered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class MiniAppApprovalTest {
    private fun center(): ApprovalCenter {
        val ctx: Context = RuntimeEnvironment.getApplication()
        ApprovalGrantsStore.shared(ctx).revokeAll()
        return ApprovalCenter(
            ctx,
            chatTurns = ChatTurns(),
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = dev.clavent.R.string.channel_approvals,
            allowRes = dev.clavent.R.string.approve_allow,
            denyRes = dev.clavent.R.string.approve_deny,
        )
    }

    private suspend fun awaitPending(c: ApprovalCenter): ApprovalCenter.Pending {
        withTimeout(5_000) { while (c.pending.value.isEmpty()) delay(10) }
        return c.pending.value.single()
    }

    private fun miniScope(tool: String) = TaskCalls.ApprovalScope(tool, "com.whatsapp", "WhatsApp", TaskCalls.ApprovalScope.Kind.MESSAGE, "SEND", null)

    @Test fun alwaysRemembersOnlyThatAppAndTool() =
        runBlocking {
            val c = center()
            val market = TaskCalls.MiniApp("market", "Market")
            val first = async { withContext(market) { c.ask("notify", "t", "d") } }
            val pending = awaitPending(c)
            assertEquals(
                "the mini card offers once and always",
                listOf(GrantSpan.ONCE, GrantSpan.ALWAYS),
                pending.options,
            )
            assertTrue(pending.miniApp === market)
            c.resolve(pending.id, allow = true, grantSpan = GrantSpan.ALWAYS)
            assertTrue(first.await().allowed)
            assertTrue(c.miniGrants.allows("market", "notify"))

            // Same app, same tool: answered at once, no card.
            assertTrue(withContext(market) { c.ask("notify", "t", "d") }.allowed)
            assertTrue("no second card was shown", c.pending.value.isEmpty())

            // Another app, same tool: still cards.
            val other = async { withContext(TaskCalls.MiniApp("other", "Other")) { c.ask("notify", "t", "d") } }
            c.resolve(awaitPending(c).id, allow = false)
            assertFalse(other.await().allowed)

            // Same app, another tool: still cards.
            val tool = async { withContext(market) { c.ask("calendar_read", "t", "d") } }
            c.resolve(awaitPending(c).id, allow = false)
            assertFalse(tool.await().allowed)
        }

    @Test fun moneyToolsCanNeverBeRemembered() =
        runBlocking {
            val c = center()
            val market = TaskCalls.MiniApp("market", "Market")
            val first = async { withContext(market) { c.ask("futures_propose", "t", "d") } }
            val pending = awaitPending(c)
            assertEquals("a money card stays once-only", listOf(GrantSpan.ONCE), pending.options)
            c.resolve(pending.id, allow = true, verified = true, grantSpan = GrantSpan.ALWAYS)
            assertTrue(first.await().allowed)
            assertFalse("always on a money card stored nothing", c.miniGrants.allows("market", "futures_propose"))

            val second = async { withContext(market) { c.ask("futures_propose", "t", "d") } }
            c.resolve(awaitPending(c).id, allow = false)
            assertFalse(second.await().allowed)
        }

    @Test fun chatGrantsAndQuietWindowNeverAnswerAMiniAppCall() =
        runBlocking {
            val c = center()
            val scope = miniScope("sms_send")
            c.grants.create(scope, GrantSpan.HOUR, turnKey = null, origin = "chat")
            c.quiet.start()
            try {
                val job =
                    async {
                        withContext(TaskCalls.MiniApp("market", "Market") + scope + TaskCalls.Outward()) {
                            c.ask("sms_send", "t", "d")
                        }
                    }
                val pending = awaitPending(c)
                assertEquals(listOf(GrantSpan.ONCE, GrantSpan.ALWAYS), pending.options)
                c.resolve(pending.id, allow = false)
                assertFalse(job.await().allowed)
            } finally {
                c.quiet.clear()
                c.grants.revokeAll()
            }
        }

    @Test fun mustAskStillCardsDespiteARememberedTool() =
        runBlocking {
            val c = center()
            val market = TaskCalls.MiniApp("market", "Market")
            assertTrue(c.miniGrants.remember("market", "notify"))
            val job =
                async {
                    withContext(market + TaskCalls.AlwaysAsk()) { c.ask("notify", "t", "d") }
                }
            val pending = awaitPending(c)
            assertEquals("a must-ask mini card stays once-only", listOf(GrantSpan.ONCE), pending.options)
            c.resolve(pending.id, allow = false)
            assertFalse(job.await().allowed)
        }
}
