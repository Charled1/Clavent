package dev.clavent.ui.futures

import dev.clavent.futures.Side
import dev.clavent.futures.Strategy
import dev.clavent.futures.StrategyCode
import dev.clavent.futures.StrategyExam
import dev.clavent.futures.StrategyExit
import dev.clavent.futures.MarketRegime
import dev.clavent.futures.StrategyLab
import dev.clavent.futures.StrategyLineage
import dev.clavent.futures.StrategyPlan
import dev.clavent.futures.StrategyScore
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyStep
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.StrategyTrade
import dev.clavent.futures.Timeframe
import kotlin.random.Random

/** A made-up workshop after three months: one proven strategy, one on trial, one retired and two that failed. */
internal object StrategySamples {
    const val NOW = 1_792_800_000_000L
    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private val coins = listOf("BTCUSDT", "ETHUSDT", "SOLUSDT")

    private val nightPlan =
        StrategyPlan(
            timeframe = Timeframe.H1,
            long = "close > highest(20) and btc.close > btc.ema(200) and hour >= 18",
            stopAtr = 1.5,
            targetR = 2.5,
            maxBars = 36,
        )
    private val panicPlan =
        StrategyPlan(timeframe = Timeframe.H4, long = "rsi(14) < 24 and close > ema(200)", stopAtr = 2.0, targetR = 1.0, maxBars = 18)

    val night =
        strategy(
            "S4",
            "Gece kırılımı",
            "Akşam saatlerinde, Bitcoin yükselişteyken son 20 saatin tepesi aşılınca alır.",
            nightPlan,
            StrategyStatus.PROVEN,
            NOW - 74 * DAY,
            listOf(step(StrategyStepKind.PASSED, 74, 41, 0.0), step(StrategyStepKind.PROVEN, 12, 36, 0.49)),
            idea = "Amerika seansında açılan hareketler gece boyunca sürüyor; Bitcoin yönü onaylıyorsa kırılımın geri dönme payı azalıyor.",
        )
    private val panic =
        strategy(
            "S5",
            "Panik dönüşü",
            "Yükselen piyasada sert düşüşten sonra ilk toparlanmada alır.",
            panicPlan,
            StrategyStatus.TRIAL,
            NOW - 21 * DAY,
            listOf(step(StrategyStepKind.PASSED, 21, 28, 0.0)),
        )
    private val squeeze =
        strategy(
            "S2",
            "Sıkışma çıkışı",
            "Oynaklık düştükten sonra ilk güçlü mumun yönünde girer.",
            nightPlan.copy(long = "stdev(20) < 0.5 * stdev(100) and close > highest(12)"),
            StrategyStatus.RETIRED,
            NOW - 88 * DAY,
            listOf(step(StrategyStepKind.PASSED, 88, 33, 0.0), step(StrategyStepKind.RETIRED_LOSS, 33, 46, -0.05)),
        )
    private val gap =
        strategy(
            "S1",
            "Hafta sonu boşluğu",
            "Pazartesi açılışında hafta sonu hareketinin tersine girer.",
            panicPlan.copy(long = "weekday == 1 and change(12) < -3"),
            StrategyStatus.REFUSED,
            NOW - 90 * DAY,
            listOf(step(StrategyStepKind.FAILED_FEW, 90, 9, 0.12)),
        )
    private val funding =
        strategy(
            "S3",
            "Hacim patlaması",
            "Hacim ortalamanın üç katına çıkınca mumun yönünde girer.",
            panicPlan.copy(long = "volume > 3 * sma(50, volume) and close > open"),
            StrategyStatus.REFUSED,
            NOW - 79 * DAY,
            listOf(step(StrategyStepKind.FAILED_NO_EDGE, 79, 52, 0.04)),
        )

    val strategies = listOf(gap, squeeze, funding, night, panic)

    val trades: List<StrategyTrade> =
        live(night, 43, 74, 0.44, seed = 11) +
            live(squeeze, 46, 88, 0.28, seed = 5, until = 33) +
            live(panic, 8, 20, 0.62, seed = 3) +
            StrategyTrade("S4", "ETHUSDT", Side.LONG, NOW - 5 * HOUR, 3_412.0, 3_371.0, 3_514.5, 0.74)

