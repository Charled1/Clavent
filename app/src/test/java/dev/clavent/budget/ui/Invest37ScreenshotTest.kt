package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.invest.AssetClass
import dev.clavent.invest.AssetView
import dev.clavent.invest.ClassView
import dev.clavent.invest.Holding
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Stitch 37 ("Para hub + Yatırım girişi") visual lock (ADR-0060): the investment entry screen —
 * total portfolio card with its period-change pill and line, the asset count and the percent pills —
 * over fixed fake data shaped like the mockup, dark theme.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w390dp-h860dp", sdk = [35], application = ScreenshotTestApplication::class)
class Invest37ScreenshotTest {
    @Test
    fun invest37HubDark() {
        captureRoboImage(File("src/test/screenshots/invest37.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(360.dp).height(800.dp).page()) {
                    investContent(
                        view = invest37View(),
                        period = InvestPeriod.W1,
                        onPeriod = {},
                        chartPoints =
                            chartPoints().mapIndexed { index, value ->
                                InvestmentPoint(LocalDate.of(2026, 12, index + 1), BigDecimal(181000), value)
                            },
                        actions =
                            InvestActions(
                                onAddAsset = {},
                                onOpenClass = {},
                                onOpenAsset = {},
                                onPending = {},
                                onNoteNow = {},
                                onNoteLater = {},
                                onDeviationChat = {},
                            ),
                    )
                }
            }
        }
    }

    private fun chartPoints(): List<BigDecimal> {
        return listOf(180_900, 181_200, 180_800, 182_000, 183_100, 184_250).map { BigDecimal(it) }
    }

    private fun invest37View(): PortfolioView {
        fun asset(
            id: Long,
            cls: AssetClass,
            symbol: String,
            name: String,
            currency: String,
            quantity: String,
            avgCost: String,
            price: String,
            value: String,
            cost: String,
        ) = AssetView(
            asset = AssetRow(id, cls, symbol, name, currency),
            holding = Holding(BigDecimal(quantity), BigDecimal(avgCost), BigDecimal.ZERO, BigDecimal.ZERO),
            lastPrice =
                PriceRow(
                    1,
                    id,
                    LocalDateTime.of(2026, 12, 13, 10, 0),
                    BigDecimal(price),
                    currency,
                    if (cls == AssetClass.CRYPTO) "binance" else "yahoo",
                    PriceOrigin.FEED,
                ),
            valueTry = BigDecimal(value),
            costTry = BigDecimal(cost),
            stale = false,
            deposit = null,
            realizedTry = BigDecimal.ZERO,
        )

        fun cls(
            assetClass: AssetClass,
            value: String,
            cost: String,
            share: Double,
            assets: List<AssetView>,
        ) = ClassView(
            cls = assetClass,
            valueTry = BigDecimal(value),
            costTry = BigDecimal(cost),
            share = share,
            target = null,
            deviation = null,
            assets = assets,
            hasStale = false,
        )

        val btc =
            asset(1, AssetClass.CRYPTO, "BTC", "Bitcoin", "USD", "0.0245", "3100000", "3200000", "78400", "76000")
        val gold =
            asset(2, AssetClass.GOLD, "ALTIN", "Gram altın", "TRY", "21.4", "2943", "3000", "64200", "63000")
        val thyao =
            asset(3, AssetClass.BIST, "THYAO", "Türk Hava Yolları", "TRY", "140", "300", "297.5", "41650", "42000")
        return PortfolioView(
            totalTry = BigDecimal(184_250),
            costTry = BigDecimal(181_000),
            realizedThisYear = BigDecimal(1_240),
            classes =
                listOf(
                    cls(AssetClass.CRYPTO, "78400", "76000", 42.6, listOf(btc)),
                    cls(AssetClass.GOLD, "64200", "63000", 34.8, listOf(gold)),
                    cls(AssetClass.BIST, "41650", "42000", 22.6, listOf(thyao)),
                ),
            notes = emptyList(),
            pendingEntries = emptyList(),
        )
    }
}
