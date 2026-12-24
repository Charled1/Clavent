package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Device ANR 2026-12-14 (1.1.0-bb6f407e): opening Diagnostics froze the main thread, because composition
 * called buildReport() and DiagLog.read(), and read() waits up to 5 s for the log writer to flush. Both
 * now load on Dispatchers.IO; the screen shows the parsed result once it arrives.
 */
class DiagnosticsMainThreadTest {
    private val screen = File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText()
    private val body = screen.substringAfter("fun DiagnosticsScreen()").substringBefore("PageScaffold")

    @Test fun `composition does not read the log or build the report itself`() {
        assertFalse(body.contains("remember(refresh) { buildReport(context) }"))
        assertFalse(body.contains("DiagLog.read()"))
    }

    @Test fun `the log and report load off the main thread`() {
        assertTrue(body.contains("produceState"))
        assertTrue(body.contains("withContext(Dispatchers.IO) { loadDiagnostics(context) }"))
        val load = File("src/main/java/dev/clavent/ui/DiagnosticsLoaded.kt").readText()
        assertTrue(load.contains("internal fun loadDiagnostics(context: Context): DiagnosticsLoaded"))
    }
}
