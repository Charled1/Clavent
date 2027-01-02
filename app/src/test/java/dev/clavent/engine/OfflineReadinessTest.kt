package dev.clavent.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Device 2026-12-16: on the metro with no signal, Settings › Model services said the engine had crashed.
 * A lost connection is not an engine failure: it reads as "no internet" and offers no engine repair.
 */
class OfflineReadinessTest {
    private val route = "deepseek-official/deepseek-flash"

    @Test
    fun `no internet is its own state, ahead of sign-in and the last turn`() {
        val lastFailed = TurnOutcome(route, ok = false)
        val state = modelReadiness(true, true, false, route, lastFailed).unlessOffline(true)
        assertEquals(Readiness.OFFLINE, state)
        assertEquals(Readiness.LAST_FAILED, Readiness.LAST_FAILED.unlessOffline(false))
    }

    @Test
    fun `the offline line exists in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            assertTrue(dir, xml.contains("name=\"ready_offline\""))
        }
    }
}
