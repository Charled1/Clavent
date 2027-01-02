package dev.clavent.invest

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What the model-free rule engine found (spec "Uyarılar ve asistan notları"). */
sealed interface Rule {
    val scope: String

    /** What this is about: the same key is not news again for [quietDays]. */
    val key: String
    val quietDays: Long

    data class Deviation(
        val cls: AssetClass,
        val share: Double,
        val target: Int,
    ) : Rule {
        override val scope get() = cls.name
        override val key get() = "deviation:${cls.name}:$target"
        override val quietDays get() = 7L
    }

    data class Maturity(
        val assetId: Long,
        val bank: String,
        val end: LocalDate,
        val maturityTry: BigDecimal,
        /** The day has come: worth a second word after "in three days". */
        val due: Boolean = false,
    ) : Rule {
        override val scope get() = "asset:$assetId"
        override val key get() = "maturity:$assetId:$end:$due"
        override val quietDays get() = 7L
    }

    data class Stale(
        val assetIds: List<Long>,
    ) : Rule {
        override val scope get() = "ALL"
        override val key get() = "stale"
        override val quietDays get() = 3L
    }

    data class Move(
        val assetId: Long,
        val symbol: String,
        val pct: Double,
    ) : Rule {
        override val scope get() = "asset:$assetId"
        override val key get() = "move:$assetId:${if (pct < 0) "down" else "up"}"
        override val quietDays get() = 1L
    }

    data class Pending(
        val entryIds: List<Long>,
    ) : Rule {
        override val scope get() = "ALL"
        override val key get() = "pending:" + entryIds.sorted().joinToString(".")
        override val quietDays get() = 30L
    }
}

object InvestRules {
    const val DEVIATION_POINTS = 5.0
    const val MATURITY_DAYS = 3L
    const val MOVE_PCT = 5.0

    /** [dailyMoves]: per asset, today's last price against the last one before today, in percent. */
    fun evaluate(
        view: PortfolioView,
        dailyMoves: Map<Long, Double>,
        today: LocalDate,
    ): List<Rule> {
        val out = mutableListOf<Rule>()
        // A USD asset without the rate has no TRY value, so every share is off; stay quiet until it is priced.
        val unpriced = view.classes.any { c -> c.assets.any { it.deposit == null && it.valueTry == null } }
        for (c in view.classes) {
            val target = c.target ?: continue
            if (unpriced) continue
            if (abs(c.share - target) >= DEVIATION_POINTS) out += Rule.Deviation(c.cls, c.share, target)
        }
        val assets = view.classes.flatMap { it.assets }
        for (a in assets) {
            val d = a.deposit ?: continue
            if (!d.closed && ChronoUnit.DAYS.between(today, d.end) <= MATURITY_DAYS) {
                out += Rule.Maturity(a.asset.id, d.bank, d.end, InvestMath.depositMaturity(d), due = !today.isBefore(d.end))
            }
        }
        val stale = assets.filter { it.deposit == null && it.stale }.map { it.asset.id }
        if (stale.isNotEmpty()) out += Rule.Stale(stale)
        for (a in assets) {
            val pct = dailyMoves[a.asset.id] ?: continue
            if (a.deposit == null && abs(pct) >= MOVE_PCT) out += Rule.Move(a.asset.id, a.asset.symbol, pct)
        }
        if (view.pendingEntries.isNotEmpty()) out += Rule.Pending(view.pendingEntries.map { it.id })
        return out
    }
}
