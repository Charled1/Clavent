package dev.clavent.ui.mind

import dev.clavent.signal.Answer
import dev.clavent.signal.Area
import dev.clavent.signal.BalanceNow
import dev.clavent.signal.Better
import dev.clavent.signal.DaySeries
import dev.clavent.signal.Days
import dev.clavent.signal.Evidence
import dev.clavent.signal.Measure
import dev.clavent.signal.MindInputs
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindScan
import dev.clavent.signal.Payment
import dev.clavent.signal.Prediction
import dev.clavent.signal.Track
import dev.clavent.signal.Watched
import java.time.LocalDate
import kotlin.random.Random

/** Eight made-up weeks put through the real scan: groceries doubled on weekends, long screen evenings cost sleep. */
internal object MindSample {
    val today: LocalDate = LocalDate.of(2026, 12, 22)

    private fun days(value: (LocalDate, Int) -> Double) = (0..56).associate { i -> today.minusDays(56L - i).let { it to value(it, i) } }

    private fun inputs(): MindInputs {
        val r = Random(4)
        val market = days { d, i -> if (i == 56) 640.0 else (150.0 + r.nextInt(80)) * if (Days.weekend(d) && i >= 42) 3.4 else 1.0 }
        val spend = market.mapValues { (d, v) -> v + 90 + r.nextInt(120) + if (Days.weekend(d)) 60 else 0 }
        val screen = days { _, _ -> 150.0 + r.nextInt(120) }
        val sleep = days { d, i -> if (i == 56) 395.0 else 500.0 - 0.8 * ((screen[d.minusDays(1)] ?: 210.0) - 150) + r.nextInt(30) }
        val steps = days { _, i -> if (i == 56) 2_100.0 else 3_000.0 + r.nextInt(2_400) }
        val paper = days { _, i -> if (i == 56) 14.2 else r.nextInt(90) - 40.0 }

        fun row(
            area: Area,
            key: String,
            name: String,
            values: Map<LocalDate, Double>,
            measure: Measure,
            better: Better,
            part: Boolean = false,
        ) = Watched(area, DaySeries(key, values, adds = key != "sleep"), name, measure, better, part)
        val total = row(Area.BUDGET, "spend", "Harcama", spend, Measure.LIRA, Better.LESS)
        val records = market.entries.sortedByDescending { it.key }.take(20).map { Evidence(if (it.key.dayOfMonth % 2 == 0) "Migros" else "CarrefourSA", it.key, it.value) }
        return MindInputs(
            today,
            listOf(
                total,
                row(Area.BUDGET, "spend:Market", "Market", market, Measure.LIRA, Better.LESS, part = true),
                row(Area.HEALTH, "steps", "Adım", steps, Measure.COUNT, Better.MORE),
                row(Area.HEALTH, "sleep", "Uyku", sleep, Measure.MINUTES, Better.MORE),
                row(Area.HEALTH, "water", "Su", days { _, i -> 5.0 + i % 4 }.filterKeys { it != today && it >= today.minusDays(6) }, Measure.GLASSES, Better.MORE),
                row(Area.FUTURES, "paper", "Sanal sonuç", paper, Measure.USDT, Better.MORE),
                row(Area.SCREEN, "screen", "Ekran süresi", screen, Measure.MINUTES, Better.LESS),
            ),
            BalanceNow(
                13_500.0,
                total.series,
                listOf(Payment(today.plusDays(3), "Elektrik", 780.0), Payment(today.plusDays(6), "Kart", 4_200.0)),
                LocalDate.of(2026, 12, 31),
            ),
            records = mapOf("spend:Market" to records),
        )
    }

    fun memory(): MindMemory {
        val past =
            (0 until 9).map { i ->
                val due = today.minusDays(9L - i)
                Prediction("week:sleep:$due", if (i < 5) "health" else "budget", 1.0, 2.0, due, due.minusDays(7), if (i == 1 || i == 3) 5.0 else 1.5)
            }
        val data = inputs()
        val answers = listOf(Answer("old", Area.BUDGET, used = true, day = today.minusDays(30)))
        val track = MindScan.predict(data, Track(past))
        return MindMemory(view = MindScan.run(data, track, answers, 0L), answers = answers, track = track.all)
    }
}
