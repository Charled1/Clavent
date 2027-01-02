package dev.clavent.pc

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcTrialsTest {
    private val offered = PcState(pair = PcPair("a1", "k", listOf("10.0.0.7"), 8791, "MASA"), view = PcView(trials = listOf(PcTrial("t", "a.apk", "", "Codex", 9, "ab"))))

    @Test fun `an offer is gone when the computer says so, not when it is out of sight`() {
        assertFalse(PcTrials.gone(offered, "t"))
        assertTrue(PcTrials.gone(offered.copy(view = PcView()), "t"))
        assertFalse(PcTrials.gone(offered.copy(view = PcView(), away = true), "t"))
        assertTrue(PcTrials.gone(offered.copy(pair = null), "t"))
    }

    @Test fun `the card is taken back when the agent leaves`() =
        runBlocking {
            val state = MutableStateFlow(offered)
            val up = CompletableDeferred<Unit>()
            val down = CompletableDeferred<Unit>()
            val said =
                async {
                    PcTrials.whileOffered(state, "t") {
                        up.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            down.complete(Unit)
                        }
                    }
                }
            withTimeout(5_000) { up.await() }
            state.value = offered.copy(view = PcView())
            assertNull(withTimeout(5_000) { said.await() })
            withTimeout(5_000) { down.await() }
        }

    @Test fun `an answer is an answer`() =
        runBlocking {
            assertEquals(true, PcTrials.whileOffered(MutableStateFlow(offered), "t") { true })
            assertEquals(false, PcTrials.whileOffered(MutableStateFlow(offered), "t") { false })
        }
}
