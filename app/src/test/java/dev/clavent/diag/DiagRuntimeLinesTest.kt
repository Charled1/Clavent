package dev.clavent.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B.11b (emulator image 68): the diagnostics report listed proot / Claude Code files, all "--" on a DSH-only install,
 * which read as a broken phone. Only the embedded engine's files are listed now (ADR-0066).
 */
class DiagRuntimeLinesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `engine files are listed`() {
        val engine = tmp.newFolder("engine")
        val missing = File(tmp.root, "dsh-home")
        val lines = DiagRuntime.lines(listOf(engine, missing))
        assertEquals("--- engine files ---", lines.first())
        assertTrue(lines.any { it.startsWith("OK ") && it.endsWith(engine.path) })
        assertTrue(lines.any { it.startsWith("-- ") && it.endsWith(missing.path) })
        assertFalse(lines.any { it.contains("runtime") })
    }
}
