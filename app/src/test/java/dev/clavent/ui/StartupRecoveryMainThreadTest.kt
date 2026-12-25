package dev.clavent.ui

import dev.clavent.diag.DiagLog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Same ANR shape as the 2026-12-14 Diagnostics freeze: the export button's click handler ran on the
 * main thread and called [DiagLog.read], which waits up to 5 s for the log writer
 * to flush. The report must be built on Dispatchers.IO (FeedbackPage pattern) and only the share
 * intent launched back on the main thread.
 */
class StartupRecoveryMainThreadTest {
    private val screen = File("src/main/java/dev/clavent/ui/StartupRecoveryScreen.kt").readText()
    private val body =
        screen
            .substringAfter("fun startupRecoveryScreen")
            .substringBefore("private fun buildStartupReport")

    @Test fun `composition and click handler do not read the log themselves`() {
        assertFalse(body.contains("DiagLog.read()"))
        assertFalse(body.contains("DiagLog.deviceSummary(context)"))
        assertFalse(body.contains("exportDiagnostics(context, failure)"))
        assertFalse(body.contains("onClick = { exportDiagnostics(context, failure) }"))
    }

    @Test fun `the report is built off the main thread`() {
        assertTrue(body.contains("rememberCoroutineScope()"))
        assertTrue(body.contains("withContext(Dispatchers.IO) { buildStartupReport(context, failure) }"))
        val helper = screen.substringAfter("private fun buildStartupReport(")
        assertTrue(helper.contains("DiagLog.read().takeLast(DIAG_TAIL)"))
    }
}
