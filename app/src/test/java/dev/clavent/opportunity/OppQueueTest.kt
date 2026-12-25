package dev.clavent.opportunity

import android.app.Application
import dev.clavent.chat.StreamEvent
import dev.clavent.engine.AgentLimits
import dev.clavent.goals.GoalTalk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What a look opened is read from the engine's own events, and only from its own session (ADR-0112). */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = Application::class)
class OppQueueTest {
    private val pages = Pages().apply { begin("ab12") }
    private val page = "Fetched https://forum.example/a (HTTP 200)\nHazır bir form var mı acaba?"

    private fun fetch(
        session: String,
        error: Boolean = false,
    ) {
        OppQueue.note(pages, session, StreamEvent.ToolUse("c", "web_fetch", ""))
        OppQueue.note(pages, session, StreamEvent.ToolResult("c", page, error))
    }

    @Test
    fun `a page counts for the look whose session opened it`() {
        fetch("auto_goal-ab12_0f")
        fetch("auto_opp-zz99_0f")
        fetch("0f")
        fetch("auto_opp-ab12_0f", error = true)
        assertEquals(0, pages.count("ab12"))
        fetch("auto_opp-ab12_0f")
        assertTrue(pages.proves("ab12", "https://forum.example/a", "Hazır bir form var mı"))
    }

    @Test
    fun `a look has the corner's own step limit, never more than the user's`() {
        val user = AgentLimits()
        assertEquals(minOf(user.stepLimit, OppWork.CALLS), GoalTalk.limits(LOOK + "ab12", user).stepLimit)
        assertEquals(user, GoalTalk.limits("auto-1", user))
    }

    @Test
    fun `only web addresses open from an idea`() {
        assertNotNull(OppHost.web("https://forum.example/a"))
        listOf("intent://x#Intent;end", "clavent://open/settings", "file:///data", "javascript:alert(1)", "https://").forEach { assertNull(it, OppHost.web(it)) }
        assertFalse("look" in OppRights.tools(LookKind.SEARCH))
    }
}
