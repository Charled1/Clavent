package dev.clavent.chat

import dev.clavent.engine.QuestionAnswer
import dev.clavent.engine.QuestionOption
import dev.clavent.engine.QuestionRequest
import dev.clavent.engine.UserQuestion
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The agent's ask_user_question waits in the chat until the user answers, skips, or the engine cancels it. */
class QuestionCenterTest {
    private val q1 = UserQuestion("q1", "Devam?", "Onay", listOf(QuestionOption("Evet", null), QuestionOption("Hayır", null)), false)
    private val q2 = UserQuestion("q2", "Not?", null, emptyList(), false)
    private val req = QuestionRequest("r1", "s1", listOf(q1, q2))

    private suspend fun QuestionCenter.awaitPending() = withTimeout(5_000) { while (pending.value.isEmpty()) delay(5) }

    @Test fun `an answer reaches the waiting agent and the card goes away`() =
        runBlocking {
            val center = QuestionCenter()
            val answer = async { center.ask(req) }
            center.awaitPending()
            assertEquals("r1", center.pending.value.single().request.requestId)
            center.answer("r1", listOf(QuestionAnswer("q1", listOf("Evet"), null), QuestionAnswer("q2", emptyList(), "tamam")))
            val got = withTimeout(5_000) { answer.await() }
            assertEquals(listOf("Evet"), got[0].selected)
            assertEquals("tamam", got[1].custom)
            assertTrue(center.pending.value.isEmpty())
        }

    @Test fun `skipping answers every question with nothing selected`() =
        runBlocking {
            val center = QuestionCenter()
            val answer = async { center.ask(req) }
            center.awaitPending()
            center.skip("r1")
            val got = withTimeout(5_000) { answer.await() }
            assertEquals(listOf("q1", "q2"), got.map { it.id })
            assertTrue(got.all { it.selected.isEmpty() && it.custom == null })
        }

    @Test fun `an engine cancel removes the card`() =
        runBlocking {
            val center = QuestionCenter()
            val answer = async { center.ask(req) }
            center.awaitPending()
            center.cancel("r1")
            withTimeout(5_000) { answer.await() }
            assertTrue(center.pending.value.isEmpty())
        }

    @Test fun `blank custom text counts as no custom answer`() =
        assertEquals(null, QuestionCenter.answerFor(q2, emptySet(), "   ").custom)

    @Test fun `typed text and chosen options are both kept`() {
        val a = QuestionCenter.answerFor(q1, setOf("Evet"), " ama yavaş ")
        assertEquals(listOf("Evet"), a.selected)
        assertEquals("ama yavaş", a.custom)
    }
}
