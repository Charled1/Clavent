package dev.clavent.futures

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import kotlin.math.abs

@Serializable
data class AccountState(
    val equity: Double?,
    val dayStartEquity: Double?,
    val tradesToday: Int,
    val consecutiveLosses: Int,
    val pauseUntil: Long?,
    val openPositions: Int,
    val stoplessPositions: Int,
    val symbolsTradedToday: Set<String>,
    val dailyLossBlocked: Boolean = false,
    /** Symbols with an open position or a waiting entry. */
    val openSymbols: Set<String> = emptySet(),
    /** What the open positions and waiting entries would still lose from here if every stop were hit. */
    val openRisk: Double = 0.0,
    /** Margin the open positions and waiting entries hold. */
    val usedMargin: Double = 0.0,
    /** The account's highest point, with money moved in and out taken along; null before the first look. */
    val peakEquity: Double? = null,
    /** What each open and waiting trade still loses at its stop; [openRisk] is their sum. */
    val openBets: List<OpenBet> = emptyList(),
) {
    /** How far the account stands below its highest point, in percent of it; null while either is unknown. */
    val fallenPct: Double?
        get() {
            val now = equity?.takeIf { it.isFinite() } ?: return null
            val top = peakEquity?.takeIf { it.isFinite() && it > 0.0 } ?: return null
            return ((top - now) / top * 100.0).coerceAtLeast(0.0)
        }
}

@Serializable
data class GateInput(
    val symbol: String,
    val side: Side,
    val entry: Double,
    val stop: Double,
    val tp: Double,
    val invalidation: Double?,
    val trend4h: Trend?,
    val atr1h: Double?,
    val atr3d: Double?,
    val wick: Double?,
    val btc24hPct: Double?,
    val qtyStep: Double,
    val tickSize: Double = 0.0,
    val minNotional: Double? = null,
    val trading: Boolean = true,
    /** How the trade will be run; what the gate asks for and shows is what this plan earns (ADR-0103). */
    val plan: PositionPlan? = null,
    /** What trades of this setup made so far; null while there are too few. */
    val expected: Expectation? = null,
    /** How the coin moves with the coins of the open trades ([SameBet.together]). */
    val together: Map<String, Double> = emptyMap(),
)

enum class GateMode { REAL, PAPER }

@Serializable
data class Finding(
    val rule: String,
    val text: String,
    /** Screen sentence key (`gate_<code>` in strings.xml); null for findings without one (learned rules, old records). */
    val code: String? = null,
    /** The numbers inside [text], in order, for the screen sentence. [text] itself is what the model reads. */
    val args: List<String> = emptyList(),
)

@Serializable
data class GateResult(
    val go: Boolean,
    val blocks: List<Finding>,
    val warnings: List<Finding>,
    val oks: List<Finding>,
    val sizing: Sizing?,
) {
    val countOnly: Boolean
        get() = blocks.isNotEmpty() && blocks.all { it.rule in COUNT_ONLY_RULES }
}

private val COUNT_ONLY_RULES = setOf("R5", "R8a", "H1", "H2", "H4", "H6", "H9")

/** The built-in R rules (R1 … R8b) that only warn in [GateMode.PAPER]. */
private val PAPER_SOFT_RULE = Regex("""R\d+[a-z]?""")
private const val EPSILON = 1e-9

private fun priceAligned(
    value: Double,
    tickSize: Double,
): Boolean {
    if (!value.isFinite() || !tickSize.isFinite() || tickSize <= 0.0) return false
    val valueDecimal = BigDecimal.valueOf(value)
    val tickDecimal = BigDecimal.valueOf(tickSize)
    val remainder = valueDecimal.remainder(tickDecimal).abs()
    return remainder <= BigDecimal("1e-8") || tickDecimal.subtract(remainder) <= BigDecimal("1e-8")
}

private fun fmt(value: Double): String = String.format(Locale.ROOT, "%.2f", value)

private const val PRICE_DIGITS = 4

/** A price or a distance between prices: a coin at 0.00712 needs its digits, two decimals would show 0.01. */
internal fun price(value: Double): String {
    if (!value.isFinite() || value == 0.0 || abs(value) >= 1.0) return fmt(value)
    return BigDecimal(value).round(MathContext(PRICE_DIGITS)).stripTrailingZeros().toPlainString()
}

