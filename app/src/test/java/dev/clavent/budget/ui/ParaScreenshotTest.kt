package dev.clavent.budget.ui

import androidx.compose.foundation.background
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
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * 2.0 Para visual locks (ADR-0060, Stitch 19): the investment overview in the dark theme,
 * over fixed fake data. Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w390dp-h860dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class ParaScreenshotTest {
    @Test
    fun investOverviewDark() {
        captureRoboImage(java.io.File("src/test/screenshots/para-invest.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Box(Modifier.width(360.dp).height(800.dp).background(Cp.colors.bgBase)) {
                    investContent(
                        view = investView(),
                        period = InvestPeriod.M1,
                        onPeriod = {},
                        chartPoints = chartPoints().mapIndexed { index, value ->
                            InvestmentPoint(java.time.LocalDate.of(2026, 12, index + 1), BigDecimal(182000), value)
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

    private fun chartPoints(): List<BigDecimal> =
        listOf(
            170_000,
            172_000,
            171_500,
            175_000,
            178_000,
            177_000,
            180_000,
            182_500,
            181_000,
            184_000,
            185_500,
            186_420,
        ).map { BigDecimal(it) }

    private fun investView(): PortfolioView {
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
                    LocalDateTime.of(2026, 12, 12, 10, 0),
                    BigDecimal(price),
                    currency,
                    "yahoo",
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
            target: Int?,
            assets: List<AssetView>,
        ) = ClassView(
            cls = assetClass,
            valueTry = BigDecimal(value),
            costTry = BigDecimal(cost),
            share = share,
            target = target,
            deviation = target?.let { share - it },
            assets = assets,
            hasStale = false,
        )

        val bist =
            asset(
                1,
                AssetClass.BIST,
                "THYAO",
                "Türk Hava Yolları",
                "TRY",
                "120",
                "300",
                "322",
                "38640",
                "36000",
            )
        val gold = asset(2, AssetClass.GOLD, "GRAM", "Gram altın", "TRY", "25", "3000", "3100", "77500", "75000")
        val fund = asset(3, AssetClass.FUND, "AFT", "AFT fonu", "TRY", "1000", "21.5", "21.3", "21300", "21500")
        val dollar = asset(4, AssetClass.COMMODITY, "USD", "ABD Doları", "USD", "1000", "34", "34.9", "34900", "34000")
        return PortfolioView(
            totalTry = BigDecimal(186_420),
            costTry = BigDecimal(182_000),
            realizedThisYear = BigDecimal(1_240),
            classes =
                listOf(
                    cls(AssetClass.BIST, "38640", "36000", 20.7, 35, listOf(bist)),
                    cls(AssetClass.GOLD, "77500", "75000", 41.6, null, listOf(gold)),
                    cls(AssetClass.FUND, "21300", "21500", 11.4, null, listOf(fund)),
                    cls(AssetClass.COMMODITY, "34900", "34000", 18.7, null, listOf(dollar)),
                ),
            notes = emptyList(),
            pendingEntries = emptyList(),
        )
    }
}
