package dev.clavent.engine

import dev.clavent.engine.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E7: readable install errors across the process boundary and the "Repair engine" path (spec 2026-11-28-engine-recovery-design). */
class EngineRepairTest {
    @Test
    fun `install errors read as plain text and other errors stay as they are`() {
        assertEquals(R.string.engine_err_no_space, EngineInstallError.textRes("java.lang.IllegalStateException: engine install: NO_SPACE"))
        assertEquals(R.string.engine_err_damaged, EngineInstallError.textRes("engine install: DAMAGED"))
        assertEquals(R.string.engine_err_other, EngineInstallError.textRes("engine install: OTHER"))
        assertNull(EngineInstallError.textRes("connection refused"))
        assertNull(EngineInstallError.textRes(null))
    }

    @Test
    fun `the service carries install errors as a type binder delivers`() {
        val svc = File("src/main/java/dev/clavent/engine/EngineService.kt").readText()
        assertTrue(svc.contains("catch (e: EngineInstallError)"))
        assertTrue(svc.contains("IllegalStateException(e.message"))
    }

    @Test
    fun `repair stops the engine, invalidates the install and is offered in models and diagnostics`() {
        val app = File("src/main/java/dev/clavent/ClaventApp.kt").readText()
        val fn = app.substring(app.indexOf("suspend fun repairEngine("))
        assertTrue(fn.contains("dshEngine.stop()"))
        assertTrue(fn.contains(".invalidate()"))
        assertTrue(File("src/main/java/dev/clavent/ui/settings/ModelReadinessStatus.kt").readText().contains("RepairEngineButton("))
        assertTrue(File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText().contains("RepairEngineButton("))
        // Not while a task runs on the same files.
        val btn = File("src/main/java/dev/clavent/ui/settings/RepairEngineButton.kt").readText()
        assertTrue(btn.contains("tasks.running"))
        assertTrue(btn.contains("chat.busy"))
    }

    @Test
    fun `repair strings exist in both languages`() {
        val keys = listOf("engine_repair", "engine_repairing", "engine_repair_wait_task")
        // The install-error texts live in :engine since the extraction (G2/A1).
        val engineKeys = listOf("engine_err_no_space", "engine_err_damaged", "engine_err_other")
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings_settings.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
            val engineXml = File("../engine/src/main/res/$d/strings_engine.xml").readText()
            engineKeys.forEach { assertTrue("$d: $it", engineXml.contains("name=\"$it\"")) }
        }
    }
}
