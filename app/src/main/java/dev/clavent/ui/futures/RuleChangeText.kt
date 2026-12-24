package dev.clavent.ui.futures

import android.content.Context
import androidx.annotation.StringRes
import dev.clavent.R
import dev.clavent.futures.AgentRules
import dev.clavent.futures.ChangeEvidence
import dev.clavent.futures.FuturesSetting
import dev.clavent.futures.LearnedAction
import dev.clavent.futures.Position
import dev.clavent.futures.RuleChange
import dev.clavent.futures.Summary
import java.util.Locale

/** One rule change as the screens and the notification tell it: what, why, who, and what came of it. */
internal data class RuleChangeView(
    val change: RuleChange,
    /** The trades that ran while the change was in force; null when there were none yet. */
    val effect: Summary?,
    val undoable: Boolean,
    val undone: Boolean,
)

/** The newest changes of this account, newest first. */
internal fun ruleChangeViews(
    agentRules: AgentRules,
    changes: List<RuleChange>,
    positions: List<Position>,
    contextId: String?,
    limit: Int,
): List<RuleChangeView> {
    val effects = AgentRules.effects(changes, positions, contextId)
    val undone = changes.mapNotNull { it.undoes }.toSet()
    return changes
        .filter { it.rule == null || it.rule?.contextId == contextId }
        .take(limit)
        .map { RuleChangeView(it, effects[it.id], agentRules.undoable(it, changes), it.id in undone) }
}

private fun Context.locale(): Locale = resources.configuration.locales[0]

/** What a past record did to a learned rule; records from before ADR-0079 only say so in their reason. */
internal fun learnedActionOf(change: RuleChange): LearnedAction? =
    change.learned
        ?: when {
            !change.key.startsWith("learnedRule:") -> null
            change.reason.startsWith("demote") -> LearnedAction.TO_WARN
            else -> LearnedAction.REMOVED
        }

@StringRes
private fun learnedTitleRes(
    action: LearnedAction,
    restored: Boolean,
): Int =
    when (action) {
        LearnedAction.ADDED -> if (restored) R.string.rule_learned_restored else R.string.rule_learned_added
        LearnedAction.TO_BLOCK -> R.string.rule_learned_block
        LearnedAction.TO_WARN -> R.string.rule_learned_warn
        LearnedAction.REMOVED -> R.string.rule_learned_removed
    }

/** "Kaldıraç", or "L3 artık engelliyor". */
internal fun ruleChangeName(
    context: Context,
    change: RuleChange,
): String {
    val action = learnedActionOf(change)
    if (action != null) {
        val id = change.rule?.id ?: change.ruleKey ?: change.key.removePrefix("learnedRule:")
        return context.getString(learnedTitleRes(action, restored = change.undoes != null), id)
    }
    val setting = FuturesSetting.fromHistory(change.key, change.ruleKey) ?: return change.key
    return context.getString(settingTitleRes(setting))
}

/** "5× → 10×"; null for a learned rule, whose title already says what happened. */
internal fun ruleChangeValues(
    context: Context,
    change: RuleChange,
): String? {
    if (learnedActionOf(change) != null) return null
    val setting = FuturesSetting.fromHistory(change.key, change.ruleKey)

    fun value(
        text: String?,
        number: Double?,
    ): String {
        val raw = text ?: number?.let(FuturesSetting.Companion::canonicalNumber) ?: return "—"
        return setting?.let { settingValueText(context, it, raw) } ?: raw
    }
    return value(change.oldText, change.old) + " → " + value(change.newText, change.new)
}

/** The value a change put in force, as the user reads it. */
internal fun ruleChangeNewValue(
    context: Context,
    change: RuleChange,
): String = ruleChangeValues(context, change)?.substringAfter(" → ").orEmpty()

/** Why it changed: the agent's own sentence, the rule's text, or the counted evidence in words. */
internal fun ruleChangeReason(
    context: Context,
    change: RuleChange,
): String? {
    if (change.undoes != null) return null
    val said = change.reason.takeIf { change.by == AgentRules.AGENT && it.isNotBlank() }
    val ruleText = change.rule?.text?.takeIf { it.isNotBlank() }
    return listOfNotNull(ruleText, said ?: change.evidence?.let { evidenceText(context, it) })
        .joinToString("\n")
        .ifBlank { null }
}

internal fun evidenceText(
    context: Context,
    evidence: ChangeEvidence,
): String? {
    val locale = context.locale()
    val avg = evidence.avgR
    val normal = evidence.normalAvgR
    val wrong = evidence.wrongBlocks
    val res = context.resources
    return when {
        wrong != null -> res.getQuantityString(R.plurals.rule_evidence_wrong_blocks, evidence.trades, evidence.trades, wrong)
        avg != null && normal != null ->
            res.getQuantityString(
                R.plurals.rule_evidence_experiment,
                evidence.trades,
                evidence.trades,
                fmtR(avg, locale),
                fmtR(normal, locale),
            )
        avg != null -> res.getQuantityString(R.plurals.rule_evidence_hits, evidence.trades, evidence.trades, fmtR(avg, locale))
        else -> null
    }
}

/** "Clavent · 19 Ara 12:04", or who undid or rejected it. */
internal fun ruleChangeWho(
    context: Context,
    change: RuleChange,
): String {
    val at = historyDateText(change.at, context.locale())
    val res =
        when {
            change.rejected -> R.string.rule_by_rejected
            change.undoes != null -> R.string.rule_by_undo
            else ->
                when (whoKindOf(change)) {
                    WhoKind.USER -> R.string.futures_rule_by_user
                    WhoKind.AGENT_APPROVED -> R.string.futures_rule_by_agent_approved
                    WhoKind.AGENT, WhoKind.DEFAULT -> R.string.rule_by_agent
                }
        }
    return context.getString(res, at)
}

internal fun ruleEffectText(
    context: Context,
    effect: Summary,
): String =
    context.resources.getQuantityString(R.plurals.rule_effect, effect.trades, effect.trades, fmtR(effect.avgR, context.locale()))
