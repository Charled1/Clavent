package dev.clavent.ui.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

/** One poller feeds every price on the Vadeli pages, and the screen says when what it shows is old. */
class VadeliPricesTest {
    private val screen = File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText()

    @Test fun theMarkPriceIsPolledOnceForEveryone() {
        assertTrue(screen.contains("MarkPricePoller(fetch = { symbols -> app.futures.client.markPrices(symbols) })"))
        assertFalse(screen.contains("client.markPrice("))
        assertTrue("no request while no trade or proposal needs a price", screen.contains("while (active.isNotEmpty())"))
    }

    @Test fun theOfflineBannerStringsExistInBothLanguages() {
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings.xml").readText()
            listOf("futures_last_updated_offline", "futures_offline").forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }

    /** Phone screenshot 2026-11-29: P/L showed 0.49968000000000123. */
    @Test fun moneyIsRoundedToCentsWithASign() {
        assertEquals("+0.50", signedCents(0.49968000000000123, Locale.US))
        assertEquals("-3.21", signedCents(-3.2109, Locale.US))
        assertEquals("0.00", signedCents(0.0, Locale.US))
        assertEquals("+12,20", signedCents(12.2, Locale.forLanguageTag("tr")))
    }
}
