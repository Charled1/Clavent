package dev.clavent.ui.futures

import dev.clavent.futures.AccountState
import dev.clavent.futures.Finding
import dev.clavent.futures.GateInput
import dev.clavent.futures.OrderGate
import dev.clavent.futures.RuleSet
import dev.clavent.futures.Side
import dev.clavent.futures.Trend
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.localizedContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/** H2: gate reasons shown as plain sentences in the app's language, with the gate's numbers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class)
class FindingTextTest {
    // OrderGate lives in :futures since the G2/A1 extraction; same relative-to-root either way.
    private val gateSource =
        File("../futures/src/main/java/dev/clavent/futures/OrderGate.kt").let {
            if (it.isFile) it else File("src/main/java/dev/clavent/futures/OrderGate.kt")
        }.readText()

    @Test fun everyBlockAndWarningInTheGateHasACode() {
        // Each call may be wrapped over several lines by the formatter: take its whole argument list.
        val calls =
            Regex("""(blocks \+=|warnings \+=|listOf\()\s*Finding\(""")
                .findAll(gateSource)
                .map { findingArguments(gateSource, it.range.last + 1) }
                .toList()
        assertTrue(calls.size >= 30)
        calls.forEach { assertTrue(it, Regex(""", "[a-z0-9_]+", listOf\(""").containsMatchIn(it)) }
    }

    /**
     * Behaviour replacement for the old XML scan: every registered gate code resolves to a real
     * sentence in both languages (tr is not the en fallback) with the same placeholders.
     * The source scan above stays on purpose: it is the completeness invariant that every gate
     * finding carries a code, which no finite set of gate scenarios can enumerate behaviourally.
     */
    @Test fun everyCodeHasAStringInBothLanguagesWithMatchingPlaceholders() {
        assertTrue(GATE_CODES.size >= 30)
        val en = localizedContext(Locale.ENGLISH)
        val tr = localizedContext(Locale("tr"))
        val placeholders = { text: String -> Regex("%[0-9]+[$]s").findAll(text).count() }
        GATE_CODES.forEach { (code, id) ->
            val e = en.getString(id)
            val t = tr.getString(id)
            assertTrue("blank en $code", e.isNotBlank())
            assertTrue("blank tr $code", t.isNotBlank())
            assertNotEquals("tr falls back to en for $code", e, t)
            assertEquals(code, placeholders(e), placeholders(t))
        }
    }

    @Test fun gateFindingCarriesItsNumbersAsArgs() {
        val input = GateInput("BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 94.0, Trend.UP, 1.0, null, 94.5, 1.0, 0.01)
        val account = AccountState(100.0, 100.0, 1, 0, null, 0, 0, emptySet())
        val full = OrderGate.check(input, account, RuleSet()).blocks.first { it.rule == "R8a" }
        assertEquals("r8a_full", full.code)
        assertEquals(listOf("1", "1"), full.args)
        assertEquals("daily trade limit 1/1 is full", full.text)
    }

    @Test fun findingWithoutACodeFallsBackToItsText() {
        assertNull(findingParts(Finding("LEARNED", "learned rule text")))
        val old = Json.decodeFromString(Finding.serializer(), """{"rule":"R8a","text":"daily trade limit 1/1 is full"}""")
        assertNull(old.code)
        assertNull(findingParts(old))
    }

    @Test fun decimalArgsUseTheLocaleSeparator() {
        assertEquals("1,40", localizeNumber("1.40", Locale.forLanguageTag("tr")))
        assertEquals("1.40", localizeNumber("1.40", Locale.ENGLISH))
        assertEquals("BTCUSDT", localizeNumber("BTCUSDT", Locale.forLanguageTag("tr")))
        assertEquals("3", localizeNumber("3", Locale.forLanguageTag("tr")))
    }

    /** The arguments of the call whose "(" ends just before [start], whitespace-collapsed. */
    private fun findingArguments(
        source: String,
        start: Int,
    ): String {
        var depth = 1
        var end = start
        while (depth > 0 && end < source.length) {
            when (source[end]) {
                '(' -> depth++
                ')' -> depth--
            }
            end++
        }
        return source.substring(start, end - 1).replace(Regex("""\s+"""), " ").replace(", )", ")")
    }
}
