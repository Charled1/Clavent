package dev.clavent.ui.futures

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.futures.DailyReport
import dev.clavent.futures.DailyReportBuilder
import dev.clavent.futures.DailyReports
import dev.clavent.futures.DayCosts
import dev.clavent.futures.DayFinding
import dev.clavent.futures.DayFindingType
import dev.clavent.futures.DaySection
import dev.clavent.futures.Hypothesis
import dev.clavent.futures.HypothesisCheck
import dev.clavent.futures.HypothesisState
import dev.clavent.futures.HypothesisType
import dev.clavent.futures.Kind
import dev.clavent.futures.MissedGroup
import dev.clavent.futures.MissedReport
import dev.clavent.futures.Position
import dev.clavent.futures.ReportAccount
import dev.clavent.futures.Side
import dev.clavent.futures.SqliteFuturesStore
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.Weakening
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** The daily report page (ADR-0095) over a made-up day, its texts in both languages and its database row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = dev.clavent.ui.ScreenshotTestApplication::class,
    qualifiers = "tr-w360dp-h1900dp-xhdpi",
)
class DailyReportTabTest {
    private val locale = Locale.getDefault()
    private val day = LocalDate.parse("2026-12-19")
    private val end = DailyReportBuilder.startOf(day.plusDays(1))

    private val report =
        DailyReport(
            day = day.toString(),
            demo = false,
            writtenAt = end + 600_000,
            updatedAt = end + 4_200_000,
            sections =
                listOf(
                    DaySection(
                        Kind.REAL, 2, 3, 1, 1, 2, -12.4, -0.35, 1, 1, 0, null,
                        DayCosts(
                            commission = -1.82,
                            commissionEstimated = -0.41,
                            commissionMissing = 1,
                            funding = -0.36,
                            fundingMissing = 1,
                        ),
                    ),
                    DaySection(
                        Kind.PAPER, 8, 9, 0, 5, 4, 18.75, 0.21, 4, 0, 3, -6.1,
                        DayCosts(
                            commissionEstimated = -7.9,
                            commissionMissing = 2,
                            fundingEstimated = -0.85,
                            fundingMissing = 3,
                        ),
                    ),
                ),
            findings =
                listOf(
                    DayFinding(DayFindingType.LOSS_OVER_PLAN, Kind.REAL, 1, -8.2, listOf("SOLUSDT")),
                    DayFinding(DayFindingType.STOP_UNVERIFIED, Kind.REAL, 1, null, listOf("XRPUSDT")),
                    DayFinding(DayFindingType.QUICK_REENTRY, Kind.PAPER, 2, -9.3, listOf("AVAXUSDT", "SOLUSDT")),
                ),
            weakening =
                listOf(
                    Weakening("trend_pullback", Kind.PAPER, 24, 0.31, -0.42),
                    Weakening("Gece kırılımı", trades = 31, step = StrategyStepKind.WEAKENED),
                ),
            missed =
                MissedReport(
                    MissedGroup("ALL", 5, 2, 3, 2, 3, -0.18),
                    listOf(MissedGroup("R1+R8b", 3, 1, 2, 1, 2, -0.3), MissedGroup("SKIPPED", 2, 1, 1, 1, 1, 0.1)),
                    listOf("p1"),
                ),
            undecided = 2,
            check =
                HypothesisCheck(
                    Hypothesis(HypothesisType.TRADES_WIN, Kind.PAPER, from = 0),
                    HypothesisState.REFUTED,
                    6,
                    -0.12,
                ),
            hypothesis = Hypothesis(HypothesisType.SETUP_LOSES, Kind.PAPER, "trend_pullback", 10, -0.42, end),
        )

    private val today =
        report.copy(
            day = day.plusDays(1).toString(),
            demo = true,
            sections = emptyList(),
            findings = emptyList(),
            weakening = emptyList(),
            missed = null,
            undecided = 0,
            check = HypothesisCheck(report.hypothesis, HypothesisState.OPEN, 2, -0.2),
        )

    @Before fun turkish() = Locale.setDefault(Locale.forLanguageTag("tr-TR"))

    @After fun restoreLocale() = Locale.setDefault(locale)

    @Test fun finishedDark() = shot("daily-report-dark", AppSettings.Theme.DARK, DailyReportPage(today, listOf(report)))

    @Test fun finishedLight() {
        shot("daily-report-light", AppSettings.Theme.LIGHT, DailyReportPage(today, listOf(report)))
    }

    @Test
    @Config(qualifiers = "tr-w360dp-h900dp-xhdpi")
    fun quietToday() = shot("daily-report-today-light", AppSettings.Theme.LIGHT, DailyReportPage(today, emptyList()))

    private fun shot(
        name: String,
        theme: AppSettings.Theme,
        page: DailyReportPage,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.fillMaxSize().background(Cp.colors.bgBase)) { DailyReportTab(page) {} } }
    }

    @Test fun `every text exists in both languages with the same values`() {
        val placeholder = Regex("""%\d\${'$'}[sd]""")

        fun texts(dir: String) =
            Regex("""<string name="(\w+)">(.*)</string>""")
                .findAll(File("src/main/res/$dir/strings_daily_report.xml").readText())
                .associate { row ->
                    row.groupValues[1] to placeholder.findAll(row.groupValues[2]).map { it.value }.sorted().toList()
                }
        val turkish = texts("values-tr")
        assertTrue(turkish.size > 60)
        assertEquals(texts("values"), turkish)
    }

    @Test
    @Config(qualifiers = "en-w360dp-h900dp-xhdpi")
    fun `a claim resting on one trade says trade in English`() {
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        assertEquals(
            "Based on 1 trade, mean +0.50R. It does not count in the test.",
            res.getQuantityString(dev.clavent.R.plurals.daily_basis, 1, 1, "+0.50R"),
        )
        assertEquals(
            "Based on 10 trades, mean -0.42R. They do not count in the test.",
            res.getQuantityString(dev.clavent.R.plurals.daily_basis, 10, 10, "-0.42R"),
        )
    }

    @Test fun `the report survives the database and is replaced there`() =
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Application>()
            var now = end + DailyReports.SETTLE_MS
            val store = SqliteFuturesStore(context)
            val trade =
                Position(
                    "t", Kind.PAPER, null, "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0,
                    end - 7_200_000, end - 3_600_000,
                    closedAt = end - 3_600_000, pnl = -5.0, r = -1.0, setup = "“trend”\nçekilme", contextId = "A",
                )
            store.savePosition(trade)

            fun reports(store: SqliteFuturesStore) = DailyReports(store, { now }, { 0L }) { ReportAccount("A", true) }
            assertEquals(1, reports(store).write())
            val reopened = SqliteFuturesStore(context)
            val first = reports(reopened).all().single()
            assertEquals(-5.0, first.sections.single().net!!, 0.0)
            now += 60_000
            reopened.savePosition(trade.copy(pnl = -6.0))
            assertEquals(1, reports(reopened).write())
            assertEquals(1, reopened.journal(99).size)
            assertEquals(-6.0, reports(reopened).all().single().sections.single().net!!, 0.0)
        }
}
