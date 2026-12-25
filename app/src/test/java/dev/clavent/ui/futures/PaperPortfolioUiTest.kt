package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Column
import dev.clavent.futures.FuturesAccount
import dev.clavent.futures.PaperPortfolio
import dev.clavent.futures.WalletRead
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr")
class PaperPortfolioUiTest {
    private val screen = ComposeRenderHarness()

    @After fun close() = screen.dispose()

    private val paper = PaperPortfolio(1000.0, -128.25, 600.0, 123, 5, 1)

    @Test
    fun startingOverAsksFirst() {
        var resets = 0
        val page = screen.render { Column { WalletLines(WalletRead.NoKey, WalletRead.NoKey, paper) { resets++ } } }
        screen.click(page, "Sanal hesabı baştan başlat")
        assertEquals(0, resets)
        screen.click(page, "Başlat", onTop = true)
        assertEquals(1, resets)
    }

    @Test
    fun anAccountSaysWhatIsFreeAndWhyItCouldNotBeRead() {
        val page =
            screen.render {
                Column { WalletLines(WalletRead.Ok(FuturesAccount(1234.0, 1200.0, 875.0, 34.0)), WalletRead.Failed, paper) {} }
            }
        screen.assertTextShown(page, "875\u00A0$ boşta. Açık işlemler şu an +34\u00A0$.")
        screen.assertTextShown(page, "Binance'e ulaşılamadı.")
    }
}
