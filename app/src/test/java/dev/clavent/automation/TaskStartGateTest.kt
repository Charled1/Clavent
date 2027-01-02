package dev.clavent.automation

import dev.clavent.mcp.PauseGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A task due while Clavent is paused starts only after Resume, so its run timeout does not tick during the pause. */
class TaskStartGateTest {
    @Test fun heatDefersUntilCoolAndMissingSensorDoesNotBlock() =
        kotlinx.coroutines.runBlocking {
            val readings = listOf(4, 3, 2).iterator()
            var waits = 0
            awaitCooling({ readings.next() }) { waits++ }
            awaitCooling({ null }) { error("unsupported") }
            org.junit.Assert.assertEquals(2, waits)
        }

    @Test fun `an open gate starts at once`() =
        runBlocking {
            var started = false
            assertTrue(startWhenOpen(PauseGate(scope = CoroutineScope(Dispatchers.Default))) { started = true })
            assertTrue(started)
        }

    @Test fun `a paused gate starts only after resume`() =
        runBlocking {
            val gate = PauseGate(scope = CoroutineScope(Dispatchers.Default))
            gate.pause()
            var started = false
            val r = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { startWhenOpen(gate) { started = true } }
            delay(100)
            assertFalse(started)
            gate.resume()
            assertTrue(r.await())
            assertTrue(started)
        }

    @Test fun `stop while paused never starts it`() =
        runBlocking {
            val gate = PauseGate(scope = CoroutineScope(Dispatchers.Default))
            gate.pause()
            var started = 0
            val r = async(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { startWhenOpen(gate) { started++ } }
            delay(100)
            gate.stop()
            assertFalse(r.await())
            assertEquals(0, started)
        }
}
