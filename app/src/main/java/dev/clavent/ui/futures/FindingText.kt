package dev.clavent.ui.futures

import android.content.Context
import dev.clavent.R
import dev.clavent.futures.Finding
import java.text.NumberFormat
import java.util.Locale

/** Gate finding codes and their screen sentences (`gate_<code>`). */
internal val GATE_CODES: Map<String, Int> =
    mapOf(
        "input_invalid" to R.string.gate_input_invalid,
        "level_invalid" to R.string.gate_level_invalid,
        "symbol_not_trading" to R.string.gate_symbol_not_trading,
        "price_tick" to R.string.gate_price_tick,
        "rule_invalid" to R.string.gate_rule_invalid,
        "equity_missing" to R.string.gate_equity_missing,
        "r5_pause" to R.string.gate_r5_pause,
        "r8a_full" to R.string.gate_r8a_full,
        "h1_open" to R.string.gate_h1_open,
        "h1_full" to R.string.gate_h1_full,
        "h1_symbol" to R.string.gate_h1_symbol,
        "h3_used" to R.string.gate_h3_used,
        "h4_open_risk" to R.string.gate_h4_open_risk,
        "r8c_loses" to R.string.gate_r8c_loses,
        "h11_same_bet" to R.string.gate_h11_same_bet,
        "h9_drawdown" to R.string.gate_h9_drawdown,
        "h10_forced" to R.string.gate_h10_forced,
        "h2_no_stop" to R.string.gate_h2_no_stop,
        "h4_triggered" to R.string.gate_h4_triggered,
        "h4_no_day_start" to R.string.gate_h4_no_day_start,
        "h4_loss" to R.string.gate_h4_loss,
        "h6_attempted" to R.string.gate_h6_attempted,
        "r1_btc_missing" to R.string.gate_r1_btc_missing,
        "r1_btc_low" to R.string.gate_r1_btc_low,
        "r1_trend_missing" to R.string.gate_r1_trend_missing,
        "r1_trend_conflict" to R.string.gate_r1_trend_conflict,
        "r2_missing" to R.string.gate_r2_missing,
        "r2_invalid" to R.string.gate_r2_invalid,
        "r2_inside" to R.string.gate_r2_inside,
        "r7a_missing" to R.string.gate_r7a_missing,
        "r7a_inside" to R.string.gate_r7a_inside,
        "r7b_missing" to R.string.gate_r7b_missing,
        "r7b_low" to R.string.gate_r7b_low,
        "r4_invalid" to R.string.gate_r4_invalid,
        "r4_far" to R.string.gate_r4_far,
        "r8b_low" to R.string.gate_r8b_low,
        "r6_high" to R.string.gate_r6_high,
        "h3_high" to R.string.gate_h3_high,
        "h5_low" to R.string.gate_h5_low,
        "account_set_failed" to R.string.gate_account_set_failed,
        "account_leverage" to R.string.gate_account_leverage,
        "account_margin" to R.string.gate_account_margin,
        "account_hedge" to R.string.gate_account_hedge,
        "key_unvalidated" to R.string.gate_key_unvalidated,
        "price_passed" to R.string.gate_price_passed,
    )

/** The sentence and its arguments for [finding], or null when it has no known code (show its text instead). */
internal fun findingParts(finding: Finding): Pair<Int, List<String>>? = finding.code?.let { GATE_CODES[it] }?.let { it to finding.args }

private val DECIMAL = Regex("""-?\d+\.\d+""")

/** "1.40" with the locale's decimal separator; anything that is not a plain decimal is returned as is. */
internal fun localizeNumber(
    arg: String,
    locale: Locale,
): String {
    if (!DECIMAL.matches(arg)) return arg
    val decimals = arg.substringAfter('.').length
    return NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
        isGroupingUsed = false
    }.format(arg.toDouble())
}

/** A gate finding as the user reads it: a plain sentence in the app's language, or the stored text for old records. */
fun findingText(
    context: Context,
    finding: Finding,
): String {
    val (res, args) = findingParts(finding) ?: return finding.text
    if (args.isEmpty()) return context.getString(res)
    val locale = context.resources.configuration.locales[0]
    return context.getString(res, *args.map { localizeNumber(it, locale) }.toTypedArray())
}
