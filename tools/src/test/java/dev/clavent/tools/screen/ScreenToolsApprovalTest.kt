package dev.clavent.tools.screen

import dev.clavent.mcp.ToolContext
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outward screen actions (tap that sends, screen_type with submit) ask through the normal path marked
 * TaskCalls.Outward: ask mode shows the card, auto mode must not approve it, full approval and the quiet
 * window still may (user decision). They are NOT AlwaysAsk — that is reserved for explicit stored ASK rules.
 */
class ScreenToolsApprovalTest {
    private class RecordingContext(var answer: Boolean = true) : ToolContext {
        val alwaysAskSeen = mutableListOf<Boolean>()
        val outwardSeen = mutableListOf<Boolean>()
        val requests = mutableListOf<Pair<String, String>>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            requests += title to detail
            alwaysAskSeen += currentCoroutineContext()[TaskCalls.AlwaysAsk] != null
            outwardSeen += currentCoroutineContext()[TaskCalls.Outward] != null
            return answer
        }
    }

    @Test fun `screen_type submit into a non-search field asks through the normal outward path`() {
        val ctx = RecordingContext()
        assertTrue(runBlocking { OutwardApproval.ask(ctx, "send_title", "detail") })
        assertEquals(listOf(false), ctx.alwaysAskSeen)
        assertEquals(listOf(true), ctx.outwardSeen)
        assertEquals(listOf("send_title" to "detail"), ctx.requests)
    }

    @Test fun `an outward denial is returned as-is`() {
        val ctx = RecordingContext(answer = false)
        assertFalse(runBlocking { OutwardApproval.ask(ctx, "t", "d") })
        assertEquals(listOf(true), ctx.outwardSeen)
    }

    @Test fun `typing without submit, and search submits, do not ask`() {
        assertTrue(OutwardApproval.typeNeedsAsk(submit = true, searchField = false))
        assertFalse(OutwardApproval.typeNeedsAsk(submit = true, searchField = true))
        assertFalse(OutwardApproval.typeNeedsAsk(submit = false, searchField = false))
        assertFalse(OutwardApproval.typeNeedsAsk(submit = false, searchField = true))
    }
}
