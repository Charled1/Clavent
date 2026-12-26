package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.budget.ui.MoneyPage
import dev.clavent.futures.AccountState
import dev.clavent.futures.Ballot
import dev.clavent.futures.Candle
import dev.clavent.futures.Cond
import dev.clavent.futures.DailyReport
import dev.clavent.futures.DayCosts
import dev.clavent.futures.DayFinding
import dev.clavent.futures.DayFindingType
import dev.clavent.futures.DaySection
import dev.clavent.futures.ExitReason
import dev.clavent.futures.Experiment
import dev.clavent.futures.FeedItem
import dev.clavent.futures.Finding
import dev.clavent.futures.FuturesAccount
import dev.clavent.futures.GateSnapshot
import dev.clavent.futures.Hypothesis
import dev.clavent.futures.HypothesisType
import dev.clavent.futures.Kind
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Lesson
import dev.clavent.futures.MarketRegime
import dev.clavent.futures.Moves
import dev.clavent.futures.OpenBet
import dev.clavent.futures.Position
import dev.clavent.futures.PositionPlan
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleKey
import dev.clavent.futures.RuleMode
import dev.clavent.futures.RuleSet
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.ScanOutcome
import dev.clavent.futures.Seat
import dev.clavent.futures.Side
import dev.clavent.futures.SignalPair
import dev.clavent.futures.Sizing
import dev.clavent.futures.Source
import dev.clavent.futures.TradingDay
import dev.clavent.futures.WalletRead
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.settings.AskBody
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.util.Random
import kotlin.math.sin

