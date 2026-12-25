package dev.clavent.futures

import java.math.BigDecimal
import java.util.UUID
import kotlin.math.abs

internal fun OrderExecutor.heldOf(
    client: BinanceFutures,
    position: Position,
): ExchangePosition? = client.positions().firstOrNull { it.qty > 0.0 && it.symbol.equals(position.symbol, ignoreCase = true) && it.side == position.side }

internal fun OrderExecutor.flat(
    client: BinanceFutures,
    position: Position,
): Boolean =
    try {
        heldOf(client, position) == null
    } catch (_: BinanceError) {
        false
    }

/** Open again with [left] of [filled]; what the parts made is no longer known one by one. */
internal fun Position.reopened(
    left: Double,
    filled: Double,
): Position =
    if (closedAt == null && abs(left - qty) <= OrderExecutor.QTY_EPSILON && abs(filled - (originalQty ?: qty)) <= OrderExecutor.QTY_EPSILON) {
        this
    } else {
        copy(
            closedAt = null,
            exit = null,
            exitReason = null,
            pnl = null,
            r = null,
            qty = left,
            originalQty = filled,
            reconciliationUnknown = true,
        )
    }

/** The rest of a partly filled entry is withdrawn; once the order ended, the size and risk of the trade are known. */
internal fun OrderExecutor.withWholeFill(
    client: BinanceFutures,
    proposal: Proposal,
    position: Position,
): Position {
    withdraw(client, proposal)
    val order =
        try {
            client.orderByClientOrderId(proposal.symbol, entryOrderId(proposal))
        } catch (_: BinanceError) {
            return position
        }
    return wholeFill(proposal, position, order)
}

internal fun OrderExecutor.wholeFill(
    proposal: Proposal,
    position: Position,
    order: Fill,
): Position {
    if (!position.reconciliationUnknown) return position
    if (position.closedAt != null || order.status !in OrderExecutor.ENDED || order.qty <= 0.0 || order.avgPrice <= 0.0) return position
    return position.copy(
        entry = order.avgPrice,
        qty = order.qty,
        originalQty = order.qty,
        initialRisk = order.qty * abs(order.avgPrice - proposal.stop),
        reconciliationUnknown = false,
    ).also(store::savePosition)
}

internal fun OrderExecutor.applyCloseFill(
    position: Position,
    fill: Fill,
    now: Long,
    reason: ExitReason = ExitReason.MANUAL,
): Position {
    if (fill.qty <= 0.0) return position
    val realized = realizedPnl(fill, position)
    val totalRealized = position.realizedPnl + realized
    // Binary subtraction would leave a rest the exchange does not have.
    val remaining = (BigDecimal.valueOf(position.qty) - BigDecimal.valueOf(fill.qty)).toDouble().coerceAtLeast(0.0)
    if (position.reconciliationUnknown) {
        return if (remaining <= 1e-8) {
            position.copy(
                closedAt = now,
                exit = fill.avgPrice,
                exitReason = reason,
                pnl = null,
                r = null,
                realizedPnl = 0.0,
                unrealizedPnl = null,
            )
        } else {
            position.copy(
                qty = remaining,
                pnl = null,
                r = null,
                realizedPnl = 0.0,
                localCloseVersion = position.localCloseVersion + 1,
                unrealizedPnl = null,
            )
        }
    }
    val originalQty = position.originalQty ?: position.qty
    val initialRisk = position.initialRisk
    return if (remaining <= 1e-8) {
        position.observe(fill.avgPrice).copy(
            closedAt = now,
            exit = fill.avgPrice,
            exitReason = reason,
            pnl = totalRealized,
            r = if (initialRisk != null && initialRisk > 0.0) totalRealized / initialRisk else null,
            realizedPnl = totalRealized,
            unrealizedPnl = null,
        )
    } else {
        position.observe(fill.avgPrice).copy(
            qty = remaining,
            pnl = null,
            r = null,
            realizedPnl = totalRealized,
            originalQty = originalQty,
            localCloseVersion = position.localCloseVersion + 1,
            unrealizedPnl = null,
        )
    }
}

internal fun OrderExecutor.realizedPnl(
    fill: Fill,
    position: Position,
): Double {
    val direction = if (position.side == Side.LONG) 1.0 else -1.0
    val gross = (fill.avgPrice - position.entry) * fill.qty * direction
    val unsyncedEntry = if (position.commissionNet == 0.0 && position.appliedIncomeIds.none { it.startsWith("COMMISSION:") }) position.entry else 0.0
    val fees = (unsyncedEntry + fill.avgPrice) * fill.qty * rules().feeRoundTrip / 2.0
    return gross - fees
}

internal fun OrderExecutor.appendEntry(
    position: Position,
    now: Long,
) {
    store.appendJournal(
        JournalLine(
            id = "entry-${position.proposalId}",
            at = now,
            event = JournalEvent.ENTRY,
            kind = Kind.REAL,
            text = "real entry",
            positionId = position.id,
            symbol = position.symbol,
            contextId = position.contextId,
        ),
    )
}

internal fun OrderExecutor.appendPlan(
    position: Position,
    step: Management,
) {
    val detail =
        when (step) {
            is Management.Stop -> " stop=${position.stop}"
            is Management.Trim -> " left=${position.qty}"
            is Management.Exit -> ""
        }
    store.appendJournal(
        JournalLine(
            id = "plan-${UUID.randomUUID()}",
            at = clock(),
            event = JournalEvent.SYSTEM,
            kind = Kind.REAL,
            text = "$PLAN_STEP_TEXT${step.key}$detail",
            positionId = position.id,
            symbol = position.symbol,
            contextId = position.contextId,
        ),
    )
}

internal fun OrderExecutor.appendClose(
    position: Position,
    realized: Double,
) {
    store.appendJournal(
        JournalLine(
            id = "close-${position.id}-${UUID.randomUUID()}",
            at = position.closedAt ?: clock(),
            event = JournalEvent.CLOSE,
            kind = Kind.REAL,
            text = REAL_CLOSE_TEXT,
            positionId = position.id,
            symbol = position.symbol,
            pnl = if (position.reconciliationUnknown) null else realized,
            contextId = position.contextId,
        ),
    )
}
