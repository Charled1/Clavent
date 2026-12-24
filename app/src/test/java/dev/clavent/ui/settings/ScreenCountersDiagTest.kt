package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A9: Diagnostics shows the screen counters (looks, actions, refusals by reason, redactions). */
class ScreenCountersDiagTest {
    @Test fun `diagnostics renders the screen counters block`() {
        val screen = File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText()
        assertTrue(screen.contains("ScreenCountersSection("))
        val cards = File("src/main/java/dev/clavent/ui/settings/ScreenCountersCards.kt").readText()
        listOf(
            "screen_counters_looks",
            "screen_counters_actions",
            "screen_counters_redactions",
            "screen_counters_refused_secure",
            "screen_counters_refused_off",
            "screen_counters_refused_locked",
            "screen_counters_refused_finance",
            "screen_counters_refused_budget",
            "screen_counters_refused_busy",
        ).forEach { name ->
            assertTrue("cards miss R.string.$name", cards.contains("R.string.$name"))
        }
    }

    @Test fun `counter strings exist in both languages`() {
        val names =
            listOf(
                "screen_counters_title",
                "screen_counters_looks",
                "screen_counters_actions",
                "screen_counters_redactions",
                "screen_counters_refused_secure",
                "screen_counters_refused_off",
                "screen_counters_refused_locked",
                "screen_counters_refused_finance",
                "screen_counters_refused_budget",
                "screen_counters_refused_busy",
            )
        listOf("values", "values-tr").forEach { values ->
            val xml =
                File("src/main/res/$values/strings_stitch_settings.xml").readText() +
                    File("src/main/res/$values/strings_chat.xml").readText()
            names.forEach { name ->
                val line = xml.lines().firstOrNull { it.contains("name=\"$name\"") }
                assertTrue("missing $name in $values", !line.isNullOrBlank())
            }
        }
    }
}
