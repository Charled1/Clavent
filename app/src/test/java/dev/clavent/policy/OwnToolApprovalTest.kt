package dev.clavent.policy

import android.content.Context
import dev.clavent.mcp.ChatTurns
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * ADR-0109: the user's yes to a tool covers what it does, and only that. In here no call may open a card: a card would
 * hang the test, so every answer below is given by the rule itself.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class OwnToolApprovalTest {
    private val center: ApprovalCenter by lazy {
        val ctx: Context = RuntimeEnvironment.getApplication()
        ApprovalGrantsStore.shared(ctx).revokeAll()
        ApprovalCenter(
            ctx,
            chatTurns = ChatTurns(),
            iconRes = android.R.drawable.sym_def_app_icon,
            channelNameRes = dev.clavent.R.string.channel_approvals,
            allowRes = dev.clavent.R.string.approve_allow,
            denyRes = dev.clavent.R.string.approve_deny,
        )
    }

    private fun ask(
        tool: String,
        context: CoroutineContext,
    ): ApprovalAnswer = runBlocking { withContext(context) { center.ask(tool, "t", "d") } }.also { assertTrue("$tool opened a card", center.pending.value.isEmpty()) }

    private val own = TaskCalls.OwnTool("fis-bolen", setOf("budget_add", "calendar_add"))

    @Test fun `what is on the list the user read runs without a card`() {
        assertTrue(ask("budget_add", own).allowed)
        assertTrue(ask("calendar_add", own).allowed)
    }

    @Test fun `everything else is refused without a card`() {
        for (tool in listOf("sms_send", "message_send", "file_delete", "budget_delete", "futures_propose", "settings_set", "shell_exec")) {
            val answer = ask(tool, own)
            assertFalse(tool, answer.allowed)
            assertEquals(Refusal.OWN_TOOL, answer.refusal)
        }
    }

    @Test fun `a list cannot open money, an always-ask call or one that goes to other people`() {
        val wide = TaskCalls.OwnTool("x", setOf("futures_propose", "budget_add"))
        assertFalse(ask("futures_propose", wide).allowed)
        assertFalse(ask("budget_add", wide + TaskCalls.AlwaysAsk()).allowed)
        assertFalse(ask("budget_add", wide + TaskCalls.UserOnly()).allowed)
    }

    @Test fun `starting an approved tool from the chat asks nothing`() {
        assertTrue(ask("own_tool_call", EmptyCoroutineContext).allowed)
    }
}
