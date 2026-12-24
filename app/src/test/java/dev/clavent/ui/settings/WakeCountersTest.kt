package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** B1: Diagnostics shows the wake/alarm/run counters and battery proxies from the wake ledger. */
class WakeCountersTest {
    @Test fun `diagnostics renders the wake counters block from the ledger`() {
        val screen = File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText()
        assertTrue(screen.contains("WakeCountersBlock("))
        assertTrue(screen.contains("wakeLedger.data()"))
        assertTrue(screen.contains("WakeSummaries.summarize"))
        val cards = File("src/main/java/dev/clavent/ui/settings/WakeCountersCards.kt").readText()
        listOf(
            "R.string.wake_counters_title",
            "R.string.wake_wakes_today",
            "R.string.wake_alarms_today",
            "R.string.wake_runs_today",
            "R.string.wake_failures_7d",
            "R.string.wake_battery_7d",
        ).forEach { assertTrue("wake counters card misses $it", cards.contains(it)) }
    }

    @Test fun `wake counter strings exist in both languages`() {
        val names =
            listOf(
                "wake_counters_title",
                "wake_wakes_today",
                "wake_alarms_today",
                "wake_runs_today",
                "wake_runs_value",
                "wake_failures_7d",
                "wake_failures_value",
                "wake_skips_today",
                "wake_battery_7d",
                "wake_battery_value",
                "wake_battery_none",
                "wake_queue_full",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings_stitch_settings.xml").readText()
            names.forEach { assertTrue("$d/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