/** Where the exchange would close a new position by force, before it is opened: a cautious estimate, not Binance's number. */
internal object Liquidation {
    /** The way from the entry, as a fraction of it. Isolated margin has only its own margin, cross margin the free account. */
    fun distance(
        notional: Double,
        free: Double,
        rules: RuleSet,
    ): Double {
        val held =
            if (rules.marginMode == "isolated") {
                1.0 / rules.leverage
            } else if (notional > 0.0) {
                free / notional
            } else {
                1.0
            }
        return (held - FuturesCaps.MAINTENANCE_RATE).coerceIn(0.0, 1.0)
    }
}

object OrderGate {
    /** What today may still lose once every open stop is hit (H4), or null when the day has no usable baseline. */
    internal fun dailyRoom(
        account: AccountState,
        rules: RuleSet,
    ): Double? {
        val start = account.dayStartEquity ?: return null
        val equity = account.equity ?: return null
        val room = start * rules.h4DailyLossPct / 100.0 - (start - equity).coerceAtLeast(0.0) - account.openRisk
        return room.takeIf { it.isFinite() }
    }

    /** Use the smaller of the remaining daily allowance and the loss-streak fraction. Never increase R6. */
    internal fun riskAdjusted(
        account: AccountState,
        rules: RuleSet,
    ): RuleSet {
        val start = account.dayStartEquity ?: return rules
        val equity = account.equity ?: return rules
        val allowance = start * rules.h4DailyLossPct / 100.0
        if (!allowance.isFinite() || allowance <= 0 || !equity.isFinite() || equity <= 0) return rules
        val remaining = (dailyRoom(account, rules) ?: return rules).coerceAtLeast(0.0)
        val factor = minOf(remaining / allowance, 1.0 / (1.0 + account.consecutiveLosses.coerceAtLeast(0)))
        val pct = minOf(rules.r6RiskPct * factor, remaining / equity * 100.0)
        val margin = (rules.h3MarginPct - account.usedMargin / equity * 100.0).coerceAtLeast(0.0)
        return rules.copy(r6RiskPct = pct, h3MarginPct = margin)
    }

