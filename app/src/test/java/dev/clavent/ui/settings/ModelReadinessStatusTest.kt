package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.engine.Readiness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun unavailableBrainHasLocalizedRecoveryInstructions() {
        listOf("values" to "Install Clavent", "values-tr" to "yeniden kur").forEach { (dir, repair) ->
            val xml = File("../engine/src/main/res/$dir/strings_engine.xml").readText()
            val line = xml.lines().first { it.contains("name=\"ready_engine_failed\"") }
            assertTrue("$dir: $line", line.contains(repair))
            assertFalse("$dir keeps the raw detail placeholder: $line", line.contains("%1\$s"))
        }
    }
}
