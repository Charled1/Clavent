package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.engine.Readiness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ModelReadinessStatusTest {
    @Test fun `discovery replaces only the untried message`() {
        assertEquals(R.string.model_listed, readinessMessage(Readiness.UNTRIED, listed = true))
        Readiness.entries.forEach { state ->
            assertEquals(state.text, readinessMessage(state, listed = false))
            if (state != Readiness.UNTRIED) assertEquals(state.text, readinessMessage(state, listed = true))
        }
    }

    @Test fun `an engine failure shows no raw exception text, only the install wording`() {
        // Report 2026-12-16 #2: the status card ended in "NetworkOnMainThreadException".
        assertNull(engineFailedDetailRes("NetworkOnMainThreadException"))
        assertNull(engineFailedDetailRes("java.lang.RuntimeException: connection refused"))
        assertNull(engineFailedDetailRes(null))
        assertEquals(
            dev.clavent.engine.R.string.engine_err_no_space,
            engineFailedDetailRes("java.lang.IllegalStateException: engine install: NO_SPACE"),
        )
    }

    @Test fun `the probe and the engine start run off the main thread`() {
        val status = File("src/main/java/dev/clavent/ui/settings/ModelReadinessStatus.kt").readText()
        assertTrue(status.contains("withContext(Dispatchers.IO)"))
        assertFalse("raw exception fallback must stay out of the UI", status.contains("?: current.engineError"))
        assertFalse(status.contains("javaClass.simpleName"))
        val connection = File("src/main/java/dev/clavent/engine/EngineConnection.kt").readText()
        val client = connection.substringAfter("override suspend fun client()").substringBefore("override fun stop()")
        assertTrue(client.contains("withContext(Dispatchers.IO)"))
    }

    @Test fun `the engine failed line names the affected feature and the repair step`() {
        listOf("values" to "Repair engine", "values-tr" to "Motoru onar").forEach { (dir, repair) ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            val line = xml.lines().first { it.contains("name=\"ready_engine_failed\"") }
            assertTrue("$dir: $line", line.contains(repair))
            assertFalse("$dir keeps the raw detail placeholder: $line", line.contains("%1\$s"))
        }
        val en = File("../engine/src/main/res/values/strings_engine.xml").readText()
        val line = en.lines().first { it.contains("name=\"ready_engine_failed\"") }
        assertTrue(line, line.contains("chat", ignoreCase = true))
    }
}