    /** Pure port of gate.js plus the approved R2/H rules. The caller owns all day counters and account state. */
    fun check(
        input: GateInput,
        account: AccountState,
        rules: RuleSet,
        mode: GateMode = GateMode.REAL,
        now: Long = System.currentTimeMillis(),
        learned: List<Finding> = emptyList(),
    ): GateResult {
        if (rules.leverage <= FuturesCaps.MAX_LEVERAGE && rules.leverage > rules.leverageCeiling) return check(input, account, rules.inForce(), mode, now, learned)
        if (input.symbol.isBlank() ||
            !input.entry.isFinite() || input.entry <= 0.0 ||
            !input.stop.isFinite() || input.stop <= 0.0 ||
            !input.tp.isFinite() || input.tp <= 0.0 ||
            !input.qtyStep.isFinite() || input.qtyStep <= 0.0
        ) {
            return GateResult(
                false,
                listOf(Finding("INPUT", "symbol, entry, stop, TP and quantity step must be valid", "input_invalid", listOf())),
                emptyList(),
                emptyList(),
                null,
            )
        }

        val levelsValid =
            if (input.side == Side.SHORT) {
                input.stop > input.entry && input.tp < input.entry
            } else {
                input.stop < input.entry && input.tp > input.entry
            }
        if (!levelsValid) {
            return GateResult(
                false,
                listOf(Finding("LEVEL", "stop/TP level order is invalid for ${input.side}", "level_invalid", listOf(input.side.name))),
                emptyList(),
                emptyList(),
                null,
            )
        }

        if (!input.trading) {
            return GateResult(
                false,
                listOf(
                    Finding(
                        "SYMBOL",
                        "symbol is not trading",
                        "symbol_not_trading",
                        listOf(),
                    ),
                ),
                emptyList(),
                emptyList(),
                null,
            )
        }
        if (input.tickSize > 0.0 && (!priceAligned(input.stop, input.tickSize) || !priceAligned(input.tp, input.tickSize))) {
            return GateResult(
                false,
                listOf(Finding("PRICE", "stop and TP must align with the exchange tick size", "price_tick", listOf())),
                emptyList(),
                emptyList(),
                null,
            )
        }

        val leverageInvalid = rules.leverage !in 1..FuturesCaps.MAX_LEVERAGE || rules.leverageCeiling !in 1..FuturesCaps.MAX_LEVERAGE
        val countsInvalid =
            rules.h1OpenPositions !in 1..FuturesCaps.MAX_OPEN_POSITIONS || rules.r8aTradesPerDay <= 0 || rules.r5Losses <= 0 || rules.r5PauseHours <= 0
        val marginInvalid = rules.marginMode != "cross" && rules.marginMode != "isolated"
        val r2Invalid =
            !rules.r2BufferPct.isFinite() || rules.r2BufferPct !in 0.0..FuturesCaps.MAX_R2_BUFFER_PCT

        fun nonNegativeInvalid(value: Double): Boolean = !value.isFinite() || value < 0.0
        val nonNegativeValues =
            listOf(
                rules.r4TpAtr3dMult,
                rules.r6RiskPct,
                rules.r7aWickMult,
                rules.r7bAtrMult,
                rules.r8bMinRr,
                rules.feeRoundTrip,
                rules.r9BreakevenRoi,
                rules.r9BreakevenPricePct,
                rules.r9PartialRoi,
            )
        val stopRulesInvalid = nonNegativeValues.any(::nonNegativeInvalid)
        val hardRulesInvalid =
            !rules.h3MarginPct.isFinite() || rules.h3MarginPct !in 0.0..FuturesCaps.MAX_H3_MARGIN_PCT ||
                !rules.h4DailyLossPct.isFinite() || rules.h4DailyLossPct !in 0.0..FuturesCaps.MAX_H4_DAILY_LOSS_PCT ||
                !rules.h9DrawdownPct.isFinite() || rules.h9DrawdownPct !in 0.0..FuturesCaps.MAX_DRAWDOWN_PCT ||
                !rules.h5MinNotional.isFinite() || rules.h5MinNotional < 0.0
        val thresholdsInvalid =
            leverageInvalid || countsInvalid || marginInvalid || !rules.r1BtcMinPct.isFinite() ||
                r2Invalid || stopRulesInvalid || hardRulesInvalid
        if (thresholdsInvalid) {
            return GateResult(
                false,
                listOf(Finding("RULE", "rule thresholds are invalid", "rule_invalid", listOf())),
                emptyList(),
                emptyList(),
                null,
            )
        }

        val blocks = mutableListOf<Finding>()
        val warnings = mutableListOf<Finding>()
        val oks = mutableListOf<Finding>()
        val equity = account.equity

        if (equity == null || !equity.isFinite() || equity <= 0.0) {
            blocks += Finding("ACCOUNT", "account equity is unavailable", "equity_missing", listOf())
        }

        if (mode == GateMode.REAL) {
            if (account.pauseUntil != null && now < account.pauseUntil) {
                blocks += Finding("R5", "${rules.r5PauseHours}-hour pause is active", "r5_pause", listOf(rules.r5PauseHours.toString()))
            }
            if (account.tradesToday >= rules.r8aTradesPerDay) {
                blocks +=
                    Finding(
                        "R8a",
                        "daily trade limit ${account.tradesToday}/${rules.r8aTradesPerDay} is full",
                        "r8a_full",
                        listOf(account.tradesToday.toString(), rules.r8aTradesPerDay.toString()),
                    )
            }
            if (account.openPositions >= rules.h1OpenPositions) {
                blocks +=
                    Finding(
                        "H1",
                        "open position limit ${account.openPositions}/${rules.h1OpenPositions} is full",
                        "h1_full",
                        listOf(account.openPositions.toString(), rules.h1OpenPositions.toString()),
                    )
            } else if (account.openSymbols.any { it.equals(input.symbol, ignoreCase = true) }) {
                // One-way mode nets the orders of a symbol: another entry would add to the open trade or eat it.
                blocks += Finding("H1", "${input.symbol} already has a position or a waiting entry", "h1_symbol", listOf(input.symbol))
            }
            if (equity != null && equity.isFinite() && equity > 0.0 && blocks.none { it.rule == "H1" }) {
                val marginCap = equity * rules.h3MarginPct / 100.0
                if (account.usedMargin > 0.0 && account.usedMargin + EPSILON >= marginCap) {
                    blocks +=
                        Finding(
                            "H3",
                            "open positions already use ${fmt(account.usedMargin)} of ${fmt(marginCap)} USDT margin",
                            "h3_used",
                            listOf(fmt(account.usedMargin), fmt(marginCap)),
                        )
                }
                val room = dailyRoom(account, rules)
                if (account.openRisk > 0.0 && room != null && room <= EPSILON && room + account.openRisk > EPSILON) {
                    val allowance = room + account.openRisk
                    blocks +=
                        Finding(
                            "H4",
                            "open stops already risk ${fmt(account.openRisk)} of the ${fmt(allowance)} USDT left today",
                            "h4_open_risk",
                            listOf(fmt(account.openRisk), fmt(allowance)),
                        )
                }
            }
            if (account.stoplessPositions > 0) {
                blocks += Finding("H2", "an exchange position has no stop", "h2_no_stop", listOf())
            }
            if (account.dailyLossBlocked) {
                blocks += Finding("H4", "daily loss limit was triggered earlier today", "h4_triggered", listOf())
            }
            account.fallenPct?.let { fallen ->
                if (fallen + EPSILON >= rules.h9DrawdownPct) {
                    blocks +=
                        Finding(
                            "H9",
                            "the account stands ${fmt(fallen)}% below its highest point; the limit is ${fmt(rules.h9DrawdownPct)}%",
                            "h9_drawdown",
                            listOf(fmt(fallen), fmt(rules.h9DrawdownPct)),
                        )
                } else {
                    oks += Finding("H9", "${fmt(fallen)}% below the highest point is within ${fmt(rules.h9DrawdownPct)}%")
                }
            }
            val dayStart = account.dayStartEquity
            if (dayStart == null || !dayStart.isFinite() || dayStart <= 0.0) {
                blocks += Finding("H4", "day-start equity is unavailable", "h4_no_day_start", listOf())
            } else if (equity != null && equity.isFinite()) {
                val lossPct = (dayStart - equity) / dayStart * 100.0
                if (lossPct + EPSILON >= rules.h4DailyLossPct) {
                    blocks +=
                        Finding(
                            "H4",
                            "daily loss ${fmt(lossPct)}% reached ${fmt(rules.h4DailyLossPct)}%",
                            "h4_loss",
                            listOf(fmt(lossPct), fmt(rules.h4DailyLossPct)),
                        )
                } else {
                    oks += Finding("H4", "daily loss ${fmt(lossPct)}% is below ${fmt(rules.h4DailyLossPct)}%")
                }
            }
            if (account.symbolsTradedToday.any { it.equals(input.symbol, ignoreCase = true) }) {
                blocks += Finding("H6", "${input.symbol} was already attempted today", "h6_attempted", listOf(input.symbol))
            }
        }

        val btc = input.btc24hPct
        if (btc == null || !btc.isFinite()) {
            blocks += Finding("R1", "BTC 24h data is unavailable", "r1_btc_missing", listOf())
        } else if (input.side == Side.LONG && btc + EPSILON < rules.r1BtcMinPct) {
            blocks +=
                Finding(
                    "R1",
                    "BTC 24h ${fmt(btc)}% is below ${fmt(rules.r1BtcMinPct)}%; LONG blocked",
                    "r1_btc_low",
                    listOf(fmt(btc), fmt(rules.r1BtcMinPct)),
                )
        } else {
            oks += Finding("R1", "BTC 24h ${fmt(btc)}% does not block ${input.side}")
        }

        val wantedTrend = if (input.side == Side.SHORT) Trend.DOWN else Trend.UP
        if (input.trend4h == null) {
            blocks += Finding("R1", "4h trend is unavailable", "r1_trend_missing", listOf())
        } else if (input.trend4h != wantedTrend) {
            blocks +=
                Finding(
                    "R1",
                    "4h trend ${input.trend4h} conflicts with ${input.side}",
                    "r1_trend_conflict",
                    listOf(input.trend4h.name, input.side.name),
                )
        } else {
            oks += Finding("R1", "4h trend ${input.trend4h} agrees with ${input.side}")
        }

        val invalidation = input.invalidation
        if (invalidation == null) {
            warnings += Finding("R2", "invalidation is missing; structural buffer could not be checked", "r2_missing", listOf())
        } else if (!invalidation.isFinite() || invalidation <= 0.0) {
            blocks += Finding("R2", "invalidation level is invalid", "r2_invalid", listOf())
        } else {
            val buffer = rules.r2BufferPct / 100.0
            val required = invalidation * if (input.side == Side.SHORT) 1.0 + buffer else 1.0 - buffer
            val valid = if (input.side == Side.SHORT) input.stop + EPSILON >= required else input.stop <= required + EPSILON
            if (valid) {
                oks += Finding("R2", "stop is beyond the invalidation buffer (minimum ${price(required)})")
            } else {
                blocks +=
                    Finding(
                        "R2",
                        "stop is inside the invalidation buffer; required ${price(required)}",
                        "r2_inside",
                        listOf(price(required)),
                    )
            }
        }

        val wick = input.wick
        if (wick == null || !wick.isFinite() || wick <= 0.0) {
            blocks += Finding("R7a", "12-hour extreme wick is unavailable", "r7a_missing", listOf())
        } else {
            val required = wick * if (input.side == Side.SHORT) 1.0 + rules.r7aWickMult else 1.0 - rules.r7aWickMult
            val valid = if (input.side == Side.SHORT) input.stop + EPSILON >= required else input.stop <= required + EPSILON
            if (valid) {
                oks += Finding("R7a", "stop is beyond wick ${price(wick)}")
            } else {
                blocks += Finding("R7a", "stop is inside the wick; minimum ${price(required)}", "r7a_inside", listOf(price(required)))
            }
        }

        val atr1h = input.atr1h
        val stopDistance = abs(input.stop - input.entry)
        if (atr1h == null || !atr1h.isFinite() || atr1h <= 0.0) {
            blocks += Finding("R7b", "1h ATR is unavailable", "r7b_missing", listOf())
        } else {
            val minimum = atr1h * rules.r7bAtrMult
            if (stopDistance + EPSILON >= minimum) {
                oks += Finding("R7b", "stop ${price(stopDistance)} is at least 1h ATR×${rules.r7bAtrMult} (${price(minimum)})")
            } else {
                blocks +=
                    Finding(
                        "R7b",
                        "stop ${price(stopDistance)} is below 1h ATR×${rules.r7bAtrMult} (${price(minimum)})",
                        "r7b_low",
                        listOf(price(stopDistance), rules.r7bAtrMult.toString(), price(minimum)),
                    )
            }
        }

        val atr3d = input.atr3d
        if (atr3d != null) {
            if (!atr3d.isFinite() || atr3d <= 0.0) {
                blocks += Finding("R4", "3-day ATR is invalid", "r4_invalid", listOf())
            } else {
                val tpDistance = abs(input.tp - input.entry)
                val maximum = atr3d * rules.r4TpAtr3dMult
                if (tpDistance <= maximum + EPSILON) {
                    oks += Finding("R4", "TP ${price(tpDistance)} is within 3-day ATR×${rules.r4TpAtr3dMult} (${price(maximum)})")
                } else {
                    blocks +=
                        Finding(
                            "R4",
                            "TP ${price(tpDistance)} exceeds 3-day ATR×${rules.r4TpAtr3dMult} (${price(maximum)})",
                            "r4_far",
                            listOf(price(tpDistance), rules.r4TpAtr3dMult.toString(), price(maximum)),
                        )
                }
            }
        }

        // Once H4 blocks trading, evaluate the setup at its base size for the paper journal.
        // Sizing it at zero would invent unrelated reward/risk and minimum-notional failures.
        val canSize = mode == GateMode.REAL && blocks.none { it.rule == "H4" || it.code == "h3_used" }
        val shared = if (mode == GateMode.REAL) SameBet.shared(input.symbol, input.side, account.openBets, input.together) else 0.0
        val betCap = (equity ?: 0.0) * rules.r6RiskPct / 100.0 * FuturesCaps.SAME_BET_TRADES
        val betRoom = betCap - shared
        if (shared > 0.0 && betRoom <= EPSILON) {
            blocks +=
                Finding(
                    "H11",
                    "open trades that move with ${input.symbol} already risk ${fmt(shared)} of the ${fmt(betCap)} USDT one bet may lose",
                    "h11_same_bet",
                    listOf(fmt(shared), fmt(betCap)),
                )
        }
        val adjusted = if (canSize) riskAdjusted(account, rules) else rules
        // The next trade of the same bet is made smaller, not the same size again.
        val effectiveRules =
            if (canSize && shared > 0.0 && betRoom > EPSILON && equity != null && equity > 0.0) {
                adjusted.copy(r6RiskPct = minOf(adjusted.r6RiskPct, betRoom / equity * 100.0))
            } else {
                adjusted
            }
        val sizing =
            if (equity != null && equity.isFinite() && equity > 0.0) {
                Sizing.compute(input.entry, input.stop, input.tp, equity, effectiveRules, input.qtyStep, input.plan)
            } else {
                null
            }
        if (sizing != null && equity != null) {
            val minRr = rules.r8bMinRr * if (input.plan == null) 1.0 else PositionPlan.USUAL_SHARE
            if (sizing.netRr + EPSILON >= minRr) {
                oks += Finding("R8b", "net R/R ${fmt(sizing.netRr)} is at least ${fmt(minRr)}")
            } else {
                blocks +=
                    Finding(
                        "R8b",
                        "net R/R ${fmt(sizing.netRr)} is below ${fmt(minRr)}",
                        "r8b_low",
                        listOf(fmt(sizing.netRr), fmt(minRr)),
                    )
            }
            input.expected?.let {
                val range = "${it.trades} trades of this setup made ${fmt(it.avgR)}R on average, truly between ${fmt(it.low)}R and ${fmt(it.high)}R"
                if (it.loses) {
                    blocks += Finding("R8c", range, "r8c_loses", listOf(it.trades.toString(), fmt(it.low), fmt(it.high)))
                } else {
                    oks += Finding("R8c", range)
                }
            }

            val budget = equity * effectiveRules.r6RiskPct / 100.0
            if (sizing.risk <= budget * 1.001 + EPSILON) {
                oks += Finding("R6", "risk ${fmt(sizing.risk)} is within ${fmt(budget)} USDT")
            } else {
                blocks +=
                    Finding(
                        "R6",
                        "risk ${fmt(sizing.risk)} exceeds ${fmt(budget)} USDT",
                        "r6_high",
                        listOf(fmt(sizing.risk), fmt(budget)),
                    )
            }

            val marginCap = equity * effectiveRules.h3MarginPct / 100.0
            if (sizing.margin <= marginCap + EPSILON) {
                oks += Finding("H3", "margin ${fmt(sizing.margin)} is within ${fmt(marginCap)} USDT")
            } else {
                blocks +=
                    Finding(
                        "H3",
                        "margin ${fmt(sizing.margin)} exceeds ${fmt(marginCap)} USDT",
                        "h3_high",
                        listOf(fmt(sizing.margin), fmt(marginCap)),
                    )
            }

            val stopPct = stopDistance / input.entry * 100.0
            val forcedPct = Liquidation.distance(sizing.notional, equity - account.openRisk, rules) * 100.0
            if (sizing.notional <= 0.0 || stopPct * (1.0 + FuturesCaps.LIQUIDATION_MARGIN) <= forcedPct + EPSILON) {
                oks += Finding("H10", "the exchange would close by force only ${fmt(forcedPct)}% away; the stop is ${fmt(stopPct)}% away")
            } else {
                blocks +=
                    Finding(
                        "H10",
                        "the exchange could close by force ${fmt(forcedPct)}% away, too near the stop at ${fmt(stopPct)}%; lower the leverage or tighten the setup",
                        "h10_forced",
                        listOf(fmt(forcedPct), fmt(stopPct)),
                    )
            }

            val minimumNotional = maxOf(rules.h5MinNotional, input.minNotional ?: 0.0)
            if (sizing.notional + EPSILON >= minimumNotional) {
                oks += Finding("H5", "notional ${fmt(sizing.notional)} meets ${fmt(minimumNotional)} USDT")
            } else {
                blocks +=
                    Finding(
                        "H5",
                        "notional ${fmt(sizing.notional)} is below ${fmt(minimumNotional)} USDT",
                        "h5_low",
                        listOf(fmt(sizing.notional), fmt(minimumNotional)),
                    )
            }
        }

        if (mode == GateMode.PAPER) {
            // User decision 2026-12-05 (Orion report C1): on the virtual layer the built-in R rules warn instead of
            // blocking; no money is at stake. Input, level, account and H checks and learned rules still block.
            val soft = blocks.filter { PAPER_SOFT_RULE.matches(it.rule) }
            blocks -= soft.toSet()
            warnings += soft.map { it.copy(text = "paper, not blocking: ${it.text}") }
        }
        blocks += learned
        return GateResult(blocks.isEmpty(), blocks.toList(), warnings.toList(), oks.toList(), sizing)
    }
}
