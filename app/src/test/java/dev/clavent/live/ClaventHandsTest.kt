@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.clavent.live

import dev.clavent.assistant.Narration
import dev.clavent.chat.ChatItem
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PauseGate
import dev.clavent.policy.ApprovalCenter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One request of the talk is one turn of the open chat. */
class ClaventHandsTest {
    private class Chat : LiveChat {
        override val items = MutableStateFlow<List<ChatItem>>(listOf(ChatItem.User("u0", "eski"), ChatItem.Assistant("a0", "eski yanıt")))
        override val busy = MutableStateFlow(false)
        val sent = mutableListOf<String>()
        var stops = 0

        override fun session() = "s1"

        override fun send(text: String) {
            sent += text
            items.value += ChatItem.User("u${sent.size}", text)
            busy.value = true
        }

        override fun stop() {
            stops++
            busy.value = false
        }

        fun line(
            key: String,
            text: String,
        ) {
            items.value += ChatItem.Assistant(key, text)
        }
    }

    private val chat = Chat()
    private val cards = MutableStateFlow<List<ApprovalCenter.Pending>>(emptyList())
    private val status = MutableStateFlow<String?>(null)
    private val gate = PauseGate()
    private val hands = ClaventHands({ chat }, cards, { Narration.SHORT }, hold = PhoneHold(gate), status = status, patience = "Bakıyorum.")
    private val steps = mutableListOf<LiveStep>()

    private fun TestScope.ask(text: String) =
        backgroundScope.async { hands.run(LiveCall("1", PhoneVoice.ASK, JsonObject(mapOf(PhoneVoice.TEXT to JsonPrimitive(text)))), steps::add) }
            .also { runCurrent() }

    private fun lines() = steps.filterIsInstance<LiveStep.Line>().map { it.text }

    @Test fun `the request is sent as spoken and its reply is the outcome`() =
        runTest {
            val run = ask("Ayran ekle")
            assertTrue(chat.sent.single().startsWith("Ayran ekle"))
            status.value = "Sepeti açıyor"
            runCurrent()
            chat.line("a1", "✓ Ayran eklendi")
            runCurrent()
            chat.line("a2", "Sepetin hazır.")
            chat.busy.value = false
            runCurrent()
            assertEquals(LiveOutcome("Sepetin hazır.", Effect.CHANGED), run.await())
            assertEquals(LiveStep.About("Ayran ekle"), steps.first())
            assertTrue(LiveStep.Doing("Sepeti açıyor") in steps)
            assertEquals(listOf("Ayran eklendi", "Sepetin hazır."), lines())
        }

    @Test fun `a further sentence joins the running turn and its reply is still the outcome`() =
        runTest {
            assertFalse(hands.join("erken", emptyList()))
            val run = ask("İki lahmacun")
            assertTrue(hands.join("bir de ayran", listOf("bir de bayram")))
            assertTrue(chat.sent.last().startsWith("bir de ayran") && "bir de bayram" in chat.sent.last())
            assertEquals(LiveStep.About("İki lahmacun · bir de ayran"), steps.last())
            chat.line("a1", "Hepsi sepette.")
            chat.busy.value = false
            runCurrent()
            assertEquals("Hepsi sepette.", run.await().text)
            assertFalse(hands.join("geç", emptyList()))
        }

    @Test fun `a long silence is broken once, a quick answer is not`() =
        runTest {
            ask("Ayran ekle")
            advanceTimeBy(2_400)
            assertTrue(lines().isEmpty())
            advanceTimeBy(20_000)
            assertEquals(listOf("Bakıyorum."), lines())
            status.value = "Sepeti açıyor"
            advanceTimeBy(40_000)
            assertEquals(listOf("Bakıyorum.", "Sepeti açıyor"), lines())
        }

    @Test fun `an error of the turn is told and counts as failed`() =
        runTest {
            val run = ask("Ayran ekle")
            chat.items.value += ChatItem.Notice("n", "Anahtar geçersiz", isError = true)
            chat.busy.value = false
            runCurrent()
            assertEquals(Effect.FAILED, run.await().effect)
            assertEquals(listOf("Anahtar geçersiz"), lines())
        }

    @Test fun `cutting the call stops the chat's turn`() =
        runTest {
            val run = ask("Ayran ekle")
            run.cancel()
            runCurrent()
            assertEquals(1, chat.stops)
        }

    @Test fun `a card of this chat waits for the user, another chat's does not`() =
        runTest {
            ask("Mesaj gönder")
            cards.value = listOf(card("başka"))
            runCurrent()
            assertFalse(LiveStep.NeedsYou in steps)
            cards.value = listOf(card("s1"))
            runCurrent()
            assertTrue(LiveStep.NeedsYou in steps)
            cards.value = emptyList()
            runCurrent()
            assertTrue(LiveStep.Answered in steps)
        }

    @Test fun `a turn that is still running ends before the request is sent`() =
        runTest {
            chat.busy.value = true
            ask("Ayran ekle")
            assertTrue(chat.sent.isEmpty())
            chat.busy.value = false
            runCurrent()
            assertEquals(1, chat.sent.size)
        }

    @Test fun `a message that never arrives in the chat is a failure`() =
        runTest {
            val deaf =
                object : LiveChat by chat {
                    override fun send(text: String) = Unit
                }
            val run =
                backgroundScope.async {
                    ClaventHands({ deaf }, cards, { Narration.SHORT }, status = status).run(LiveCall("1", PhoneVoice.ASK, JsonObject(emptyMap()))) {}
                }
            advanceTimeBy(21_000)
            runCurrent()
            assertEquals(Effect.FAILED, run.await().effect)
        }

    @Test fun `the user's own pause outlives a takeover`() {
        hands.hold()
        assertTrue(gate.paused.value)
        hands.release()
        assertFalse(gate.paused.value)
        gate.pause()
        hands.hold()
        hands.release()
        assertTrue(gate.paused.value)
    }

    private fun card(session: String) = ApprovalCenter.Pending(1, "sms_send", "Mesaj", "Merhaba", CompletableDeferred(), session = session)
}
