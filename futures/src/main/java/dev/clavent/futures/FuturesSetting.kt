package dev.clavent.futures

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.util.Locale

/**
 * Hard caps that already existed in code before agent-managed rules (ADR-0075): the leverage bounds in
 * `FuturesSettings.setLeverage` and `OrderGate`, and the 0..100 percent bounds in `OrderGate`'s threshold
 * validation. They are named once here so the agent, the settings screen and the gate all
 * enforce and show the same numbers; nobody may exceed them, the agent included (ADR-0079).
 *
 * The START values are where the four loss limits begin (ADR-0103). From there the agent moves them both ways, like any
 * other setting, and so does the user.
 */
object FuturesCaps {
    const val START_DAILY_LOSS_PCT = 5.0
    const val START_DRAWDOWN_PCT = 15.0
    const val START_RISK_PCT = 2.0
    const val START_LEVERAGE_CEILING = 10

    const val MAX_LEVERAGE = 125

    /** Trades that move together may lose at most this many times one trade's risk. */
    const val SAME_BET_TRADES = 2.0

    /** The exchange closes by force at the liquidation price: it must lie this much of the stop's distance beyond the stop. */
    const val LIQUIDATION_MARGIN = 0.5

    /** Taken as the maintenance margin; the real one is smaller for the coins the app trades. */
    const val MAINTENANCE_RATE = 0.025
    const val MAX_R2_BUFFER_PCT = 100.0
    const val MAX_H3_MARGIN_PCT = 100.0
    const val MAX_H4_DAILY_LOSS_PCT = 100.0
    const val MAX_DRAWDOWN_PCT = 100.0
    const val MAX_OPEN_POSITIONS = 10
}

/**
 * One futures setting the agent manages (ADR-0079). [ruleKey] is set for the R thresholds an experiment
 * may vary; the rest are RuleSet fields or plain settings. Values travel as canonical strings: numbers without
 * trailing zeros ("2.5", "10"), margin mode as "cross"/"isolated".
 */
