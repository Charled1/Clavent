package dev.clavent.ui.futures

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.futures.ActionBinding
import dev.clavent.futures.Card
import dev.clavent.futures.ExecResult
import dev.clavent.futures.JournalEvent
import dev.clavent.futures.JournalLine
import dev.clavent.futures.Kind
import dev.clavent.futures.LearnedAction
import dev.clavent.futures.LearnedRule
import dev.clavent.futures.Position
import dev.clavent.futures.PositionActionKind
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.RuleChange
import dev.clavent.futures.RuleMode
import dev.clavent.futures.Side
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the buttons of the Vadeli pages run: each asks for the phone's own lock where money or a rule is at stake. */

internal suspend fun acceptCard(
    app: ClaventApp,
    activity: ComponentActivity?,
    card: Card,
    context: Context,
    useTestnet: Boolean,
): ExecResult? {
    if (card is Card.Threshold) {
        val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
        applyThresholdCard(card, app.futuresSettings, app.futures.store, activeContext, activity, context)
        return null
    }
    if (card is Card.Demote) {
        applyDemoteCard(app, activity, card, context)
        return null
    }
    if (card is Card.SettingChange) {
        val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
        applySettingCard(card, app.futuresSettings, app.futures.store, activeContext, activity)
        return null
    }
    if (card is Card.PositionAction) return executePositionAction(app, activity, card, context, useTestnet)
    if (card is Card.StopAdvice) {
        val current =
            withContext(Dispatchers.IO) {
                app.futures.store.openCards().firstOrNull { it.id == card.id } as? Card.StopAdvice
            } ?: return ExecResult.Failed("stop advice is no longer available")
        val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
        if (current.contextId != activeContext) return ExecResult.Failed("stop advice belongs to a different account context")
        val position =
            withContext(Dispatchers.IO) {
                app.futures.store.positions(Kind.REAL, true).firstOrNull { it.id == current.positionId }
            } ?: return ExecResult.Failed("position is no longer open")
        val tap =
            activity?.let {
                ConfirmGate.tap(
                    it,
                    current.id,
                    stopAdviceSummary(context, current, position, useTestnet),
                    stopAdviceActionKey(current),
                )
            } ?: return null
        val claimed =
            withContext(Dispatchers.IO) { app.futures.store.takeCard(current.id) as? Card.StopAdvice }
                ?: return ExecResult.Failed("stop advice was already consumed")
        if (claimed != current) return ExecResult.Failed("stop advice changed before execution")
        return withContext(Dispatchers.IO) {
            val newStop = claimed.newStop
            val partialFraction = claimed.partialFraction
            val result =
                if (newStop != null) {
                    app.futures.executor.tightenStop(tap, claimed.positionId, newStop, claimed.id)
                } else if (partialFraction != null) {
                    app.futures.executor.partialClose(tap, claimed.positionId, partialFraction, claimed.id)
                } else {
                    ExecResult.Failed("stop advice has no action")
                }
            if (result is ExecResult.Blocked) app.futures.store.saveCard(claimed)
            result
        }
    }
    val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
    if (card.contextId != activeContext) return ExecResult.Failed("card belongs to a different account context")
    val claimed =
        withContext(Dispatchers.IO) { app.futures.store.takeCard(card.id) }
            ?: return null
    if (claimed.contextId != activeContext) return ExecResult.Failed("card changed account context")
    withContext(Dispatchers.IO) {
        when (claimed) {
            is Card.NewRule -> Unit
            is Card.Promote -> {
                app.futures.store.rules().firstOrNull { it.id == claimed.ruleId }?.let {
                    app.futures.store.saveRule(it.copy(mode = RuleMode.BLOCK))
                }
            }
            is Card.Demote -> Unit // handled by applyDemoteCard above
            is Card.Threshold -> Unit // handled by applyThresholdCard above
            is Card.SettingChange -> Unit // handled by applySettingCard above
            is Card.StopAdvice -> Unit
            is Card.PositionAction -> Unit // handled by executePositionAction above
        }
    }
    return null
}