/** The eight Vadeli pages of ADR-0103 over an invented account, in both themes, with large text and on a narrow phone. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = ScreenshotTestApplication::class)
class VadeliPagesTest {
    private val now = Instant.parse("2026-12-22T19:40:00Z").toEpochMilli()
    private val rules = RuleSet()
    private val plan = PositionPlan(first = 0.4, second = 0.7, trim = 0.33, trailAtr = 2.5, weakCloses = 2, holdMinutes = 2_880)

    private fun trade(
        id: String,
        symbol: String,
        side: Side,
        entry: Double,
        stop: Double,
        tp: Double,
        qty: Double,
        hours: Int,
        step: Int = 0,
        realized: Double = 0.0,
        kind: Kind = Kind.REAL,
    ) = Position(
        id, kind, "p-$id", symbol, side, entry, qty, stop, tp, now - hours * HOUR, now, setup = "kırılım", contextId = "A",
        management = plan, planStep = step, realizedPnl = realized, originalQty = if (step > 0) qty * 1.5 else null, invalidation = stop,
    )

    private val eth = trade("eth", "ETHUSDT", Side.LONG, 3_402.0, 3_334.0, 3_570.0, 0.55, 7)
    private val sol = trade("sol", "SOLUSDT", Side.LONG, 212.4, 213.1, 224.0, 4.2, 15, step = 1, realized = 9.6)
    private val xrp = trade("xrp", "XRPUSDT", Side.SHORT, 2.41, 2.468, 2.262, 480.0, 3)

    /** Fifty closed trades: real ones, virtual ones and virtual copies of orders that were never filled. */
    private val closed: List<Position> =
        Random(4).let { random ->
            (0 until 56).map { i ->
                val r = if (random.nextDouble() < 0.52) 0.4 + random.nextDouble() * 1.3 else -0.6 - random.nextDouble() * 0.5
                val at = now - (58 - i) * 12 * HOUR
                val kind = if (i % 3 == 0) Kind.REAL else Kind.PAPER
                trade("c$i", listOf("ETHUSDT", "SOLUSDT", "LINKUSDT")[i % 3], if (i % 5 == 0) Side.SHORT else Side.LONG, 100.0, 98.0, 104.0, 10.0, 0, kind = kind)
                    .copy(
                        openedAt = at, closedAt = at + 6 * HOUR, exit = 100 + 2 * r, r = r, pnl = r * 20, initialRisk = 20.0,
                        exitReason = if (r > 0) ExitReason.TP else ExitReason.STOP, commissionNet = -0.9, fundingNet = -0.3,
                    )
            }
        }
    private val doneToday =
        trade("done", "AVAXUSDT", Side.LONG, 41.0, 40.2, 42.8, 24.0, 9)
            .copy(closedAt = now - 2 * HOUR, exit = 40.2, exitReason = ExitReason.STOP, pnl = -21.4, r = -1.05, initialRisk = 20.4)

    private fun proposal(
        id: String,
        symbol: String,
        side: Side,
        status: ProposalStatus,
        at: Long,
        reasoning: String = "",
        lessons: List<String> = emptyList(),
        pendingUntil: Long? = null,
        invalidation: Double = 23.5,
    ) = Proposal(
        id, Source.entries.first(), symbol, side, 24.1, 23.55, 25.6, invalidation, "kırılım", reasoning, emptyList(), emptyMap(), lessons, at, at + 2 * HOUR,
        GateSnapshot(true, emptyList(), emptyList(), listOf(Finding("H4", "ok")), Sizing(33.0, 795.0, 159.0, 19.2, 36.6, 1.1, 1.9)),
        status, contextId = "A", pendingUntil = pendingUntil, management = plan,
    )

    private val asked =
        proposal(
            "ask",
            "LINKUSDT",
            Side.LONG,
            ProposalStatus.OPEN,
            now - 4 * 60_000,
            "Üç gündür aynı yerden dönen fiyat bu sabah yukarı geçti ve geri gelince tutundu.",
            listOf("l1"),
        )

    private fun votes(vararg yes: Boolean?) =
        Seat.entries.zip(yes.toList()) { seat, y ->
            Ballot(
                seat,
                y,
                when (seat) {
                    Seat.TREND -> "Dört saatlik ortalama yukarı bakıyor, fiyat onun %0,8 üstünde."
                    Seat.RISK -> "Stop son dipten %2,3 aşağıda; masraftan sonra kazanç riskin 1,9 katı."
                    Seat.MARKET -> "Bitcoin bugün %1,2 artıda, fonlama düşük."
                    Seat.AGAINST -> "Hacim son 20 saatte azalıyor, kırılım geri dönebilir."
                }.takeIf { y != null }.orEmpty(),
            )
        }

    private val proposals =
        listOf(
            asked.copy(votes = votes(true, true, true, false)),
            proposal("down", "DOGEUSDT", Side.LONG, ProposalStatus.SKIPPED, now - 60 * 60_000).copy(votes = votes(true, null, false, false)),
            proposal("p-eth", "ETHUSDT", Side.LONG, ProposalStatus.APPROVED, now - 7 * HOUR, "Düşüşten sonra alıcılar aynı yerde geri geldi.", invalidation = 3_340.0),
            proposal("p-sol", "SOLUSDT", Side.LONG, ProposalStatus.APPROVED, now - 15 * HOUR, "Yükseliş dinlendi, yeniden yukarı döndü.", invalidation = 209.0),
            proposal("wait", "DOTUSDT", Side.LONG, ProposalStatus.PENDING, now - 20 * 60_000, pendingUntil = now + 40 * 60_000),
        ) + closed.filterIndexed { i, _ -> i % 11 == 1 }.map { proposal(it.proposalId!!, it.symbol, it.side, ProposalStatus.EXPIRED, it.openedAt, pendingUntil = it.openedAt) } +
            closed.filterIndexed { i, _ -> i % 4 == 0 }.mapIndexed { i, t ->
                proposal(t.proposalId!!, t.symbol, t.side, ProposalStatus.APPROVED, t.openedAt, lessons = listOf("l1")).copy(votes = votes(true, i % 3 != 0, i % 4 != 0, i % 2 == 0))
            }

    private val account =
        AccountState(
            equity = 3_462.0, dayStartEquity = 3_480.0, tradesToday = 3, consecutiveLosses = 1, pauseUntil = null, openPositions = 3,
            stoplessPositions = 0, symbolsTradedToday = setOf("ETHUSDT"), openSymbols = setOf("ETHUSDT", "SOLUSDT", "XRPUSDT"),
            openRisk = 97.2, usedMargin = 640.0, peakEquity = 3_610.0,
            openBets = listOf(OpenBet("ETHUSDT", Side.LONG, 57.4), OpenBet("SOLUSDT", Side.LONG, 20.2), OpenBet("XRPUSDT", Side.SHORT, 19.6)),
        )
    private val scan =
        FeedItem.Scan(
            now - 9 * 60_000,
            40,
            3,
            "scan",
            details =
                listOf(
                    ScanCoin("LINKUSDT", ScanOutcome.PROPOSED),
                    ScanCoin("BTCUSDT", ScanOutcome.TREND_FLAT),
                    ScanCoin("ADAUSDT", ScanOutcome.FAR_FROM_EMA, listOf("4.20", "3")),
                    ScanCoin("DOGEUSDT", ScanOutcome.NO_SETUP),
                ),
        )
    private val marks = mapOf("ETHUSDT" to 3_438.0, "SOLUSDT" to 217.9, "XRPUSDT" to 2.428, "LINKUSDT" to 24.12)

    private fun look(
        account: AccountState? = this.account,
        connected: Boolean = true,
        positions: List<Position> = listOf(eth, sol, xrp, doneToday) + closed,
        proposals: List<Proposal> = this.proposals,
        rules: RuleSet = this.rules,
        auto: Boolean = true,
        demo: Boolean = false,
        otherKey: Boolean = false,
    ) = VadeliView(now, account, connected, otherKey, demo, rules, positions, proposals, marks, listOf(scan), auto, false, 0L)

    private val act = VadeliActions({}, {}, {}, {}, {}, {}, {})

    private val candles =
        Random(9).let { random ->
            (0 until 80).map { i ->
                val price = 3_370 + 40 * sin(i / 9.0) + i * 0.6 + random.nextDouble() * 9
                Candle(now - (80 - i) * HOUR, price, price + 14, price - 13, price + 2, 100.0)
            }
        }
    private val moves =
        Moves(
            day = mapOf("ETHUSDT" to 0.034, "SOLUSDT" to 0.045, "XRPUSDT" to 0.041, "LINKUSDT" to 0.048),
            bitcoin = mapOf("ETHUSDT" to 1.2, "SOLUSDT" to 1.45, "XRPUSDT" to 1.1, "LINKUSDT" to 1.3),
            links =
                mapOf(
                    setOf("ETHUSDT", "SOLUSDT") to 0.86,
                    setOf("ETHUSDT", "XRPUSDT") to 0.71,
                    setOf("SOLUSDT", "XRPUSDT") to 0.66,
                    setOf("LINKUSDT", "ETHUSDT") to 0.8,
                    setOf("LINKUSDT", "SOLUSDT") to 0.78,
                    setOf("LINKUSDT", "XRPUSDT") to 0.62,
                ),
        )

    private val changes =
        listOf(
            RuleChange(now - 14 * DAY, "R8b", 1.2, 1.5, "agent", "Küçük kazançlı fikirler masraftan sonra kaybettiriyor.", id = "a", ruleKey = "R8b"),
            RuleChange(now - 3 * DAY, "R6", 2.0, 1.5, "agent", "Oynaklık arttı, işlem başına daha az riske giriyorum.", id = "b", ruleKey = "R6"),
            RuleChange(now - 6 * DAY, "H4_dailyLossPct", 5.0, 4.0, "user", "", id = "c"),
        )

    private fun learned(): LearnedView =
        LearnedView.of(
            views = changes.sortedByDescending { it.at }.map { RuleChangeView(it, null, undoable = true, undone = false) },
            changes = changes,
            positions =
                closed +
                    closed.filterIndexed { i, _ -> i % 2 == 0 }.map {
                        it.copy(id = "e-" + it.id, proposalId = null, kind = Kind.EXPERIMENT, experiment = Experiment(RuleKey.R1, 25.0), r = it.r!! + 0.1)
                    },
            proposals = proposals,
            rules = listOf(LearnedRule("r1", "Cumartesi gecesi yeni işleme girme.", Cond.HourRange(0, 6), RuleMode.WARN, null, now - 9 * DAY, "A")),
            lessons =
                listOf(
                    Lesson("l1", "c0", Kind.REAL, "ETHUSDT", "kırılım", "", "", emptyList(), now - 20 * DAY, "", "A", "Kırılımdan sonra ilk geri dönüşü beklemek daha iyi fiyat veriyor."),
                    Lesson("l2", "c1", Kind.PAPER, "SOLUSDT", "kırılım", "", "", emptyList(), now - 2 * DAY, "", "A", "Gece hacim düşükken kırılımlar çabuk geri dönüyor."),
                ),
            contextId = "A",
            portfolio = 0L,
            changedAt = { 0L },
            now = now,
        )

    private val learnedActions = LearnedActions({}, {}, {}, {})

    private fun report(
        daysAgo: Long,
        net: Double,
    ): DailyReport {
        val day = TradingDay.dayOf(now).minusDays(daysAgo)
        return DailyReport(
            day = day.toString(), demo = false, writtenAt = now, updatedAt = now,
            sections =
                listOf(
                    DaySection(Kind.REAL, 3, 3, 0, 1, 2, net, net / 20, 1, 1, 0, null, DayCosts(commission = -2.4, funding = -0.7)),
                    DaySection(Kind.PAPER, 8, 9, 0, 5, 4, 18.75, 0.21, 4, 0, 3, -6.1, DayCosts(commissionEstimated = -7.9, fundingEstimated = -0.85)),
                ),
            findings = listOf(DayFinding(DayFindingType.LOSS_OVER_PLAN, Kind.REAL, 1, -4.2, listOf("AVAXUSDT"))),
            weakening = emptyList(), missed = null, undecided = 1,
            hypothesis = Hypothesis(HypothesisType.SETUP_LOSES, Kind.PAPER, "kırılım", 10, -0.42, now),
        )
    }

    private val reports =
        DailyReportPage(report(0, -21.4), listOf(report(1, 34.2), report(2, 12.1), report(3, -18.6), report(5, 41.0), report(6, -7.3)))

    private val own =
        OwnView(
            demo = false, auto = true, scanning = true, rules = rules, realKey = true, demoKey = false,
            wallet = WalletRead.Ok(FuturesAccount(3_462.0, 3_440.0, 1_800.0, 22.0)), equity = 3_462.0, peak = 3_610.0, open = 3, waiting = 0,
            changes = changes, switching = null, stopped = null, busy = false,
        )

    /** Everything the page can ask the user to mend at once. */
    private val ownBroken = own.copy(demo = true, auto = false, scanning = false, wallet = null, equity = null, peak = null, open = 0, waiting = 2, changes = emptyList())

    private val ownActions = OwnActions({}, {}, {}, { _, _ -> }, {}, {})

    @Composable
    private fun Tab(content: @Composable () -> Unit) = Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) { content() }

    private fun pages(): List<Triple<String, Int, @Composable () -> Unit>> =
        listOf(
            Triple("today", 1900) { Tab { TodayPage(look(), act) } },
            Triple("trade", 1700) { TradePage(look(), "eth", candles, act) {} },
            Triple("why", 2700) { WhyPage(look(), "ask", act, false) {} },
            Triple("why_down", 1500) { WhyPage(look(), "down", act, false) {} },
            Triple("lab", 1900) { Tab { LabPage(board, pairs, false, {}) {} } },
            Triple("together", 2200) { TogetherPage(look(), moves, {}, Dispatchers.Unconfined) },
            Triple("learned", 2700) { Tab { LearnedPage(learned(), learnedActions) } },
            Triple("report", 1500) { Tab { ReportPage(reports, listOf(eth, sol, xrp, doneToday), now, {}) {} } },
            Triple("own", 700) { MoneyPage("Vadeli ayarı", {}) { OwnHome(own, ownActions) } },
            Triple("own_limits", 700) { MoneyPage("Öteki sınırlar", {}) { OwnLimits(own, ownActions) {} } },
            Triple("own_day", 420) { AskBody("Bir günde en çok ne kaybedeyim?") { LimitAsk(LossLimit.DAILY, own, Dispatchers.Unconfined) {} } },
            Triple("own_total", 620) { AskBody("En yüksek yerinden ne kadar düşebilir?") { LimitAsk(LossLimit.TOTAL, own, Dispatchers.Unconfined) {} } },
            Triple("own_account", 420) { AskBody("Hangi hesapta çalışayım?") { AccountWays(own) {} } },
            Triple("own_auto", 420) { AskBody("Fırsat bulunca ne yapayım?") { AutoWays(own) {} } },
        )

    /** The sample workshop with the market each trade was opened in. */
    private val board =
        StrategyBoard.of(
            StrategySamples.strategies,
            StrategySamples.trades.mapIndexed { i, t -> t.copy(regime = listOf(MarketRegime.UP, MarketRegime.UP, MarketRegime.RANGE, MarketRegime.UP, MarketRegime.RANGE, MarketRegime.DOWN)[i % 6]) },
            StrategySamples.NOW,
        )

    private val pairs =
        (0 until 14).map {
            SignalPair(
                "S4",
                now - it * DAY,
                if (it % 3 == 0) -1.0 else 0.9,
                if (it % 5 == 2) {
                    null
                } else if (it % 3 == 0) {
                    -1.08
                } else {
                    0.8
                },
            )
        }

    private fun shot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        width: Int = 392,
        height: Int = 1900,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/vadeli_$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(width.dp).height(height.dp).page()) { content() } }
    }

    @Test fun everyPageDark() = pages().forEach { (name, height, page) -> shot("${name}_dark", height = height, content = page) }

    @Test fun everyPageLight() = pages().forEach { (name, height, page) -> shot("${name}_light", AppSettings.Theme.LIGHT, height = height, content = page) }

    @Config(fontScale = 1.3f)
    @Test
    fun everyPageLargeOnANarrowPhone() = pages().forEach { (name, height, page) -> shot("${name}_large", width = 340, height = minOf(2600, height * 8 / 5), content = page) }

    /** What the pages say when there is nothing to show: no key, no trade, no strategy, nothing learned, no report. */
    @Test fun emptyPages() {
        val none = look(account = null, connected = false, positions = emptyList(), proposals = emptyList(), auto = false)
        shot("empty", height = 2500) {
            Tab {
                TodayPage(none, act)
                LabPage(StrategySamples.none, emptyList(), false, {}) {}
                LearnedPage(LearnedView(emptyList(), emptyList(), emptyList(), emptyList()), learnedActions)
                ReportPage(DailyReportPage(null, emptyList()), emptyList(), now, {}) {}
            }
        }
        shot("empty_own", height = 900) { MoneyPage("Vadeli ayarı", {}) { OwnHome(ownBroken, ownActions) } }
        shot(
            "other_key",
            height = 700,
        ) { Tab { TodayPage(look(account = null, connected = false, otherKey = true, demo = true, positions = emptyList(), proposals = emptyList(), auto = false), act) } }
        shot("empty_together", height = 500) { TogetherPage(none, null, {}, Dispatchers.Unconfined) }
        shot("kept", height = 1700) { TradePage(look(), "sol", emptyList(), act) {} }
    }

    @Test fun `the day is told only from an account that answered`() {
        assertNull(look(account = null).day)
        val day = look().day!!
        assertEquals(174.0, day.limit, 1e-9)
        assertEquals(18.0, day.lost, 1e-9)
        assertEquals(174.0 - 18.0 - 97.2, day.free, 1e-9)
    }

    @Test fun `a fall to the limit is told and a wider limit ends it`() {
        assertFalse(look().fallen)
        val low = account.copy(equity = 3_610.0 * 0.84)
        assertTrue(look(account = low).fallen)
        assertFalse(look(account = low, rules = rules.copy(h9DrawdownPct = 20.0)).fallen)
    }

    @Test fun `an answered or old idea is not asked about`() {
        assertEquals("ask", look().asking?.id)
        assertNull(look(proposals = listOf(asked.copy(expiresAt = now - 1))).asking)
        assertNull(look(proposals = listOf(asked.copy(status = ProposalStatus.SKIPPED))).asking)
    }

    @Test fun `virtual trades are shown as one only while there is no real one`() {
        val paper = trade("v", "ADAUSDT", Side.LONG, 1.0, 0.95, 1.1, 100.0, 1, kind = Kind.PAPER)
        assertEquals(listOf("eth", "sol", "xrp").sorted(), look(positions = listOf(eth, sol, xrp, paper)).together.map { it.position.id }.sorted())
        assertEquals(listOf("v"), look(positions = listOf(paper)).together.map { it.position.id })
    }

    private companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
