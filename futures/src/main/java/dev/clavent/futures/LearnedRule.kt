package dev.clavent.futures

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

@Serializable
sealed interface Cond {
    @SerialName("IndicatorAbove")
    @Serializable
    data class IndicatorAbove(
        val ind: Ind,
        val tf: Timeframe,
        val value: Double,
    ) : Cond

    @SerialName("IndicatorBelow")
    @Serializable
    data class IndicatorBelow(
        val ind: Ind,
        val tf: Timeframe,
        val value: Double,
    ) : Cond

    @SerialName("HourRange")
    @Serializable
    data class HourRange(
        val fromHour: Int,
        val toHour: Int,
    ) : Cond

    @SerialName("SymbolIn")
    @Serializable
    data class SymbolIn(
        val symbols: Set<String>,
    ) : Cond

    @SerialName("SetupIn")
    @Serializable
    data class SetupIn(
        val setups: Set<String>,
    ) : Cond

    @SerialName("SideIs")
    @Serializable
    data class SideIs(
        val side: Side,
    ) : Cond

    @SerialName("All")
    @Serializable
    data class All(
        val conds: List<Cond>,
    ) : Cond
}

enum class Ind { RSI, MACD_HIST, ATR_PCT, PRICE_VS_EMA20_PCT }

enum class RuleMode { WARN, BLOCK }

@Serializable
data class LearnedRule(
    val id: String,
    val text: String,
    val cond: Cond,
    val mode: RuleMode,
    val sourceTradeId: String?,
    val createdAt: Long,
    val contextId: String? = null,
)

data class ProposalContext(
    val symbol: String,
    val side: Side,
    val setup: String,
    val atMs: Long,
    val indicators: Map<Pair<Ind, Timeframe>, Double>,
)

private enum class Match { YES, NO, UNKNOWN }

object LearnedRules {
    private val json =
        Json {
            ignoreUnknownKeys = false
            classDiscriminator = "type"
        }

    /** Parse only the fixed restriction language. Unknown fields, types and malformed structures are rejected. */
    fun validate(json: String): Result<Cond> =
        runCatching {
            val cond = this.json.decodeFromString<Cond>(json)
            check(cond.isValid()) { "invalid learned-rule condition" }
            cond
        }

    /** Learned rules can only add restrictions; they never receive or mutate an OrderGate result. */
    fun evaluate(
        rules: List<LearnedRule>,
        ctx: ProposalContext,
    ): Pair<List<Finding>, List<Finding>> {
        val blocks = mutableListOf<Finding>()
        val warnings = mutableListOf<Finding>()
        for (rule in rules) {
            when (rule.cond.match(ctx)) {
                Match.YES -> {
                    val finding = Finding(rule.id, rule.text)
                    if (rule.mode == RuleMode.BLOCK) blocks += finding else warnings += finding
                }
                Match.UNKNOWN -> warnings += Finding(rule.id, "${rule.id} değerlendirilemedi: gerekli gösterge verisi yok")
                Match.NO -> Unit
            }
        }
        return blocks to warnings
    }

    private fun Cond.isValid(): Boolean =
        when (this) {
            is Cond.IndicatorAbove -> value.isFinite()
            is Cond.IndicatorBelow -> value.isFinite()
            is Cond.HourRange -> fromHour in 0..23 && toHour in 0..23
            is Cond.SymbolIn -> symbols.isNotEmpty() && symbols.all { it.isNotBlank() }
            is Cond.SetupIn -> setups.isNotEmpty() && setups.all { it.isNotBlank() }
            is Cond.SideIs -> true
            is Cond.All -> conds.size in 1..4 && conds.none { it is Cond.All } && conds.all { it.isValid() }
        }

    private fun Cond.match(ctx: ProposalContext): Match =
        when (this) {
            is Cond.IndicatorAbove -> indicator(ctx)?.let { if (it > value) Match.YES else Match.NO } ?: Match.UNKNOWN
            is Cond.IndicatorBelow -> indicator(ctx)?.let { if (it < value) Match.YES else Match.NO } ?: Match.UNKNOWN
            is Cond.HourRange -> {
                val hour = Instant.ofEpochMilli(ctx.atMs).atZone(TradingDay.ZONE).hour
                val inRange = if (fromHour <= toHour) hour in fromHour..toHour else hour >= fromHour || hour <= toHour
                if (inRange) Match.YES else Match.NO
            }
            is Cond.SymbolIn -> if (symbols.any { it.equals(ctx.symbol, ignoreCase = true) }) Match.YES else Match.NO
            is Cond.SetupIn -> if (setups.any { it.equals(ctx.setup, ignoreCase = true) }) Match.YES else Match.NO
            is Cond.SideIs -> if (side == ctx.side) Match.YES else Match.NO
            is Cond.All -> {
                val matches = conds.map { it.match(ctx) }
                when {
                    matches.any { it == Match.NO } -> Match.NO
                    matches.any { it == Match.UNKNOWN } -> Match.UNKNOWN
                    matches.isNotEmpty() && matches.all { it == Match.YES } -> Match.YES
                    else -> Match.NO
                }
            }
        }

    private fun Cond.IndicatorAbove.indicator(ctx: ProposalContext): Double? = ctx.indicators[ind to tf]?.takeIf { it.isFinite() }

    private fun Cond.IndicatorBelow.indicator(ctx: ProposalContext): Double? = ctx.indicators[ind to tf]?.takeIf { it.isFinite() }
}
