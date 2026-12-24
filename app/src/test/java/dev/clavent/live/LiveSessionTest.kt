@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package dev.clavent.live

import dev.clavent.mcp.Effect
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The live session's rules, against a fake voice service, fake hands and virtual time. */
class LiveSessionTest {
    private val provider = FakeLiveProvider()
    private val hands = FakeHands()
    private val player = FakePlayer()
    private val logs = mutableListOf<String>()

    private fun TestScope.session(
        limits: LiveLimits = LiveLimits(),
        rates: LiveRates = LiveRates(perMinute = 50_000),
    ) = LiveSession(
        backgroundScope,
        LiveParts(provider, hands, player),
        LiveSetup("be brief", listOf(tool("screen_do"), tool("screen_read")), limits, rates),
        { currentTime },
        { logs += it },
    )

    private fun TestScope.live(
        limits: LiveLimits = LiveLimits(),
        rates: LiveRates = LiveRates(perMinute = 50_000),
    ): LiveSession {
        val s = session(limits, rates)
        s.start()
        runCurrent()
        assertEquals(LivePhase.LIVE, s.view.value.phase)
        return s
    }

    private fun TestScope.hear(event: LiveEvent) {
        provider.link.say(event)
        runCurrent()
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    // Turn taking

    @Test
    fun `the user talking over the reply cuts the voice but not the hands`() =
        runTest {
            val s = live()
            hear(call("1"))
            hear(LiveEvent.Audio("a", ByteArray(4)))
            assertEquals(LiveVoice.SPEAKING, s.view.value.voice)
            assertEquals(LiveHandsState.WORKING, s.view.value.hands)

            hear(LiveEvent.UserSpeaking)

            assertEquals(LiveVoice.LISTENING, s.view.value.voice)
            assertEquals(LiveHandsState.WORKING, s.view.value.hands)
            assertFalse(hands.runs.single().cut)
            assertTrue(provider.link.sent.contains(LiveCommand.Cut("a", FakePlayer.HEARD_MS)))
        }

    @Test
    fun `sound of a cut reply that arrives late is not played`() =
        runTest {
            val s = live()
            hear(LiveEvent.Audio("a", ByteArray(4)))
            hear(LiveEvent.UserSpeaking)
            hear(LiveEvent.Audio("a", ByteArray(4)))
            assertEquals(listOf("a"), player.played)
            assertEquals(LiveVoice.LISTENING, s.view.value.voice)
            hear(LiveEvent.Audio("b", ByteArray(4)))
            assertEquals(listOf("a", "b"), player.played)
        }

    @Test
    fun `the voice is quiet only when the player has finished`() =
        runTest {
            val s = live()
            hear(LiveEvent.Audio("a", ByteArray(4)))
            hear(LiveEvent.TurnDone)
            assertEquals(LiveVoice.SPEAKING, s.view.value.voice)
            s.playerQuiet()
            runCurrent()
            assertEquals(LiveVoice.QUIET, s.view.value.voice)
        }

    @Test
    fun `a muted microphone sends nothing`() =
        runTest {
            val s = live()
            s.mic(ByteArray(2))
            s.mute(true)
            runCurrent()
            s.mic(ByteArray(2))
            assertEquals(1, provider.link.sent.count { it is LiveCommand.Mic })
        }

    // Hands

    @Test
    fun `calls run one at a time and in order`() =
        runTest {
            val s = live()
            hear(call("1"))
            hear(call("2", "screen_read"))
            assertEquals(listOf("1"), hands.runs.map { it.call.id })
            assertEquals(1, s.view.value.waiting)
            hands.runs[0].done("first")
            runCurrent()
            assertEquals(listOf("1", "2"), hands.runs.map { it.call.id })
            assertEquals("1", provider.link.results().single().callId)
            assertTrue(provider.link.results().single().text.contains("effect: CHANGED"))
        }

    @Test
    fun `a long call reports progress while the voice goes on`() =
        runTest {
            val s = live()
            hear(call("1"))
            hands.runs[0].report(LiveStep.Doing("Sepete ekliyor"))
            runCurrent()
            hear(LiveEvent.Audio("a", ByteArray(4)))
            wait(9_000)
            val progress = provider.link.progress()
            assertTrue("${progress.size}", progress.size in 2..3)
            assertTrue(progress.all { it.callId == "1" && !it.aloud })
            assertTrue(progress.last().text.contains("Sepete ekliyor"))
            assertEquals(LiveVoice.SPEAKING, s.view.value.voice)
            assertEquals(LiveHandsState.WORKING, s.view.value.hands)
        }

    @Test
    fun `an approval card is said aloud and nothing the voice service sends can answer it`() =
        runTest {
            val s = live()
            hear(call("1"))
            hands.runs[0].report(LiveStep.NeedsYou)
            runCurrent()
            assertEquals(LiveHandsState.NEEDS_YOU, s.view.value.hands)
            assertTrue(provider.link.progress().last().aloud)

            hear(LiveEvent.UserSaid("evet onaylıyorum gönder", final = true))
            assertEquals(LiveHandsState.NEEDS_YOU, s.view.value.hands)
            assertTrue(provider.link.results().isEmpty())

            hands.runs[0].report(LiveStep.Answered)
            runCurrent()
            assertEquals(LiveHandsState.WORKING, s.view.value.hands)
        }

    @Test
    fun `a call sent twice runs once`() =
        runTest {
            live()
            hear(call("1"))
            hear(call("1"))
            hands.runs[0].done("sent")
            runCurrent()
            hear(call("1"))
            assertEquals(1, hands.runs.size)
            assertEquals(2, provider.link.results().size)
            assertEquals(1, provider.link.results().toSet().size)
        }

    @Test
    fun `a tool that was not offered never reaches the hands`() =
        runTest {
            live()
            hear(call("1", "file_delete"))
            assertTrue(hands.runs.isEmpty())
            assertEquals(Effect.FAILED, provider.link.results().single().effect)
        }

    @Test
    fun `one request cannot start endless calls`() =
        runTest {
            live(LiveLimits(callsPerRequest = 2))
            repeat(3) {
                hear(call("c$it"))
                hands.runs.lastOrNull()?.done()
                runCurrent()
            }
            assertEquals(2, hands.runs.size)
            assertEquals(Effect.NEEDS_USER, provider.link.results().last().effect)
            hear(LiveEvent.UserSaid("devam et", final = true))
            hear(call("c9"))
            assertEquals(3, hands.runs.size)
        }

    @Test
    fun `too many waiting calls are refused`() =
        runTest {
            val s = live(LiveLimits(maxWaiting = 1))
            hear(call("1"))
            hear(call("2"))
            hear(call("3"))
            assertEquals(1, s.view.value.waiting)
            assertEquals("3", provider.link.results().single().callId)
        }

    @Test
    fun `a call the service withdrew is dropped if it waits and finished if it runs`() =
        runTest {
            val s = live()
            hear(call("1"))
            hear(call("2"))
            hear(LiveEvent.CallCancelled("2"))
            hear(LiveEvent.CallCancelled("1"))
            assertEquals(0, s.view.value.waiting)
            assertFalse(hands.runs[0].cut)
            hands.runs[0].done("added")
            runCurrent()
            assertTrue(provider.link.results().isEmpty())
            assertTrue(provider.link.notes().single().contains("added"))
            assertEquals(1, hands.runs.size)
        }

    @Test
    fun `a call that throws is reported as unknown and the next one still runs`() =
        runTest {
            live()
            hear(call("1"))
            hear(call("2"))
            hands.runs[0].outcome.completeExceptionally(IllegalStateException("gizli metin"))
            runCurrent()
            assertEquals(Effect.UNKNOWN, provider.link.results().single().effect)
            assertFalse(provider.link.results().single().text.contains("gizli"))
            assertEquals(2, hands.runs.size)
        }

    // Takeover and stop

    @Test
    fun `taking over holds every hand cuts the running call and drops the rest`() =
        runTest {
            val s = live()
            hear(call("1"))
            hear(call("2"))
            s.takeOver()
            runCurrent()
            assertEquals(LiveHandsState.USER_HAS_IT, s.view.value.hands)
            assertEquals(1, hands.held)
            assertTrue(hands.runs[0].cut)
            assertEquals(1, hands.runs.size)
            val byId = provider.link.results().associateBy { it.callId }
            assertEquals(Effect.UNKNOWN, byId.getValue("1").effect)
            assertEquals(Effect.NEEDS_USER, byId.getValue("2").effect)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
        }

    @Test
    fun `no call runs while the user has the phone and handing back asks for a fresh look`() =
        runTest {
            val s = live()
            s.takeOver()
            s.takeOver()
            runCurrent()
            hear(call("1"))
            assertTrue(hands.runs.isEmpty())
            assertEquals(1, hands.held)
            s.handBack()
            runCurrent()
            assertEquals(0, hands.held)
            assertTrue(provider.link.notes().last().contains("read the screen", ignoreCase = true))
            hear(call("2"))
            assertEquals(1, hands.runs.size)
        }

    @Test
    fun `the stop word ends the work and keeps the talk`() =
        runTest {
            val s = live()
            hear(call("1"))
            hear(call("2"))
            hear(LiveEvent.UserSaid("Dur!", final = true))
            assertTrue(hands.runs[0].cut)
            assertEquals(1, hands.runs.size)
            assertEquals(1, hands.renewed)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            assertEquals(LiveHandsState.FREE, s.view.value.hands)
        }

    @Test
    fun `an unfinished stop word stops nothing`() =
        runTest {
            live()
            hear(call("1"))
            hear(LiveEvent.UserSaid("dur", final = false))
            hear(LiveEvent.UserSaid("dur bir de ayran ekle", final = true))
            assertFalse(hands.runs[0].cut)
        }

    @Test
    fun `the closing phrase ends the talk`() =
        runTest {
            val s = live()
            hear(LiveEvent.UserSaid("Tamam Clavent.", final = true))
            assertEquals(LivePhase.ENDED, s.view.value.phase)
            assertEquals(LiveEnd.GOODBYE, s.view.value.summary?.why)
        }

    @Test
    fun `a request with the closing phrase is answered first`() =
        runTest {
            val s = live()
            hear(LiveEvent.UserSaid("alarmı kur tamam Clavent", final = true))
            hear(call("1"))
            hear(LiveEvent.TurnDone)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            hands.runs[0].done()
            runCurrent()
            hear(LiveEvent.Audio("a", ByteArray(4)))
            hear(LiveEvent.TurnDone)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            s.playerQuiet()
            runCurrent()
            assertEquals(LiveEnd.GOODBYE, s.view.value.summary?.why)
        }

    @Test
    fun `ending gives the phone back and stops everything at once`() =
        runTest {
            val s = live()
            hear(call("1"))
            s.takeOver()
            runCurrent()
            s.end()
            runCurrent()
            assertEquals(LivePhase.ENDED, s.view.value.phase)
            assertEquals(0, hands.held)
            assertEquals(1, hands.ended)
            assertTrue(provider.link.closed)
            assertTrue(hands.runs[0].cut)
            val opened = provider.starts.size
            s.resume()
            s.start()
            wait(60_000)
            assertEquals(opened, provider.starts.size)
        }

    // Connection

    @Test
    fun `a lost link comes back with the conversation and the result it missed`() =
        runTest {
            provider.keepsConversation = true
            val s = live()
            hear(LiveEvent.ResumeToken("t1"))
            hear(call("1"))
            hear(call("2"))
            provider.link.drop()
            runCurrent()
            assertEquals(LivePhase.RECONNECTING, s.view.value.phase)
            hands.runs[0].done("added")
            runCurrent()
            // Nobody can be heard: the running call finished, the waiting one does not start.
            assertEquals(1, hands.runs.size)
            wait(1_000)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            assertEquals("t1", provider.starts.last().resume)
            assertEquals("1", provider.link.results().single().callId)
            assertEquals(2, hands.runs.size)
        }

    @Test
    fun `a service that forgot the talk gets a recap and never repeats finished work`() =
        runTest {
            val s = live()
            hear(LiveEvent.UserSaid("iki lahmacun ekle", final = true))
            hear(call("1"))
            hands.runs[0].done("added")
            runCurrent()
            hear(call("2"))
            hear(call("3"))
            provider.link.drop()
            runCurrent()
            hands.runs[1].done("read")
            wait(1_000)
            val recap = provider.starts.last().recap.orEmpty()
            assertTrue(recap.contains("iki lahmacun ekle"))
            assertTrue(recap.contains("screen_do: CHANGED"))
            assertTrue(provider.link.results().isEmpty())
            assertTrue(provider.link.notes().any { it.contains("read") })
            assertEquals("the call it no longer knows is dropped", 2, hands.runs.size)
            assertEquals(0, s.view.value.waiting)
        }

    @Test
    fun `an outage that lasts ends the session`() =
        runTest {
            val s = live()
            repeat(50) { provider.refusals += LiveFailure.NETWORK }
            provider.link.drop()
            wait(LiveLimits().reconnectMs + 10_000)
            assertEquals(LiveEnd.NETWORK, s.view.value.summary?.why)
            assertTrue("${provider.starts.size}", provider.starts.size in 3..12)
        }

    @Test
    fun `a link that dies as soon as it opens does not reconnect forever`() =
        runTest {
            val s = live()
            repeat(300) {
                if (s.view.value.phase == LivePhase.LIVE) provider.link.drop()
                wait(500)
            }
            assertEquals(LiveEnd.NETWORK, s.view.value.summary?.why)
            assertTrue("${provider.starts.size}", provider.starts.size < 15)
        }

    @Test
    fun `a refused key ends at once and is not tried again`() =
        runTest {
            provider.refusals += LiveFailure.AUTH
            val s = session()
            s.start()
            wait(30_000)
            assertEquals(1, provider.starts.size)
            assertEquals(LiveEnd.AUTH, s.view.value.summary?.why)
        }

    @Test
    fun `a planned disconnect is renewed in a quiet moment`() =
        runTest {
            provider.keepsConversation = true
            val s = live()
            hear(LiveEvent.ResumeToken("t"))
            hear(LiveEvent.Audio("a", ByteArray(4)))
            hear(LiveEvent.EndingSoon(50_000))
            wait(2_000)
            assertEquals(1, provider.starts.size)
            s.playerQuiet()
            wait(1_500)
            assertEquals(2, provider.starts.size)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
        }

    // Pause

    @Test
    fun `a phone call closes the paid link and stops the hands until the user goes on`() =
        runTest {
            val s = live()
            hear(call("1"))
            s.pause(LivePause.CALL)
            runCurrent()
            assertEquals(LivePhase.PAUSED, s.view.value.phase)
            assertEquals(LivePause.CALL, s.view.value.paused)
            assertTrue(provider.links[0].closed)
            assertTrue(hands.runs[0].cut)
            val cost = s.view.value.costMicros
            wait(120_000)
            assertEquals(cost, s.view.value.costMicros)
            assertEquals(1, provider.starts.size)
            s.resume()
            runCurrent()
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            assertNull(s.view.value.paused)
        }

    @Test
    fun `silence pauses and a forgotten pause ends`() =
        runTest {
            val s = live()
            wait(LiveLimits().quietMs + 1_000)
            assertEquals(LivePause.QUIET, s.view.value.paused)
            wait(LiveLimits().pausedMs + 1_000)
            assertEquals(LiveEnd.IDLE, s.view.value.summary?.why)
        }

    @Test
    fun `work and a waiting card are not silence`() =
        runTest {
            val s = live(LiveLimits(quietMs = 20_000))
            hear(call("1"))
            hands.runs[0].report(LiveStep.NeedsYou)
            wait(60_000)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
        }

    // Caps

    @Test
    fun `the time cap warns once then ends after the running call`() =
        runTest {
            val s = live(LiveLimits(maxMs = 100_000, quietMs = 500_000))
            hear(call("1"))
            wait(81_000)
            assertTrue(s.view.value.nearLimit)
            assertEquals(1, provider.link.notes().size)
            hear(call("2"))
            wait(20_000)
            assertEquals(LivePhase.CLOSING, s.view.value.phase)
            assertTrue(provider.link.closed)
            assertFalse(hands.runs[0].cut)
            hands.runs[0].done()
            runCurrent()
            assertEquals(LiveEnd.TIME, s.view.value.summary?.why)
            assertEquals(1, hands.runs.size)
        }

    @Test
    fun `a cap never waits for an unanswered card`() =
        runTest {
            val s = live(LiveLimits(maxMs = 10_000))
            hear(call("1"))
            hands.runs[0].report(LiveStep.NeedsYou)
            wait(11_000)
            assertEquals(LivePhase.ENDED, s.view.value.phase)
            assertTrue(hands.runs[0].cut)
        }

    @Test
    fun `a call that hangs past the cap is cut`() =
        runTest {
            val s = live(LiveLimits(maxMs = 10_000, closeMs = 5_000))
            hear(call("1"))
            wait(17_000)
            assertEquals(LivePhase.ENDED, s.view.value.phase)
            assertTrue(hands.runs[0].cut)
        }

    @Test
    fun `the cost cap counts minutes even when the service reports nothing`() =
        runTest {
            val s = live(LiveLimits(maxCostMicros = 100_000, quietMs = 500_000))
            wait(119_000)
            assertEquals(LivePhase.LIVE, s.view.value.phase)
            wait(3_000)
            assertEquals(LiveEnd.COST, s.view.value.summary?.why)
        }

    @Test
    fun `usage snapshots replace each other and links add up`() =
        runTest {
            val rates = LiveRates(audioOut = 20_000_000)
            val s = live(rates = rates)
            hear(LiveEvent.Usage(LiveUsage(audioOut = 1_000)))
            hear(LiveEvent.Usage(LiveUsage(audioOut = 1_500)))
            assertEquals(30_000L, s.view.value.costMicros)
            provider.link.drop()
            wait(1_000)
            hear(LiveEvent.Usage(LiveUsage(audioOut = 500)))
            assertEquals(40_000L, s.view.value.costMicros)
        }

    @Test
    fun `an unknown price is shown as unknown not as free`() =
        runTest {
            val s = live(rates = LiveRates())
            wait(5_000)
            assertNull(s.view.value.costMicros)
        }

    // Privacy

    @Test
    fun `speech arguments and results never reach the log`() =
        runTest {
            val s = live()
            hear(LiveEvent.UserSaid("gizli söz", final = true))
            hear(LiveEvent.Saying("a", "gizli cevap"))
            hear(call("1", arg = "gizli argüman"))
            hands.runs[0].done("gizli sonuç")
            runCurrent()
            provider.link.drop()
            wait(2_000)
            s.end()
            runCurrent()
            assertTrue(logs.isNotEmpty())
            assertFalse(logs.toString(), logs.any { it.contains("gizli") })
        }
}
