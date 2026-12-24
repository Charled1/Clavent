package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The first chart payload arrived before index.html loaded and was lost ("window.render is not a function", 2026-11-27). */
class ChartRenderGateTest {
    @Test fun payloadBeforePageLoadIsHeldUntilReady() {
        val gate = ChartRenderGate()
        assertNull(gate.submit("{a}"))
        assertEquals("window.render({a});", gate.pageReady())
    }

    @Test fun payloadAfterPageLoadRendersImmediately() {
        val gate = ChartRenderGate()
        assertNull(gate.pageReady())
        assertEquals("window.render({b});", gate.submit("{b}"))
    }

    @Test fun onlyLatestHeldPayloadIsRendered() {
        val gate = ChartRenderGate()
        gate.submit("{old}")
        gate.submit("{new}")
        assertEquals("window.render({new});", gate.pageReady())
    }

    @Test fun reloadHoldsAgainUntilReady() {
        val gate = ChartRenderGate()
        gate.pageReady()
        gate.submit("{a}")
        gate.pageLoading()
        assertNull(gate.submit("{b}"))
        assertEquals("window.render({b});", gate.pageReady())
    }
}
