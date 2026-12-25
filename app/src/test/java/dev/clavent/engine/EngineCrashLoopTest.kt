package dev.clavent.engine

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** P0-08: the engine crash-loop guard (fake clock) and its wiring. */
class EngineCrashLoopTest {
    private class FakeClock(var now: Long = 1_000_000L) {
        fun advance(ms: Long) {
            now += ms
        }
    }

    private fun guard(clock: FakeClock): EngineCrashGuard {
        return EngineCrashGuard(
            clock = { clock.now },
        )
    }

    private fun crash(
        guard: EngineCrashGuard,
        times: Int,
    ) {
        repeat(times) { guard.recordCrash("channel closed") }
    }

    @Test
    fun `below the limit the engine stays startable`() {
        val guard = guard(FakeClock())
        crash(guard, EngineCrashGuard.MAX_CRASHES - 1)
        assertFalse(guard.isTripped())
        assertTrue(guard.tryAcquireStart())
    }

    @Test
    fun `the guard trips on the Mth crash inside the window`() {
        val guard = guard(FakeClock())
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        assertTrue(guard.isTripped())
        assertFalse(guard.tryAcquireStart())
    }

    @Test
    fun `one shot retry allows exactly one start while tripped`() {
        val guard = guard(FakeClock())
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        assertFalse(guard.tryAcquireStart())
        guard.allowOneRetry()
        assertTrue(guard.tryAcquireStart())
        // The shot is spent: a fresh crash is recorded and the guard blocks again.
        assertFalse(guard.tryAcquireStart())
        guard.recordCrash("channel closed")
        assertTrue(guard.isTripped())
        assertFalse(guard.tryAcquireStart())
    }

    @Test
    fun `a successful run resets the counter`() {
        val guard = guard(FakeClock())
        crash(guard, EngineCrashGuard.MAX_CRASHES - 1)
        guard.recordSuccess()
        assertFalse(guard.isTripped())
        assertEquals(0, guard.recentCrashes().size)
        crash(guard, EngineCrashGuard.MAX_CRASHES - 1)
        assertFalse(guard.isTripped())
    }

    @Test
    fun `repair reset clears the crashes and a pending retry`() {
        val guard = guard(FakeClock())
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        guard.allowOneRetry()
        guard.reset()
        assertFalse(guard.isTripped())
        assertEquals(0, guard.recentCrashes().size)
        assertTrue(guard.tryAcquireStart())
    }

    @Test
    fun `window expiry untrips the guard`() {
        val clock = FakeClock()
        val guard = guard(clock)
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        clock.advance(EngineCrashGuard.WINDOW_MS - 1)
        assertTrue(guard.isTripped())
        clock.advance(1)
        assertFalse(guard.isTripped())
        assertEquals(0, guard.recentCrashes().size)
        assertTrue(guard.tryAcquireStart())
    }

    @Test
    fun `old crashes expire individually`() {
        val clock = FakeClock()
        val guard = guard(clock)
        guard.recordCrash("first")
        clock.advance(EngineCrashGuard.WINDOW_MS - 1)
        crash(guard, EngineCrashGuard.MAX_CRASHES - 1)
        // The first crash is still inside the window: three in total.
        assertTrue(guard.isTripped())
        clock.advance(1)
        // The first crash aged out: below the limit again.
        assertFalse(guard.isTripped())
        assertEquals(EngineCrashGuard.MAX_CRASHES - 1, guard.recentCrashes().size)
    }

    @Test
    fun `a retry can only be armed while tripped`() {
        val guard = guard(FakeClock())
        guard.allowOneRetry()
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        assertFalse(guard.tryAcquireStart())
    }

    @Test
    fun `a stale retry does not survive window expiry`() {
        val clock = FakeClock()
        val guard = guard(clock)
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        guard.allowOneRetry()
        clock.advance(EngineCrashGuard.WINDOW_MS)
        assertTrue(guard.tryAcquireStart())
        crash(guard, EngineCrashGuard.MAX_CRASHES)
        assertFalse(guard.tryAcquireStart())
    }

    @Test
    fun `the limit and window are the documented constants`() {
        assertEquals(3, EngineCrashGuard.MAX_CRASHES)
        assertEquals(5 * 60_000L, EngineCrashGuard.WINDOW_MS)
    }

    @Test
    fun `the connection gates starts, records crashes once per generation and resets on success`() {
        val conn = File("src/main/java/dev/clavent/engine/EngineConnection.kt").readText()
        assertTrue(conn.contains("crashGuard.tryAcquireStart()"))
        assertTrue(conn.contains("throw EngineCrashLoopException()"))
        assertTrue(conn.contains("recordEngineCrash(\"channel closed\""))
        assertTrue(conn.contains("crashGuard.recordSuccess()"))
    }

    @Test
    fun `repair resets the guard and the chat names the blocked state`() {
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        val fn = app.substring(app.indexOf("suspend fun repairEngine("))
        assertTrue(fn.contains("crashGuard.reset()"))
        val session = sourceText("src/main/java/dev/clavent/chat/ChatSession.kt")
        assertTrue(session.contains("EngineCrashLoopException"))
        assertTrue(session.contains("R.string.engine_crash_loop_chat"))
    }

    @Test
    fun `diagnostics and models show the crash loop panel with the one shot retry`() {
        assertTrue(
            File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText().contains("engineCrashLoopPanel("),
        )
        assertTrue(
            File("src/main/java/dev/clavent/ui/settings/ModelReadinessStatus.kt")
                .readText()
                .contains("engineCrashLoopPanel("),
        )
        val panel = File("src/main/java/dev/clavent/ui/settings/EngineCrashLoopPanel.kt").readText()
        assertTrue(panel.contains("crashGuard.allowOneRetry()"))
        assertTrue(panel.contains("R.string.engine_crash_loop_retry"))
        assertTrue(panel.contains("crashGuard.recentCrashes()"))
    }

    @Test
    fun `crash loop strings exist in both languages`() {
        val keys =
            listOf(
                "engine_crash_loop_title",
                "engine_crash_loop_blocked",
                "engine_crash_loop_chat",
                "engine_crash_loop_retry",
                "engine_crash_loop_line",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
        }
    }
}