/** Says no to a card of the agent; a refused rule card is not brought up again. */
internal suspend fun rejectCard(
    app: ClaventApp,
    card: Card,
) = withContext(Dispatchers.IO) {
    val contextId = app.futures.client.contextId()
    if (card.contextId != contextId) return@withContext
    if (card is Card.SettingChange) {
        rejectSettingCard(card, app.futuresSettings, app.futures.store, contextId)
        return@withContext
    }
    app.futures.store.resolveCard(card.id, false)
    rejectionMarker(card, contextId)?.let {
        app.futures.store.appendJournal(
            JournalLine("rejected-${card.id}", app.futures.clock(), JournalEvent.SYSTEM, Kind.REAL, it, contextId = contextId),
        )
    }
}

/** ADR-0043: the agent's close / take-profit / cancel card, run only after the user's confirmation on this screen. */
private suspend fun executePositionAction(
    app: ClaventApp,
    activity: ComponentActivity?,
    card: Card.PositionAction,
    context: Context,
    useTestnet: Boolean,
): ExecResult? {
    val current =
        withContext(Dispatchers.IO) { app.futures.store.openCards().firstOrNull { it.id == card.id } as? Card.PositionAction }
            ?: return ExecResult.Failed("card is no longer available")
    val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
    if (current.contextId != activeContext) return ExecResult.Failed("card belongs to a different account context")
    if (current.action == PositionActionKind.CANCEL_ENTRY) {
        val proposalId = current.proposalId ?: return ExecResult.Failed("card has no entry")
        val symbol =
            withContext(Dispatchers.IO) {
                app.futures.store.proposal(proposalId)?.symbol
            } ?: return ExecResult.Failed("entry is no longer waiting")
        val confirmed =
            activity?.let {
                ConfirmGate.confirm(
                    it,
                    context.getString(R.string.futures_confirm_cancel_entry_title),
                    context.getString(R.string.futures_confirm_cancel_entry_detail, symbol),
                )
            } == true
        if (!confirmed) return null
        withContext(Dispatchers.IO) { app.futures.store.takeCard(current.id) } ?: return ExecResult.Failed("card was already used")
        return withContext(Dispatchers.IO) { app.futures.executor.cancelPending(proposalId) }
    }
    val positionId = current.positionId ?: return ExecResult.Failed("card has no position")
    val position =
        withContext(Dispatchers.IO) { app.futures.store.positions(Kind.REAL, true).firstOrNull { it.id == positionId } }
            ?: return ExecResult.Failed("position is no longer open")
    val side = context.getString(if (position.side == Side.LONG) R.string.futures_long else R.string.futures_short)
    val price = current.price
    val (summary, key) =
        if (current.action == PositionActionKind.CLOSE) {
            closeSummary(context, position, useTestnet) to ActionBinding.close(positionId)
        } else {
            if (price == null) return ExecResult.Failed("take-profit card has no price")
            context.getString(R.string.futures_confirm_tp, environmentLabel(context, useTestnet), position.symbol, side, fmtValue(price)) to
                ActionBinding.takeProfit(current.id, positionId, price)
        }
    val tap = activity?.let { ConfirmGate.tap(it, current.id, summary, key) } ?: return null
    val claimed =
        withContext(Dispatchers.IO) { app.futures.store.takeCard(current.id) as? Card.PositionAction }
            ?: return ExecResult.Failed("card was already used")
    if (claimed != current) return ExecResult.Failed("card changed before execution")
    return withContext(Dispatchers.IO) {
        val result =
            if (claimed.action == PositionActionKind.CLOSE) {
                app.futures.executor.closePosition(tap, positionId)
            } else {
                app.futures.executor.setTakeProfit(tap, positionId, price!!, claimed.id)
            }
        if (result is ExecResult.Blocked) app.futures.store.saveCard(claimed)
        result
    }
}

/**
 * Approving a demotion loosens a learned BLOCK rule, so it takes the same device confirmation as deleting
 * one (ADR-0024 §7); the card is taken only after that, and the change is audited with a rule change.
 */