@Serializable
enum class FuturesSetting(
    val ruleKey: RuleKey? = null,
) {
    R1(RuleKey.R1),
    R2(RuleKey.R2),
    R4(RuleKey.R4),
    R6(RuleKey.R6),
    R7A(RuleKey.R7A),
    R7B(RuleKey.R7B),
    R8B(RuleKey.R8B),
    R9_BREAKEVEN_ROI(RuleKey.R9_BREAKEVEN_ROI),
    R9_BREAKEVEN_PRICE_PCT(RuleKey.R9_BREAKEVEN_PRICE_PCT),
    R9_PARTIAL_ROI(RuleKey.R9_PARTIAL_ROI),
    LEVERAGE,
    MARGIN_MODE,
    DAILY_TRADE_LIMIT,
    LOSS_COUNT,
    LOSS_PAUSE_HOURS,
    SCAN_INTERVAL_MIN,
    PAPER_START,
    PAPER_ANALYSIS_LIMIT,
    OPEN_POSITION_LIMIT,

    /** What a day may lose, in percent of its start. */
    DAILY_LOSS,

    /** How far the account may fall from its highest point. */
    DRAWDOWN,

    /** No order is opened with more leverage than this, whatever [LEVERAGE] says. */
    LEVERAGE_CEILING,
    ;

    enum class Kind { DECIMAL, INT, TEXT }

    val kind: Kind
        get() =
            when (this) {
                MARGIN_MODE -> Kind.TEXT
                LEVERAGE, DAILY_TRADE_LIMIT, LOSS_COUNT, LOSS_PAUSE_HOURS,
                SCAN_INTERVAL_MIN, PAPER_START, PAPER_ANALYSIS_LIMIT, OPEN_POSITION_LIMIT, LEVERAGE_CEILING,
                -> Kind.INT
                else -> Kind.DECIMAL
            }

    /** The `RuleChange.key` existing settings code writes for this setting. */
    fun historyKey(): String =
        when (this) {
            LEVERAGE -> "leverage"
            MARGIN_MODE -> "marginMode"
            DAILY_TRADE_LIMIT -> "R8a_tradesPerDay"
            LOSS_COUNT -> "R5_losses"
            LOSS_PAUSE_HOURS -> "R5_pauseHours"
            SCAN_INTERVAL_MIN -> "scanIntervalMin"
            PAPER_START -> "paperStart"
            PAPER_ANALYSIS_LIMIT -> "paperAnalysisLimit"
            OPEN_POSITION_LIMIT -> "H1_openPositions"
            DAILY_LOSS -> "H4_dailyLossPct"
            DRAWDOWN -> "H9_drawdownPct"
            LEVERAGE_CEILING -> "leverageCeiling"
            else -> ruleKey!!.id
        }

    fun currentValue(
        rules: RuleSet,
        scanIntervalMin: Int,
        paperStart: Int,
        paperAnalysisLimit: Int,
    ): String =
        when (this) {
            LEVERAGE -> rules.leverage.toString()
            MARGIN_MODE -> rules.marginMode
            DAILY_TRADE_LIMIT -> rules.r8aTradesPerDay.toString()
            LOSS_COUNT -> rules.r5Losses.toString()
            LOSS_PAUSE_HOURS -> rules.r5PauseHours.toString()
            SCAN_INTERVAL_MIN -> scanIntervalMin.toString()
            PAPER_START -> paperStart.toString()
            PAPER_ANALYSIS_LIMIT -> paperAnalysisLimit.toString()
            OPEN_POSITION_LIMIT -> rules.h1OpenPositions.toString()
            DAILY_LOSS -> canonicalNumber(rules.h4DailyLossPct)
            DRAWDOWN -> canonicalNumber(rules.h9DrawdownPct)
            LEVERAGE_CEILING -> rules.leverageCeiling.toString()
            else -> canonicalNumber(rules.value(ruleKey!!))
        }

    /**
     * Validates [raw] against the bounds the gate and the existing setters already enforce and returns the
     * canonical form. Failures name the bound so the agent gets a clear refusal instead of a silent clamp.
     */
    fun validate(raw: String): Result<String> =
        when (kind) {
            Kind.TEXT -> validateMarginMode(raw)
            Kind.INT -> validateInt(raw)
            Kind.DECIMAL -> validateDecimal(raw)
        }

    private fun validateMarginMode(raw: String): Result<String> {
        val value = raw.trim().lowercase(Locale.ROOT)
        return if (value == "cross" || value == "isolated") {
            Result.success(value)
        } else {
            Result.failure(IllegalArgumentException("margin mode must be cross or isolated (hard cap)"))
        }
    }

    private fun validateInt(raw: String): Result<String> {
        val parsed = raw.trim().toDoubleOrNull()
        val whole =
            parsed?.takeIf {
                it.isFinite() && it % 1.0 == 0.0 &&
                    it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble()
            }
        val value = whole?.toInt()
        val failure =
            when {
                value == null -> IllegalArgumentException("$name must be a whole number")
                (this == LEVERAGE || this == LEVERAGE_CEILING) && value !in 1..FuturesCaps.MAX_LEVERAGE ->
                    IllegalArgumentException("leverage must be between 1 and ${FuturesCaps.MAX_LEVERAGE} (hard cap)")
                this == OPEN_POSITION_LIMIT && value !in 1..FuturesCaps.MAX_OPEN_POSITIONS ->
                    IllegalArgumentException("open positions must be between 1 and ${FuturesCaps.MAX_OPEN_POSITIONS} (hard cap)")
                value <= 0 -> IllegalArgumentException("$name must be positive")
                else -> null
            }
        return if (failure == null && value != null) Result.success(value.toString()) else Result.failure(failure!!)
    }

    private fun validateDecimal(raw: String): Result<String> {
        val value = raw.trim().toDoubleOrNull()
        if (value == null || !value.isFinite()) {
            return Result.failure(IllegalArgumentException("$name must be a finite number"))
        }
        return when (this) {
            R2 ->
                if (value in 0.0..FuturesCaps.MAX_R2_BUFFER_PCT) {
                    Result.success(canonicalNumber(value))
                } else {
                    Result.failure(IllegalArgumentException("R2 buffer must be between 0 and 100 (hard cap)"))
                }
            R1 -> Result.success(canonicalNumber(value))
            DAILY_LOSS, DRAWDOWN ->
                if (value > 0.0 && value <= if (this == DAILY_LOSS) FuturesCaps.MAX_H4_DAILY_LOSS_PCT else FuturesCaps.MAX_DRAWDOWN_PCT) {
                    Result.success(canonicalNumber(value))
                } else {
                    Result.failure(IllegalArgumentException("$name must be above 0 and at most 100 (hard cap)"))
                }
            else ->
                if (value >= 0.0) {
                    Result.success(canonicalNumber(value))
                } else {
                    Result.failure(IllegalArgumentException("$name must not be negative"))
                }
        }
    }

    companion object {
        /** Canonical number text: "2.50" becomes "2.5", 10.0 becomes "10". */
        fun canonicalNumber(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

        /** Agent-facing setting names, including the short forms from the gate copy ("R8a", "R5"). */
        fun fromName(raw: String): FuturesSetting? {
            val normalized = raw.trim().uppercase(Locale.ROOT)
            val byName = entries.firstOrNull { it.name == normalized }
            val byKey = runCatching { RuleKey.valueOf(normalized) }.getOrNull()?.let(::fromRuleKey)
            val byAlias =
                when (normalized) {
                    "R8A" -> DAILY_TRADE_LIMIT
                    "H1", "OPEN_POSITIONS", "MAX_OPEN_POSITIONS" -> OPEN_POSITION_LIMIT
                    "R5", "R5_LOSSES" -> LOSS_COUNT
                    "R5_PAUSE", "R5_PAUSE_HOURS" -> LOSS_PAUSE_HOURS
                    "SCAN_INTERVAL" -> SCAN_INTERVAL_MIN
                    "H4", "DAILY_LOSS_LIMIT", "DAILY_LOSS_PCT" -> DAILY_LOSS
                    "H9", "TOTAL_LOSS", "DRAWDOWN_LIMIT", "DRAWDOWN_PCT" -> DRAWDOWN
                    "MAX_LEVERAGE", "LEVERAGE_LIMIT" -> LEVERAGE_CEILING
                    "MARGIN" -> MARGIN_MODE
                    "VIRTUAL_PORTFOLIO_LIMIT", "PAPER_PORTFOLIO_LIMIT", "VIRTUAL_PORTFOLIO" -> PAPER_START
                    "VIRTUAL_ANALYSIS_LIMIT" -> PAPER_ANALYSIS_LIMIT
                    else -> null
                }
            return byName ?: byKey ?: byAlias
        }

        fun fromRuleKey(key: RuleKey): FuturesSetting = entries.first { it.ruleKey == key }

        /** The setting a past [RuleChange] belongs to, or null for learned-rule and ambiguous records. */
        fun fromHistory(
            key: String,
            ruleKey: String?,
        ): FuturesSetting? {
            val byRuleKey = ruleKey?.let { runCatching { RuleKey.valueOf(it) }.getOrNull() }?.let(::fromRuleKey)
            val byHistoryKey = entries.firstOrNull { it.historyKey() == key }
            val byId =
                when (key) {
                    "R1" -> R1
                    "R2" -> R2
                    "R4" -> R4
                    "R6" -> R6
                    "R7a" -> R7A
                    "R7b" -> R7B
                    "R8b" -> R8B
                    else -> null
                }
            return byRuleKey ?: byHistoryKey ?: byId
        }
    }
}
