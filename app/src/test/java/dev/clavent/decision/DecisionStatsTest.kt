package dev.clavent.decision

import dev.clavent.tools.screen.UiNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** User 2026-11-29: "karar modelinin gerçekten çalışıp çalışmadığını test edecek bir şey bulamadım" — the hub counts its calls. */
class DecisionStatsTest {
    private val nodes = (0 until 50).map { UiNode("android.widget.TextView", "item $it", null, viewId = null, left = 0, top = it * 10, right = 100, bottom = it * 10 + 9) }
    private val on = DecisionConfig(enabled = true, filter = true, screenState = true, describedTap = true, intent = true, routes = true)

    private fun fake(
        delayMs: Long = 0,
        p: Double = 0.9,
    ) = Decider { _, qs ->
        delay(delayMs)
        qs.filterIsInstance<Noul>().associate { it.id to NoulAnswer(p) }
    }

    @Test fun `an answered call is counted with its kind`() =
        runBlocking {
            val hub = DecisionHub({ on }, { fake() }).also { it.request = "x" }
            hub.screen("com.example", nodes, null, afterAction = false)
            val s = hub.stats.state.value
            assertEquals(1, s.total)
            assertEquals(1, s.answered)
            assertEquals(DecisionStats.Kind.SCREEN, s.last.single().kind)
            assertEquals(DecisionStats.Outcome.ANSWERED, s.last.single().outcome)
        }

    @Test fun `a timeout is counted as a timeout and not in the average`() =
        runBlocking {
            val hub = DecisionHub({ on }, { fake(delayMs = 400) }, timeoutMs = 100).also { it.request = "x" }
            hub.screen("com.example", nodes, null, afterAction = false)
            val s = hub.stats.state.value
            assertEquals(1, s.timeouts)
            assertEquals(0, s.answered)
            assertNull(s.avgMs)
        }

    @Test fun `a failing service is counted as failed`() =
        runBlocking {
            val hub = DecisionHub({ on }, { Decider { _, _ -> error("http 401") } }).also { it.request = "x" }
            hub.screen("com.example", nodes, null, afterAction = false)
            assertEquals(1, hub.stats.state.value.failed)
        }

    @Test fun `nothing is counted while the model is off`() =
        runBlocking {
            val hub = DecisionHub({ DecisionConfig() }, { fake() }).also { it.request = "x" }
            hub.screen("com.example", nodes, null, afterAction = false)
            assertEquals(0, hub.stats.state.value.total)
        }

    @Test fun `chat only overridden is counted on its own`() {
        val stats = DecisionStats { 0L }
        stats.recordChatOnlyOverridden()
        stats.recordChatOnlyOverridden()
        val s = stats.state.value
        assertEquals(2, s.chatOnlyOverridden)
        assertEquals(0, s.total)
        assertEquals(0, s.answered)
    }

    @Test fun `probe answers how likely the sentence is a phone job`() =
        runBlocking {
            val hub = DecisionHub({ on }, { fake(p = 0.91) })
            assertEquals(0.91, hub.probe("YouTube Music'i aç")!!, 1e-9)
            assertEquals(DecisionStats.Kind.PROBE, hub.stats.state.value.last.single().kind)
            assertNull(DecisionHub({ DecisionConfig() }, { fake() }).probe("x"))
        }

    @Test fun `the list keeps the newest five and the average covers answered calls`() {
        var now = 0L
        val stats = DecisionStats { now }
        repeat(6) { i ->
            now = i * 1000L
            stats.record(DecisionStats.Kind.TURN, DecisionStats.Outcome.ANSWERED, 100L + i * 100)
        }
        stats.record(DecisionStats.Kind.TAP, DecisionStats.Outcome.TIMEOUT, 1500)
        val s = stats.state.value
        assertEquals(7, s.total)
        assertEquals(5, s.last.size)
        assertEquals(DecisionStats.Kind.TAP, s.last.first().kind)
        assertEquals(350L, s.avgMs)
    }
}
