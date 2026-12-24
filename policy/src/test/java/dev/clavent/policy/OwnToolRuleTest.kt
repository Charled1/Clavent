package dev.clavent.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** ADR-0109: which calls the rule for the agent's own tools answers itself, and which it leaves to the ordinary ones. */
class OwnToolRuleTest {
    @Test fun `starting a tool is settled here for the chat alone`() {
        assertTrue(OwnToolRule.decides("own_tool_call", EmptyCoroutineContext))
        assertFalse(OwnToolRule.decides("own_tool_call", TaskCalls.MiniApp("m", "M")))
        assertFalse(OwnToolRule.decides("own_tool_call", TaskCalls.Grant("t", emptySet())))
        assertFalse(OwnToolRule.decides("own_tool_call", TaskCalls.AlwaysAsk()))
    }

    @Test fun `a call that no own tool made is none of its business`() {
        assertFalse(OwnToolRule.decides("budget_add", EmptyCoroutineContext))
        assertTrue(OwnToolRule.decides("budget_add", TaskCalls.OwnTool("x", emptySet())))
    }
}
