package dev.clavent.ui.futures

import dev.clavent.futures.ScanCoin
import dev.clavent.futures.ScanOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** H2: the expanded scan bubble — order, sentence arguments, and texts in both languages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ScanDetailsTest {
    @Test fun ruleListsBecomeOneArgument() {
        assertEquals(listOf("R8b, R1"), scanOutcomeArgs(ScanCoin("X", ScanOutcome.BLOCKED, listOf("R8b", "R1"))))
        assertEquals(listOf("4.20", "3"), scanOutcomeArgs(ScanCoin("X", ScanOutcome.FAR_FROM_EMA, listOf("4.20", "3"))))
    }

    @Test fun aNoteWithoutRulesHasNoEmptyBrackets() {
        val app = RuntimeEnvironment.getApplication()
        val bare = scanCoinText(app, ScanCoin("SOLUSDT", ScanOutcome.PAPER))
        assertTrue(bare, bare.startsWith("SOL · ") && "(" !in bare)
        assertTrue(scanCoinText(app, ScanCoin("SOLUSDT", ScanOutcome.PAPER, listOf("R8a"))).endsWith(")"))
    }

    @Test fun everyOutcomeHasASentenceInBothLanguagesTakingItsArguments() {
        val expected =
            mapOf(
                ScanOutcome.BTC_DOWN to 1,
                ScanOutcome.FAR_FROM_EMA to 2,
                ScanOutcome.PAPER to 1,
                ScanOutcome.BLOCKED to 1,
                ScanOutcome.LIMIT to 1,
            )
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            ScanOutcome.entries.forEach { outcome ->
                val name = "scan_outcome_" + outcome.name.lowercase()
                val text = Regex("name=\"$name\">([^<]*)<").find(xml)?.groupValues?.get(1)
                assertTrue("$dir/$name", text != null)
                assertEquals("$dir/$name", expected[outcome] ?: 0, Regex("%\\d\\\$s").findAll(text!!).count())
            }
        }
    }
}