private suspend fun applyDemoteCard(
    app: ClaventApp,
    activity: ComponentActivity?,
    card: Card.Demote,
    context: Context,
) {
    val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
    val current =
        withContext(Dispatchers.IO) {
            app.futures.store.openCards().firstOrNull { it.id == card.id } as? Card.Demote
        }?.takeIf { card.contextId == activeContext && it.contextId == activeContext }
    val confirmed =
        current?.let { demote ->
            activity?.let {
                ConfirmGate.confirm(
                    it,
                    context.getString(R.string.futures_confirm_demote_title),
                    context.getString(R.string.futures_confirm_demote_detail, demote.ruleId),
                )
            }
        } == true
    if (current != null && confirmed) {
        withContext(Dispatchers.IO) {
            val claimed = app.futures.store.takeCard(current.id) as? Card.Demote ?: return@withContext
            if (claimed != current) return@withContext
            val rule =
                app.futures.store.rules().firstOrNull { it.id == claimed.ruleId && it.contextId == activeContext }
                    ?: return@withContext
            if (rule.mode != RuleMode.BLOCK) return@withContext
            val now = app.futures.clock()
            app.futures.store.saveRule(rule.copy(mode = RuleMode.WARN))
            app.futures.store.appendRuleChange(
                RuleChange(
                    at = now,
                    key = "learnedRule:${rule.id}",
                    old = null,
                    new = null,
                    by = "user:biometric",
                    reason = "demote learned rule to warning",
                    ruleKey = rule.id,
                    oldText = rule.text,
                    newText = rule.text,
                    learned = LearnedAction.TO_WARN,
                    rule = rule,
                ),
            )
            app.futures.store.appendJournal(
                JournalLine(
                    id = "rule-demoted-${rule.id}-$now",
                    at = now,
                    event = JournalEvent.SYSTEM,
                    kind = Kind.REAL,
                    text = context.getString(R.string.futures_card_demote, rule.id),
                    contextId = activeContext,
                ),
            )
        }
    }
}

internal suspend fun deleteLearnedRule(
    app: ClaventApp,
    activity: ComponentActivity?,
    rule: LearnedRule,
    context: Context,
): String? {
    val activeContext = withContext(Dispatchers.IO) { app.futures.client.contextId() }
    val current =
        withContext(Dispatchers.IO) {
            app.futures.store.rules().firstOrNull { it.id == rule.id && it.contextId == activeContext }
        } ?: return context.getString(R.string.futures_rule_not_available)
    if (current.mode == RuleMode.BLOCK) {
        val confirmed =
            activity?.let {
                ConfirmGate.confirm(
                    it,
                    context.getString(R.string.futures_confirm_delete_block_rule),
                    context.getString(R.string.futures_confirm_delete_block_rule_detail, current.id),
                )
            } == true
        if (!confirmed) return null
    }
    return withContext(Dispatchers.IO) {
        if (app.futures.client.contextId() != activeContext) {
            return@withContext context.getString(R.string.futures_rule_context_changed)
        }
        val latest = app.futures.store.rules().firstOrNull { it.id == current.id && it.contextId == activeContext }
        if (latest != current) return@withContext context.getString(R.string.futures_rule_not_available)
        val now = app.futures.clock()
        app.futures.store.deleteRule(current.id)
        app.futures.store.appendRuleChange(
            RuleChange(
                at = now,
                key = "learnedRule:${current.id}",
                old = null,
                new = null,
                by = if (current.mode == RuleMode.BLOCK) "user:biometric" else "user",
                reason = "delete learned rule",
                ruleKey = current.id,
                oldText = current.text,
                learned = LearnedAction.REMOVED,
                rule = current,
            ),
        )
        app.futures.store.appendJournal(
            JournalLine(
                id = "rule-deleted-${current.id}-$now",
                at = now,
                event = JournalEvent.SYSTEM,
                kind = Kind.REAL,
                text = context.getString(R.string.futures_rule_deleted_journal, current.id),
                contextId = activeContext,
            ),
        )
        null
    }
}

