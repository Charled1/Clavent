package dev.clavent.ui.futures

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.futures.Card
import dev.clavent.futures.PositionActionKind
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import java.math.BigDecimal
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A proposal as an assistant message: symbol and side, levels, reasoning, gate findings, Approve/Skip. */
@Composable
fun SuggestionCard(
    proposal: Proposal,
    canApprove: Boolean,
    expired: Boolean,
    leverage: Int,
    onApprove: () -> Unit,
    onSkip: () -> Unit,
) {
    val c = Cp.colors
    AssistantBubble {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(proposal.symbol, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            SideBadge(proposal.side)
        }
        Text(proposal.reasoning, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        MiniChart(proposal.entry, proposal.stop, proposal.tp, proposal.side, proposal.drawings)
        Text(
            stringResource(R.string.futures_levels, fmtValue(proposal.entry), fmtValue(proposal.stop), fmtValue(proposal.tp)),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
        )
        proposal.gate.sizing?.let {
            Text(
                stringResource(
                    R.string.futures_decision_info,
                    fmtValue(it.notional),
                    fmtValue(it.risk),
                    fmtValue(it.reward),
                    fmtValue(it.netRr),
                    leverage,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
        if (proposal.lessonsUsed.isNotEmpty()) {
            Text(
                stringResource(R.string.futures_lessons_used, proposal.lessonsUsed.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelTertiary,
            )
        }
        val expires = Instant.ofEpochMilli(proposal.expiresAt).atZone(TradingDay.ZONE)
        Text(
            stringResource(R.string.futures_expires_at, expires.format(DateTimeFormatter.ofPattern("dd MMM HH:mm"))),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelTertiary,
        )
        val context = LocalContext.current
        proposal.gate.blocks.forEach {
            Text(findingText(context, it), color = c.error, style = MaterialTheme.typography.bodySmall)
        }
        proposal.gate.warnings.forEach {
            Text(findingText(context, it), color = c.warn, style = MaterialTheme.typography.bodySmall)
        }
        if (expired) Text(stringResource(R.string.futures_expired), color = c.error, style = MaterialTheme.typography.bodySmall)
        val canSkip = !expired && proposal.status == ProposalStatus.OPEN
        if (canApprove || canSkip) {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (canApprove) CpButton(stringResource(R.string.futures_approve), onApprove, Modifier.weight(1f))
                if (canSkip) CpButton(stringResource(R.string.futures_skip), onSkip, Modifier.weight(1f), primary = false)
            }
        }
    }
}

/** A learning card (promote, tighten, stop advice, new rule) as an assistant message. */
@Composable
fun DecisionCard(
    card: Card,
    canAccept: Boolean,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    loosening: Boolean = false,
) {
    val c = Cp.colors
    val context = LocalContext.current
    AssistantBubble {
        Text(
            when (card) {
                is Card.Promote -> stringResource(R.string.futures_card_promote, card.ruleId)
                is Card.Demote -> stringResource(R.string.futures_card_demote, card.ruleId)
                is Card.Threshold -> thresholdCardTitle(context, card)
                is Card.SettingChange -> settingCardTitle(context, card)
                is Card.StopAdvice -> stringResource(R.string.futures_card_stop, card.positionId)
                is Card.NewRule -> stringResource(R.string.futures_card_new_rule, card.ruleId)
                is Card.PositionAction ->
                    when (card.action) {
                        PositionActionKind.CLOSE -> stringResource(R.string.futures_card_action_close, card.positionId.orEmpty())
                        PositionActionKind.TAKE_PROFIT -> stringResource(R.string.futures_card_action_tp, card.positionId.orEmpty(), fmtValue(card.price ?: 0.0))
                        PositionActionKind.CANCEL_ENTRY -> stringResource(R.string.futures_card_action_cancel, card.proposalId.orEmpty())
                    }
            },
            style = MaterialTheme.typography.titleSmall,
            color = c.labelPrimary,
        )
        if (card is Card.Threshold) {
            Text(thresholdCardStats(context, card), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
            if (loosening) Text(stringResource(R.string.futures_card_threshold_loosens), style = MaterialTheme.typography.bodySmall, color = c.warn)
        }
        if (card is Card.Demote) DemoteDetail(card)
        if (card is Card.StopAdvice) {
            val newStop = card.newStop
            val partialFraction = card.partialFraction
            if (newStop != null) {
                Text(
                    stringResource(R.string.futures_stop_action, fmtValue(newStop)),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (partialFraction != null) {
                Text(
                    stringResource(R.string.futures_partial_action, partialFraction * 100.0),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (card.reason.isNotBlank()) Text(card.reason, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        if (card is Card.PositionAction && card.reason.isNotBlank()) {
            Text(card.reason, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        if (card is Card.SettingChange && card.reason.isNotBlank()) {
            Text(card.reason, style = MaterialTheme.typography.bodySmall, color = c.labelSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (canAccept) CpButton(stringResource(R.string.futures_approve), onAccept, Modifier.weight(1f))
            CpButton(stringResource(R.string.futures_skip), onReject, Modifier.weight(1f), primary = false)
        }
    }
}

@Composable
private fun DemoteDetail(card: Card.Demote) {
    Text(
        stringResource(R.string.futures_card_demote_detail, card.blockRight, card.blockPartial, card.blockWrong),
        style = MaterialTheme.typography.bodySmall,
        color = Cp.colors.labelSecondary,
    )
}

internal fun fmtValue(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

/** Money and ratios on cards: two decimals with the locale's separator ("0,61"). */
internal fun fmt2(
    value: Double,
    locale: Locale = Locale.getDefault(),
): String = String.format(locale, "%.2f", value)
