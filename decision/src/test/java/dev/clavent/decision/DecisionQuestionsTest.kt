package dev.clavent.decision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The intent question (ADR-0037 D4) must not read jobs about the user's own data as plain conversation. */
class DecisionQuestionsTest {
    private val intent = DecisionQuestions.intent
    private val all = (intent.instructions + " " + intent.yes + " " + intent.no).lowercase()

    @Test fun `intent id is stable`() {
        assertEquals("phone_action", intent.id)
        assertEquals(DecisionQuestions.INTENT, intent.id)
    }

    @Test fun `yes covers every kind of job, not only acting on the phone`() {
        listOf(
            "screen",
            "app",
            "notification",
            "sms",
            "call",
            "calendar",
            "reminder",
            "budget",
            "health",
            "sports",
            "futures",
            "memory",
            "files",
            "mini app",
            "automation",
            "schedule",
            "web search",
            "code",
            "own data",
        ).forEach { assertTrue("yes text mentions $it", all.contains(it)) }
    }

    @Test fun `no is only tool-free small talk and general knowledge`() {
        val no = intent.no.lowercase()
        assertTrue(no.contains("small talk"))
        assertTrue(no.contains("general knowledge"))
        assertTrue(no.contains("no tool"))
        assertTrue(no.contains("no personal data"))
        assertTrue("a general question alone is not chat-only anymore", !no.contains("asking a general question"))
    }
}
