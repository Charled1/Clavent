package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.budget.Entry
import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.Month
import dev.clavent.budget.db.BudgetDatabase
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.AssetClass
import dev.clavent.invest.CashFunds
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.db.*
import dev.clavent.money.MoneyQuestion
import dev.clavent.money.Slip
import dev.clavent.money.SlipSort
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
import java.time.YearMonth
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w390dp-h1900dp", sdk = [35], application = ScreenshotTestApplication::class)
class MovesInvestScreenshotTest {
    private val today = LocalDate.of(2026, 12, 22)

    @Test fun movesDark() = shot("moves-dark", true) { Moves() }

    @Test fun movesLightLarge() = shot("moves-light-large", false, 1.3f) { Moves() }

    @Test fun investmentDark() = shot("investment-dark", true) { Investments() }

    @Test fun investmentLightLarge() = shot("investment-light-large", false, 1.3f) { Investments() }

    @Test fun hiddenMoves() = shot("moves-hidden", true, 1.3f, true) { Moves() }

    @Test fun hiddenInvestment() = shot("investment-hidden", true, 1.3f, true) { Investments() }

    @Test fun individualReview() =
        shot("moves-review", false, 1.3f, height = 720) {
            val slip = Slip("a", today, "12:40", 48600, SlipSort.SPEND, "Mavi Mahalle Organik Ürünler Pazarı", "Market", "Örnek", "test")
            SlipInbox(
                listOf(
                    slip,
                    slip.copy(id = "b", sort = SlipSort.PAY, place = "Örnek Tekstil", category = ""),
                    slip.copy(id = "c", sort = SlipSort.INCOME, place = "Havale", category = ""),
                ),
                BudgetDatabase.SEED,
                Locale.forLanguageTag("tr-TR"),
                { _, _ -> },
                {},
                {},
                true,
                {},
            )
        }

    private fun shot(
        name: String,
        dark: Boolean,
        scale: Float = 1f,
        hidden: Boolean = false,
        height: Int = if (scale == 1f) 1220 else 1450,
        content: @Composable () -> Unit,
    ) {
        captureRoboImage(File("src/test/screenshots/$name.png")) {
            ClaventTheme(if (dark) AppSettings.Theme.DARK else AppSettings.Theme.LIGHT) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), LocalHideAmounts provides hidden) {
                    Box(Modifier.width(360.dp).height(height.dp).page()) { content() }
                }
            }
        }
    }

    @Composable
    private fun Moves() {
        val entries =
            (1..22).map { day ->
                Entry(
                    today.withDayOfMonth(day),
                    1500L * ((day * 7) % 11 + 1),
                    if (day == 10) Kind.FIXED else Kind.VARIABLE,
                    "Market",
                    if (day == 22) "Mavi Mahalle Organik Ürünler Pazarı" else "Manav",
                    "",
                    day.toLong(),
                    EntrySource.BANK,
                )
            }
        val slip = Slip("a", today, "12:40", 48600, SlipSort.SPEND, "Mavi Mahalle Organik Ürünler Pazarı", "Market", "Örnek", "test")
        MovesTab(
            Month(YearMonth.from(today), emptyList(), entries), today, BudgetDatabase.SEED, emptyList(),
            listOf(slip, slip.copy(id = "b", place = "Ada", category = "Ulaşım"), slip.copy(id = "c", place = "Kırtasiye", category = "")),
            listOf(MoneyQuestion.Bank("test", "Örnek Banka", 3)), {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> },
        )
    }

    @Composable
    private fun Investments() {
        val assets =
            listOf(
                AssetRow(1, AssetClass.GOLD, "GRAM", "Altın", "TRY"),
                AssetRow(2, AssetClass.FUND, "AAA", "Örnek Yenilikçi Teknolojiler Yatırım Fonu", "TRY"),
                AssetRow(3, AssetClass.CRYPTO, "ABC", "Ada", "TRY"),
            )
        val buys =
            assets.map {
                TradeRow(
                    it.id, it.id, TradeSide.BUY, BigDecimal.ONE, BigDecimal(45000), BigDecimal.ZERO,
                    "TRY", today.minusDays(21 - it.id * 4), TradeSource.MANUAL, null,
                )
            }
        val prices =
            (0..17).flatMap { n ->
                assets.map {
                    PriceRow(
                        assetId = it.id,
                        at = today.minusDays(n.toLong()).atTime(12, 50),
                        price = (61000 - it.id * 9000 + (n * 3791 % 6300)).toBigDecimal(),
                        currency = "TRY",
                        source = "test",
                        origin = PriceOrigin.FEED,
                    )
                }
            }
        val pending = EntryRow(1, today.minusDays(5), 500000, Kind.INVEST, 1, "", "", EntrySource.MANUAL, 0, 0)
        // Two money market funds: the budget's own and one nobody counts. Neither belongs to the numbers.
        val cash = listOf(AssetRow(4, AssetClass.FUND, "PPA", "Örnek Para Piyasası Fonu", "TRY"), AssetRow(5, AssetClass.FUND, "PPB", "PPB", "TRY"))
        val view =
            PortfolioView.build(
                assets + cash, buys + buys.first().copy(id = 4, assetId = 4), emptyList(),
                prices.take(3) + prices.first().copy(assetId = 4), assets.map { TargetRow(it.cls, 30) },
                emptyList(), listOf(pending), today, today.atTime(13, 0), CashFunds(pocket = "PPB"),
            )
        investContent(
            view,
            InvestPeriod.M1,
            {},
            recordedHistory(assets, buys, emptyList(), prices),
            InvestActions({}, {}, {}, {}, {}, {}, {}),
        )
    }
}
