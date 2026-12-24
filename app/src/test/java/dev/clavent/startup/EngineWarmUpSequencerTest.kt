package dev.clavent.startup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cold start (perf report #4): the engine warms only after phone-mcp is bound, never in recovery mode. */
class EngineWarmUpSequencerTest {
    private fun sequencer(
        events: MutableList<String>,
        bound: () -> Boolean,
        failed: () -> Boolean,
    ) = EngineWarmUpSequencer(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        awaitPhoneMcpBound = {
            events += "bound"
            bound()
        },
        warmUp = { events += "warm" },
        startupFailed = failed,
    )

    @Test fun warmUpRunsOnlyAfterPhoneMcpBound() =
        runBlocking {
            val events = mutableListOf<String>()
            sequencer(events, bound = { true }, failed = { false }).runOnce()
            assertEquals(listOf("bound", "warm"), events)
        }

    @Test fun warmUpStillRunsWhenBindingNeverVerifies() =
        runBlocking {
            val events = mutableListOf<String>()
            // The engine launch re-probes on its own; a bound that never verifies must not block warm-up forever.
            sequencer(events, bound = { false }, failed = { false }).runOnce()
            assertEquals(listOf("bound", "warm"), events)
        }

    @Test fun nothingRunsInRecoveryMode() =
        runBlocking {
            val events = mutableListOf<String>()
            sequencer(events, bound = { true }, failed = { true }).runOnce()
            assertEquals(emptyList<String>(), events)
        }

    @Test fun aFailureDuringBindingSkipsWarmUp() =
        runBlocking {
            val events = mutableListOf<String>()
            var failed = false
            sequencer(
                events,
                bound = {
                    failed = true
                    true
                },
                failed = { failed },
            ).runOnce()
            assertEquals(listOf("bound"), events)
        }
}
