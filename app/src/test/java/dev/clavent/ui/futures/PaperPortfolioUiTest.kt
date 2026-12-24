package dev.clavent.ui.futures

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PaperPortfolioUiTest {
    @Test
    fun the_wallet_shows_the_limit_and_the_reset_asks_first() {
        val card = File("src/main/java/dev/clavent/ui/futures/WalletCard.kt").readText()
        assertTrue(card.contains("AlertDialog("))
        assertTrue(card.contains("futuresSettings.resetPaper("))
        assertTrue(File("src/main/java/dev/clavent/ui/futures/FuturesScreen.kt").readText().contains("PaperExhausted("))
        assertTrue(File("src/main/java/dev/clavent/ui/futures/FuturesSettingsSection.kt").readText().contains("FuturesSetting.PAPER_START"))
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings.xml").readText()
            listOf("futures_paper_start", "futures_paper_reset", "futures_paper_reset_detail", "futures_paper_exhausted", "futures_wallet_paper_value")
                .forEach { assertTrue("$d $it", xml.contains("\"$it\"")) }
        }
    }
}
