package dev.clavent.invest

import java.math.BigDecimal
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What the model-free rule engine found (spec "Uyarılar ve asistan notları"). */
sealed interface Rule {
    val scope: String

    data class Deviation(
        val cls: AssetClass,
        val share: Double,
        val target: Int,
    ) : Rule {
        override val scope get() = cls.name
    }

    data class Maturity(
        val assetId: Long,
        val bank: String,
        val end: LocalDate,
        val maturityTry: BigDecimal,
    ) : Rule {
        override val scope get() = "asset:$assetId"
    }

    data class Stale(
        val assetIds: List<Long>,
    ) : Rule {
        override val scope get() = "ALL"
    }

    data class Move(
        val assetId: Long,
        val symbol: String,
        val pct: Double,
    ) : Rule {
        override val scope get() = "asset:$assetId"
    }

    data class Pending(
        val entryIds: List<Long>,
    ) : Rule {
        override val scope get() = "ALL"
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
                out += Rule.Maturity(a.asset.id, d.bank, d.end, InvestMath.depositMaturity(d))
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
