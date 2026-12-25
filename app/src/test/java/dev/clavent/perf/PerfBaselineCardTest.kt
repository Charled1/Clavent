package dev.clavent.perf

import dev.clavent.sourceText
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** ADR-0070: Diagnostics shows the baseline card, wired to the store, memory and tool latency. */
class PerfBaselineCardTest {
    @Test fun `diagnostics renders the performance baseline block`() {
        val screen = File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText()
        assertTrue(screen.contains("PerfBaselineSection(app, refresh)"))
        val card = File("src/main/java/dev/clavent/ui/settings/PerfBaselineCard.kt").readText()
        listOf(
            "R.string.perf_title",
            "R.string.perf_cold_median",
            "R.string.perf_cold_last",
            "R.string.perf_memory_app",
            "R.string.perf_memory_engine",
            "R.string.perf_drain",
            "R.string.perf_slowest_tools",
            "R.string.perf_no_data",
        ).forEach { assertTrue("baseline card misses $it", card.contains(it)) }
        assertTrue(card.contains("PerfMath.median("))
        assertTrue(card.contains("PerfMath.drainPercentPerHour("))
        assertTrue(card.contains("PerfMath.slowestTools("))
        assertTrue(card.contains("readMemorySnapshot(app)"))
    }

    @Test fun `every measurement is wired at its single place`() {
        val app = sourceText("src/main/java/dev/clavent/ClaventApp.kt")
        assertTrue(!app.contains("PerfColdStart.markStart()"))
        assertTrue(app.contains("perf-baseline.json"))
        assertTrue(app.contains("McpHandler.latencyRecorder"))
        val main = File("src/main/java/dev/clavent/MainActivity.kt").readText()
        assertTrue(main.indexOf("PerfColdStart.markStart()") in 0 until main.indexOf("super.onCreate(savedInstanceState)"))
        assertTrue(main.contains("recordColdStart("))
        val handler = File("src/main/java/dev/clavent/mcp/McpHandler.kt").readText()
        assertTrue(handler.contains("latencyRecorder?.invoke(name,"))
        val loops = File("src/main/java/dev/clavent/keepalive/KeepAliveLoops.kt").readText()
        assertTrue(loops.contains("recordBatterySample("))
    }

    @Test fun `baseline strings exist in both languages`() {
        val names =
            listOf(
                "perf_title",
                "perf_cold_median",
                "perf_cold_last",
                "perf_memory_app",
                "perf_memory_engine",
                "perf_drain",
                "perf_slowest_tools",
                "perf_no_data",
                "perf_ms_value",
                "perf_mb_value",
                "perf_drain_value",
                "perf_tool_value",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            names.forEach { assertTrue("$d/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
