package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Device 2026-12-16: on the metro with no signal, Settings › Model services said the engine had crashed.
 * A lost connection is not an engine failure: it reads as "no internet" and offers no engine repair.
 */
class OfflineReadinessTest {
    private val route = "deepseek-official/deepseek-flash"

    @Test
    fun `no internet is its own state, ahead of sign-in and the last turn`() {
        val lastFailed = TurnOutcome(route, ok = false)
        val state = modelReadiness(null, true, null, true, false, route, lastFailed).unlessOffline(true)
        assertEquals(Readiness.OFFLINE, state)
        assertEquals(Readiness.LAST_FAILED, Readiness.LAST_FAILED.unlessOffline(false))
    }

    @Test
    fun `network exceptions are recognised through their cause chain`() {
        assertTrue(isNetworkFailure(UnknownHostException("chat.deepseek.com")))
        assertTrue(isNetworkFailure(ConnectException("failed to connect")))
        assertTrue(isNetworkFailure(SocketTimeoutException("timeout")))
        assertTrue(isNetworkFailure(IllegalStateException("account", UnknownHostException("x"))))
    }

    @Test
    fun `network errors reported by the engine as text are recognised`() {
        assertTrue(isNetworkFailure(IOException("getaddrinfo EAI_AGAIN chat.deepseek.com")))
        assertTrue(isNetworkFailure(IllegalStateException("TypeError: fetch failed")))
        assertTrue(isNetworkFailure(IllegalStateException("connect ENETUNREACH 1.2.3.4:443")))
        assertTrue(isNetworkFailure(IllegalStateException("Unable to resolve host \"api.example.com\"")))
    }

    @Test
    fun `engine failures stay engine failures`() {
        assertFalse(isNetworkFailure(IllegalStateException("channel closed")))
        assertFalse(isNetworkFailure(EngineCrashLoopException()))
        assertFalse(isNetworkFailure(IOException("libnode.so not found")))
    }

    @Test
    fun `the offline line exists in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            assertTrue(dir, xml.contains("name=\"ready_offline\""))
        }
    }
}