    /** Two versions of [night] after seven weeks: one leads, one has only begun and trades in a rising market only. */
    private val patient =
        strategy(
            "S6",
            "Sabırlı gece",
            "Aynı kırılımda alır, kazancı daha uzun taşır.",
            nightPlan.copy(targetR = 3.0, maxBars = 48),
            StrategyStatus.TRIAL,
            NOW - 50 * DAY,
            listOf(step(StrategyStepKind.PASSED, 50, 37, 0.0)),
        ).copy(lineage = StrategyLineage("S4", "S4", 1, "S4", NOW - 50 * DAY))
    private val rising =
        strategy(
            "S7",
            "Yükselişte gece",
            "Aynı kırılımda yalnız piyasa yükselirken alır.",
            nightPlan.copy(regimes = listOf(MarketRegime.UP)),
            StrategyStatus.TRIAL,
            NOW - 3 * DAY,
            listOf(step(StrategyStepKind.PASSED, 3, 24, 0.0)),
        ).copy(lineage = StrategyLineage("S4", "S4", 2, "S4", NOW - 3 * DAY))

    val raceBoard: StrategyBoard
        get() {
            val judged = coins.associateWith { NOW - HOUR }
            val rows = (strategies + patient + rising).map { if (it.active) it.copy(judged = judged) else it }
            return StrategyBoard.of(rows, trades + live(patient, 44, 50, 0.5, seed = 2), NOW)
        }

    val board: StrategyBoard get() = StrategyBoard.of(strategies, trades, NOW)
    val none: StrategyBoard get() = StrategyBoard.of(emptyList(), emptyList(), NOW)

    val bench: StrategyLab.Bench
        get() =
            StrategyLab.Bench(
                tries = 7,
                code = StrategyCode.of(nightPlan.copy(long = "close > ema(50) and rsi(14) < 45 and close > high[1]")),
                score = StrategyScore(118, 0.06, 0.47, 0.11, 9.4),
            )

    private fun step(
        kind: StrategyStepKind,
        daysAgo: Int,
        trades: Int,
        avgR: Double,
    ) = StrategyStep(NOW - daysAgo * DAY, kind, trades, avgR)

    private fun strategy(
        id: String,
        name: String,
        how: String,
        plan: StrategyPlan,
        status: StrategyStatus,
        createdAt: Long,
        steps: List<StrategyStep>,
        idea: String = "",
    ): Strategy {
        val exam = steps.first()
        val random = Random(id.hashCode())
        // Enough wins to gain a little whatever the target is.
        val wins = 1.45 / (plan.targetR + 1)
        val practice = results(random, 124, wins, plan.targetR)
        val sealed = results(random, exam.trades, wins, plan.targetR)
        return Strategy(
            id = id,
            name = name,
            how = how,
            idea = idea,
            plan = plan,
            symbols = coins,
            status = status,
            createdAt = createdAt,
            exam =
                StrategyExam(
                    from = createdAt - 365 * DAY,
                    sealedFrom = createdAt - 120 * DAY,
                    to = createdAt,
                    practice = score(practice, 0.08),
                    sealed = score(sealed, 0.13),
                    anyEntryR = 0.02,
                    practiceCurve = practice.runningFold(0.0, Double::plus),
                    sealedCurve = sealed.runningFold(0.0, Double::plus),
                ),
            steps = steps.map { if (it.kind == StrategyStepKind.PASSED) it.copy(avgR = sealed.average()) else it },
        )
    }

    private fun results(
        random: Random,
        count: Int,
        wins: Double,
        target: Double,
    ) = List(count) { if (it < count * wins) target - 0.05 else -1.04 }.shuffled(random)

    private fun score(
        results: List<Double>,
        error: Double,
    ): StrategyScore {
        val total = results.runningFold(0.0, Double::plus)
        val drop = total.indices.maxOf { i -> total.take(i + 1).max() - total[i] }
        return StrategyScore(results.size, results.average(), results.count { it > 0 }.toDouble() / results.size, error, drop)
    }

    private fun live(
        strategy: Strategy,
        count: Int,
        from: Int,
        wins: Double,
        seed: Int,
        until: Int = 1,
    ): List<StrategyTrade> {
        val random = Random(seed)
        val gap = (from - until) * DAY / count
        return results(random, count, wins, strategy.plan.targetR).mapIndexed { i, r ->
            val at = NOW - from * DAY + i * gap
            val reason = if (r > 0) StrategyExit.TARGET else StrategyExit.STOP
            StrategyTrade(strategy.id, coins[i % 3], Side.LONG, at, 100.0, 98.0, 105.0, r, at + 9 * HOUR, 100 + 2 * r, reason)
        }
    }
}
