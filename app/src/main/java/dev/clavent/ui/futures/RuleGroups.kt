package dev.clavent.ui.futures

import android.content.Context
import dev.clavent.R
import dev.clavent.futures.RuleKey

/** The four questions the Futures rules answer, in the order they are shown. */
enum class RuleGroup { ENTRY, STOP_TARGET, RISK, LIMITS }

/** One row in a rule group: a numeric threshold, or one of the other risk settings. */
sealed interface RuleRow {
    data class Threshold(
        val key: RuleKey,
    ) : RuleRow

    data object Leverage : RuleRow

    data object MarginMode : RuleRow

    data object DailyLimit : RuleRow

    data object OpenPositions : RuleRow

    data object LossPause : RuleRow
}

val RULE_GROUPS: List<Pair<RuleGroup, List<RuleRow>>> =
    listOf(
        RuleGroup.ENTRY to listOf(RuleRow.Threshold(RuleKey.R1), RuleRow.Threshold(RuleKey.R8B)),
        RuleGroup.STOP_TARGET to
            listOf(
                RuleRow.Threshold(RuleKey.R2),
                RuleRow.Threshold(RuleKey.R7A),
                RuleRow.Threshold(RuleKey.R7B),
                RuleRow.Threshold(RuleKey.R4),
                RuleRow.Threshold(RuleKey.R9_BREAKEVEN_ROI),
                RuleRow.Threshold(RuleKey.R9_BREAKEVEN_PRICE_PCT),
                RuleRow.Threshold(RuleKey.R9_PARTIAL_ROI),
            ),
        RuleGroup.RISK to listOf(RuleRow.Threshold(RuleKey.R6), RuleRow.Leverage, RuleRow.MarginMode),
        RuleGroup.LIMITS to listOf(RuleRow.OpenPositions, RuleRow.DailyLimit, RuleRow.LossPause),
    )

private val RULE_NAMES: Map<String, Int> =
    mapOf(
        "R1" to R.string.rule_name_r1,
        "R2" to R.string.rule_name_r2,
        "R4" to R.string.rule_name_r4,
        "R5" to R.string.rule_name_r5,
        "R6" to R.string.rule_name_r6,
        "R7a" to R.string.rule_name_r7a,
        "R7b" to R.string.rule_name_r7b,
        "R8a" to R.string.rule_name_r8a,
        "R8b" to R.string.rule_name_r8b,
        "R9" to R.string.rule_name_r9,
        "H1" to R.string.rule_name_h1,
        "H2" to R.string.rule_name_h2,
        "H3" to R.string.rule_name_h3,
        "H4" to R.string.rule_name_h4,
        "H5" to R.string.rule_name_h5,
        "H6" to R.string.rule_name_h6,
    )

/** Gate and scan rule ids that have a plain name. */
val RULE_IDS: Set<String> get() = RULE_NAMES.keys

fun ruleNameRes(id: String): Int? = RULE_NAMES[id]

/** "Daily trade limit" for R8a; learned rule ids and anything unknown stay as they are. */
fun ruleLabel(
    context: Context,
    id: String,
): String = ruleNameRes(id)?.let(context::getString) ?: id

internal fun groupTitleRes(group: RuleGroup): Int =
    when (group) {
        RuleGroup.ENTRY -> R.string.rule_group_entry
        RuleGroup.STOP_TARGET -> R.string.rule_group_stop_target
        RuleGroup.RISK -> R.string.rule_group_risk
        RuleGroup.LIMITS -> R.string.rule_group_limits
    }

internal fun ruleTitleRes(key: RuleKey): Int =
    when (key) {
        RuleKey.R1 -> R.string.rule_title_r1
        RuleKey.R2 -> R.string.rule_title_r2
        RuleKey.R4 -> R.string.rule_title_r4
        RuleKey.R6 -> R.string.rule_title_r6
        RuleKey.R7A -> R.string.rule_title_r7a
        RuleKey.R7B -> R.string.rule_title_r7b
        RuleKey.R8B -> R.string.rule_title_r8b
        RuleKey.R9_BREAKEVEN_ROI -> R.string.rule_title_r9_breakeven_roi
        RuleKey.R9_BREAKEVEN_PRICE_PCT -> R.string.rule_title_r9_breakeven_price_pct
        RuleKey.R9_PARTIAL_ROI -> R.string.rule_title_r9_partial_roi
    }

internal fun ruleDescRes(key: RuleKey): Int =
    when (key) {
        RuleKey.R1 -> R.string.rule_desc_r1
        RuleKey.R2 -> R.string.rule_desc_r2
        RuleKey.R4 -> R.string.rule_desc_r4
        RuleKey.R6 -> R.string.rule_desc_r6
        RuleKey.R7A -> R.string.rule_desc_r7a
        RuleKey.R7B -> R.string.rule_desc_r7b
        RuleKey.R8B -> R.string.rule_desc_r8b
        RuleKey.R9_BREAKEVEN_ROI -> R.string.rule_desc_r9_breakeven_roi
        RuleKey.R9_BREAKEVEN_PRICE_PCT -> R.string.rule_desc_r9_breakeven_price_pct
        RuleKey.R9_PARTIAL_ROI -> R.string.rule_desc_r9_partial_roi
    }
