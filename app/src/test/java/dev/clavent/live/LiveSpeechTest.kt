@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.clavent.live

import dev.clavent.mcp.Effect
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The session's part of a talk on the phone's own voice: words the phone obeys, lines it reads, coughs it forgives. */
class LiveSpeechTest {
    private val provider = FakeLiveProvider()
    private val hands = FakeHands()
    private val player = FakePlayer()

    private fun TestScope.live(): LiveSession {
        val s =
            LiveSession(
                backgroundScope,
                LiveParts(provider, hands, player),
                LiveSetup("", listOf(tool("clavent")), LiveLimits(), LiveRates()),
                { currentTime },
            )
        s.start()
        runCurrent()
        return s
    }

    private fun TestScope.hear(event: LiveEvent) {
        provider.link.say(event)
        runCurrent()
    }

    private fun TestScope.user(text: String) {
        hear(LiveEvent.UserSpeaking)
        hear(LiveEvent.UserSaid(text, final = true))
    }

    @Test fun `a request is asked, an order is obeyed`() =
        runTest {
            val s = live()
            user("İki lahmacun ekle")
            assertEquals(listOf("İki lahmacun ekle"), provider.link.asks())
            hear(call("1", "clavent"))
            user("göster")
            assertEquals(1, hands.shown)
            user("devral")
            assertEquals(LiveHandsState.USER_HAS_IT, s.view.value.hands)
            assertEquals(1, hands.held)
            assertTrue(hands.runs.single().cut)
            user("devam et")
            assertEquals(0, hands.held)
            assertEquals(1, provider.link.asks().size)
        }

    @Test fun `the stop word cuts the work and keeps the talk`() =
        runTest {
            val s = live()
            hear(call("1", "clavent"))
            user("dur")
            assertTrue(hands.runs.single().cut)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
        }

    @Test fun `a line of the work is read and shown`() =
        runTest {
            val s = live()
            hear(LiveEvent.Speech("1", "Menüyü açtım."))
            assertEquals(listOf("Menüyü açtım."), player.said)
            assertEquals("Menüyü açtım.", s.view.value.said)
            assertEquals(LiveVoice.SPEAKING, s.view.value.voice)
        }

    @Test fun `after a cough the reply goes on, with what came meanwhile`() =
        runTest {
            val s = live()
            player.resumable = true
            hear(LiveEvent.Speech("1", "Bir."))
            hear(LiveEvent.UserSpeaking)
            hear(LiveEvent.Speech("1", "İki."))
            assertEquals(listOf("Bir."), player.said)
            hear(LiveEvent.FalseStart)
            assertEquals(listOf("Bir.", "İki."), player.said)
            assertEquals(LiveVoice.SPEAKING, s.view.value.voice)
        }

    @Test fun `after real words the cut reply is over`() =
        runTest {
            live()
            player.resumable = true
            hear(LiveEvent.Speech("1", "Bir."))
            user("Boş ver, ayran ekle")
            hear(LiveEvent.Speech("1", "İki."))
            hear(LiveEvent.FalseStart)
            assertEquals(listOf("Bir."), player.said)
        }

    @Test fun `the summary knows the request by its own words and keeps the strip`() =
        runTest {
            val s = live()
            hear(call("1", "clavent"))
            hands.runs.single().report(LiveStep.About("Ayran ekle"))
            hands.runs.single().report(LiveStep.Doing("Sepeti açıyor"))
            runCurrent()
            assertEquals("Sepeti açıyor", s.view.value.job?.label)
            advanceTimeBy(4_000)
            hands.runs.single().done(effect = Effect.CHANGED)
            runCurrent()
            s.end()
            runCurrent()
            val summary = checkNotNull(s.view.value.summary)
            assertEquals("Ayran ekle", summary.done.single().label)
            assertTrue(summary.tape.any { it.lane == LiveLane.HANDS && it.label == "Sepeti açıyor" })
        }
}