internal fun proposalSummary(
    context: Context,
    proposal: Proposal,
    useTestnet: Boolean,
    leverage: Int,
): String =
    context.getString(
        R.string.futures_confirm_proposal,
        environmentLabel(context, useTestnet),
        proposal.symbol,
        context.getString(if (proposal.side == Side.LONG) R.string.futures_long else R.string.futures_short),
        fmtValue(proposal.gate.sizing?.qty ?: 0.0),
        fmtValue(proposal.gate.sizing?.notional ?: 0.0),
        fmtValue(proposal.stop),
        fmtValue(proposal.tp),
        fmtValue(proposal.entry),
        // The agent sets both by itself (ADR-0079), so the fingerprint is given with them in sight.
        leverage.toString(),
        fmt2(proposal.gate.sizing?.risk ?: 0.0),
        proposal.waitMinutes,
    ) + if (proposal.management != null || proposal.maxHoldMs != null) " · " + context.getString(R.string.futures_confirm_plan) else ""

internal fun closeSummary(
    context: Context,
    position: Position,
    useTestnet: Boolean,
): String =
    context.getString(
        R.string.futures_confirm_close,
        environmentLabel(context, useTestnet),
        position.symbol,
        context.getString(if (position.side == Side.LONG) R.string.futures_long else R.string.futures_short),
    )

private fun stopAdviceSummary(
    context: Context,
    card: Card.StopAdvice,
    position: Position,
    useTestnet: Boolean,
): String {
    val environment = environmentLabel(context, useTestnet)
    val side = context.getString(if (position.side == Side.LONG) R.string.futures_long else R.string.futures_short)
    val newStop = card.newStop
    return if (newStop != null) {
        context.getString(R.string.futures_confirm_stop, environment, position.symbol, side, fmtValue(newStop))
    } else {
        context.getString(R.string.futures_confirm_partial, environment, position.symbol, side, (card.partialFraction ?: 0.0) * 100.0)
    }
}

private fun environmentLabel(
    context: Context,
    useTestnet: Boolean,
): String = context.getString(if (useTestnet) R.string.futures_environment_testnet else R.string.futures_environment_real)

private fun stopAdviceActionKey(card: Card.StopAdvice): String {
    val newStop = card.newStop
    return if (newStop != null) {
        ActionBinding.stop(card.id, card.positionId, newStop)
    } else {
        ActionBinding.partial(card.id, card.positionId, card.partialFraction ?: 0.0)
    }
}

private fun rejectionMarker(
    card: Card,
    contextId: String?,
): String? =
    when (card) {
        is Card.Promote -> "card-rejected:$contextId:promote:${card.ruleId}"
        is Card.Demote -> "card-rejected:$contextId:demote:${card.ruleId}"
        is Card.Threshold -> "card-rejected:$contextId:threshold:${card.key.name}"
        else -> null
    }

internal fun execMessage(
    context: Context,
    result: ExecResult,
): String =
    when (result) {
        is ExecResult.Done -> context.getString(R.string.futures_action_done)
        is ExecResult.Blocked ->
            context.getString(
                R.string.futures_action_blocked,
                result.gate.blocks.joinToString("; ") { findingText(context, it) },
            )
        is ExecResult.Waiting -> context.getString(R.string.futures_limit_placed, result.proposal.waitMinutes)
        ExecResult.Cancelled -> context.getString(R.string.futures_limit_cancelled)
        ExecResult.Expired -> context.getString(R.string.futures_expired)
        is ExecResult.Failed -> context.getString(R.string.futures_action_failed, result.reason)
        ExecResult.Stopped -> context.getString(R.string.futures_emergency)
    }

internal tailrec fun Context.findActivity(): ComponentActivity? =
    when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

/** Why a proposal can no longer be approved. */
internal fun goneMessage(
    context: Context,
    current: Proposal?,
): String {
    val failure = current?.failure
    return when {
        current?.status == ProposalStatus.BLOCKED -> execMessage(context, ExecResult.Blocked(current.gate))
        current?.status == ProposalStatus.FAILED && failure != null -> execMessage(context, ExecResult.Failed(failure))
        current != null && current.status in setOf(ProposalStatus.FAILED, ProposalStatus.EXPIRED, ProposalStatus.OPEN) ->
            execMessage(context, ExecResult.Expired)
        else -> context.getString(R.string.futures_not_open)
    }
}
