package dev.clavent.futures

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID
import kotlin.math.abs

sealed interface OrderEvent {
    object AutomaticEntryPending : OrderEvent

    data class OrderPlaced(
        val position: Position,
        val demo: Boolean,
    ) : OrderEvent

    data class EntryCancelled(
        val proposalId: String,
    ) : OrderEvent

    data class StopFailed(
        val positionId: String,
        val reason: String,
    ) : OrderEvent

    data class EmergencyStopped(
        val cancelledEntryOrders: Int,
    ) : OrderEvent

    data class EmergencyFailed(
        val reason: String,
    ) : OrderEvent
}

sealed interface ExecResult {
    data class Done(
        val position: Position,
    ) : ExecResult

    data class Blocked(
        val gate: GateResult,
    ) : ExecResult

    object Expired : ExecResult

    /** The limit entry waits on the exchange. */
    data class Waiting(
        val proposal: Proposal,
    ) : ExecResult

    /** The limit entry ended without a fill. */
    object Cancelled : ExecResult

    data class Failed(
        val reason: String,
        /** The exchange did not answer: the request may have gone through. */
        val unsure: Boolean = false,
    ) : ExecResult

    object Stopped : ExecResult
}

/** What the agent may do to a position the app opened, at once while the user leaves trading to it. None of it adds risk. */
sealed interface PositionStep {
    data class MoveStop(
        val price: Double,
    ) : PositionStep

    data class TakePart(
        val fraction: Double,
    ) : PositionStep

    data class MoveTarget(
        val price: Double,
    ) : PositionStep

    object Close : PositionStep
}

class OrderExecutor(
    private val client: BinanceFutures,
    private val store: FuturesStore,
    rules: () -> RuleSet,
    private val account: suspend (BinanceFutures) -> AccountState,
    private val market: suspend (String) -> GateInputData,
    private val audit: (String) -> Unit,
    private val notify: (OrderEvent) -> Unit,
    private val latchEmergency: () -> Unit = {},
    /** The user leaves trading on this account to the agent: its steps on open positions need no card. */
    private val autonomous: (String) -> Boolean = { false },
    private val clock: () -> Long,
) {
    private val executionMutex = Mutex()

    /** Whoever hands the rules over, an order is never sent above the leverage ceiling in force. */
    private val rules: () -> RuleSet = { rules().inForce() }

    /** When the stored positions were last compared with the exchange; 0 asks for it on the next look. */
    private var comparedAt = 0L
    private val symbols = mutableMapOf<String, SymbolInfo>()

    /** When a refused kind of step may be tried again, by position and step. */
    private val restUntil = mutableMapOf<String, Long>()

    /** Steps of plans whose answer was lost, by position. */
    private val unsure = mutableMapOf<String, Unsure>()

    /** Positions whose lost stop could not be put back; the user was told once. */
    private val unguarded = mutableSetOf<String>()

    /** Counts emergency stops, so a look that is under way ends with its current step. */
    @Volatile private var emergencies = 0

    /** A sale that may or may not have happened: the position [before] it and the [orderId] it was sent with. */
    private class Unsure(
        val step: Management,
        val before: Position,
        val orderId: String,
        val at: Long,
    )

    private companion object {
        val GONE = ExecResult.Failed("exchange position not found")

        /** Binance: order does not exist. */
        const val ORDER_UNKNOWN = -2013
        const val UNKNOWN_GRACE_MS = 60_000L

        /** Binance: the trigger price is already passed. */
        const val WOULD_TRIGGER = -2021

        /** Binance: one order that closes the whole position is allowed per kind and direction. */
        const val ONE_CLOSING_ORDER = -4130
        const val COMPARE_MS = 10 * 60_000L
        const val REST_MS = 10 * 60_000L
        const val PLAN_CANDLES = 60
        const val QTY_EPSILON = 1e-8
        const val MAX_STEPS = 4
        val ENDED = setOf("FILLED", "CANCELED", "EXPIRED", "EXPIRED_IN_MATCH", "REJECTED")
    }

    suspend fun execute(tap: ConfirmedTap): ExecResult =
        client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                executeLocked(tap.proposalId, tap.actionKey, scoped, contextId).also { recordFailure(tap.proposalId, it) }
            }
        }

    /** Keeps a failed attempt's reason on the proposal it marked FAILED. */
    private fun recordFailure(
        proposalId: String,
        result: ExecResult,
    ) {
        if (result !is ExecResult.Failed) return
        val stored = store.proposal(proposalId) ?: return
        if (stored.status == ProposalStatus.FAILED && stored.failure == null) store.saveProposal(stored.copy(failure = result.reason))
    }

    /** Reuse the proposal's scoped client. The outer account mutex is already held. */
    internal suspend fun executeScan(
        proposal: Proposal,
        scoped: BinanceFutures,
        enabled: (String) -> Boolean,
    ): ExecResult? = executionMutex.withLock {
        val contextId = scoped.contextId()
        if (proposal.source != Source.SCAN || !proposal.gate.go || proposal.contextId != contextId || !enabled(contextId)) return@withLock null
        audit("futures automatic entry proposal=${proposal.id}")
        executeLocked(proposal.id, ActionBinding.proposal(proposal), scoped, contextId) { enabled(contextId) }
            .also {
                recordFailure(proposal.id, it)
                if (it is ExecResult.Waiting) notify(OrderEvent.AutomaticEntryPending)
            }
    }

    private suspend fun executeLocked(
        proposalId: String,
        actionKey: String?,
        client: BinanceFutures,
        contextId: String,
        stillEnabled: () -> Boolean = { true },
    ): ExecResult {
        val proposal = store.proposal(proposalId) ?: return ExecResult.Failed("proposal not found")
        if (proposal.contextId != contextId) {
            return ExecResult.Blocked(blocked("KEY", "proposal belongs to a different account context"))
        }
        // State first: a queued second approval of a proposal the first attempt blocked shows that block, not a mismatch.
        if (proposal.status == ProposalStatus.BLOCKED) return ExecResult.Blocked(proposal.gate)
        if (proposal.status != ProposalStatus.OPEN) return ExecResult.Failed("proposal is no longer open")
        if (proposal.waitMinutes < LimitEntry.MIN_WAIT_MINUTES) return ExecResult.Failed("invalid entry duration")
        if (actionKey != ActionBinding.proposal(proposal)) {
            return ExecResult.Failed("biometric confirmation does not match this proposal")
        }
        fun expire(): ExecResult {
            store.saveProposal(proposal.copy(status = ProposalStatus.EXPIRED))
            audit("futures proposal expired id=${proposal.id}")
            return ExecResult.Expired
        }

        if (clock() >= proposal.expiresAt) return expire()
        return try {
            val accountState = account(client)
            val currentRules = rules()
            audit("futures gate recheck proposal=${proposal.id}")
            val settingsBlock = settingsBlock(client, proposal.symbol, currentRules)
            if (settingsBlock != null) {
                store.saveProposal(proposal.copy(gate = settingsBlock, status = ProposalStatus.BLOCKED))
                audit("futures gate blocked proposal=${proposal.id} account settings")
                return ExecResult.Blocked(settingsBlock)
            }
            val data = market(proposal.symbol)
            val now = clock()
            if (now >= proposal.expiresAt) return expire()
            val mark = data.executionMark ?: throw BinanceError.BadData()
            if (!mark.validFor(proposal.symbol, now) || mark.price != data.entry) throw BinanceError.BadData()

            val context =
                ProposalContext(
                    symbol = proposal.symbol,
                    side = proposal.side,
                    setup = proposal.setup,
                    atMs = now,
                    indicators = data.indicators,
                )
            val (learnedBlocks, learnedWarnings) = LearnedRules.evaluate(store.rules().filter { it.contextId == contextId }, context)
            val input =
                GateInput(
                    symbol = proposal.symbol,
                    side = proposal.side,
                    entry = proposal.entry,
                    stop = proposal.stop,
                    tp = proposal.tp,
                    invalidation = proposal.invalidation,
                    trend4h = data.trend4h,
                    atr1h = data.atr1h,
                    atr3d = data.atr3d,
                    wick = data.wickFor(proposal.side),
                    btc24hPct = data.btc24hPct,
                    qtyStep = data.qtyStep,
                    tickSize = data.symbolInfo?.tickSize ?: 0.0,
                    minNotional = data.symbolInfo?.minNotional,
                    trading = data.symbolInfo?.trading ?: true,
                    plan = proposal.management,
                    expected = proposal.expected,
                    together = SameBet.together(client, proposal.symbol, accountState.openBets.map { it.symbol }),
                )
            val gate =
                OrderGate.check(input, accountState, currentRules, GateMode.REAL, now, learnedBlocks)
                    .let { it.copy(warnings = it.warnings + learnedWarnings) }
            if (!gate.go) {
                store.saveProposal(proposal.copy(gate = gate, status = ProposalStatus.BLOCKED))
                audit("futures gate blocked proposal=${proposal.id}")
                return ExecResult.Blocked(gate)
            }
            val sizing = gate.sizing ?: return ExecResult.Failed("gate returned no sizing")
            val approvedSizing = proposal.gate.sizing ?: return ExecResult.Failed("proposal has no approved sizing")
            if (LimitEntry.passed(proposal.side, proposal.stop, proposal.tp, data.entry)) {
                val passed = blocked("LEVEL", "the price already passed the stop or the target", "price_passed")
                store.saveProposal(proposal.copy(gate = passed, status = ProposalStatus.BLOCKED))
                audit("futures gate blocked proposal=${proposal.id} price passed")
                return ExecResult.Blocked(passed)
            }
            // Never more than was approved; less when the account now needs a smaller size for the same risk budget.
            val orderQty = minOf(sizing.qty, approvedSizing.qty)
            val minimumNotional = maxOf(currentRules.h5MinNotional, input.minNotional ?: 0.0)
            val orderNotional = orderQty * proposal.entry
            if (orderNotional + 1e-9 < minimumNotional) {
                val args = listOf(orderNotional, minimumNotional).map { String.format(java.util.Locale.ROOT, "%.2f", it) }
                val small = blocked("H5", "notional ${args[0]} is below ${args[1]} USDT", "h5_low", args)
                store.saveProposal(proposal.copy(gate = small, status = ProposalStatus.BLOCKED))
                audit("futures gate blocked proposal=${proposal.id}")
                return ExecResult.Blocked(small)
            }

            // Saved before it is sent: a lost answer or a killed process must still be watched.
            val pending = proposal.copy(gate = gate, status = ProposalStatus.PENDING, pendingUntil = now + proposal.waitMs)
            store.saveProposal(pending)
            audit("futures limit order proposal=${proposal.id}")
            try {
                val sendingAt = clock()
                if (sendingAt >= proposal.expiresAt) return expire()
                if (!mark.validFor(proposal.symbol, sendingAt)) {
                    store.saveProposal(proposal.copy(status = ProposalStatus.FAILED))
                    return ExecResult.Failed("Execution price expired before submission")
                }
                if (!stillEnabled()) {
                    store.saveProposal(proposal.copy(status = ProposalStatus.SKIPPED))
                    audit("futures automatic entry disabled proposal=${proposal.id}")
                    return ExecResult.Cancelled
                }
                client.limitOrder(proposal.symbol, proposal.side, orderQty, proposal.entry, now + proposal.waitMs, entryOrderId(proposal))
            } catch (error: BinanceError) {
                if (error is BinanceError.ClockSkew || (error is BinanceError.Rejected && error.definite)) {
                    store.saveProposal(proposal.copy(status = ProposalStatus.FAILED))
                    audit("futures order failed proposal=${proposal.id}")
                    return ExecResult.Failed(error.message ?: "Binance request failed")
                }
                audit("futures entry outcome uncertain proposal=${proposal.id}")
            }
            try {
                settle(client, pending)
            } catch (_: BinanceError) {
                ExecResult.Waiting(pending)
            }
        } catch (error: BinanceError) {
            store.saveProposal(proposal.copy(status = ProposalStatus.FAILED))
            audit("futures order failed proposal=${proposal.id}")
            ExecResult.Failed(error.message ?: "Binance request failed")
        }
    }

    /** An entry of the active account waits; another account's order is checked once that account is active again. */
    suspend fun hasPending(): Boolean {
        // G1/D6: scan by status, not by recency — an old waiting entry must never fall
        // out of a newest-first window and stay unsettled (unprotected if filled).
        val pending = store.proposalsByStatus(ProposalStatus.PENDING)
        if (pending.isEmpty()) return false
        val contextId = client.contextId()
        return pending.any { it.contextId == contextId }
    }

    /** One look at every waiting entry of this account: a fill gets its stop and target, a finished one ends. */
    suspend fun checkPending() {
        if (!hasPending()) return
        client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                for (proposal in store.proposalsByStatus(ProposalStatus.PENDING).filter { it.contextId == contextId }) {
                    try {
                        settle(scoped, proposal).also { recordFailure(proposal.id, it) }
                    } catch (_: BinanceError) {
                        // Read again on the next look.
                    }
                }
            }
        }
    }

    /** Withdraws a waiting entry (it only lowers risk, so no confirmation); a fill that came first is protected instead. */
    suspend fun cancelPending(proposalId: String): ExecResult =
        client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                val proposal = store.proposal(proposalId)
                if (proposal == null || proposal.status != ProposalStatus.PENDING || proposal.contextId != contextId) {
                    return@withLock ExecResult.Failed("no waiting order")
                }
                try {
                    audit("futures cancel entry proposal=$proposalId")
                    runCatching { scoped.cancelOrderByClientOrderId(proposal.symbol, entryOrderId(proposal)) }
                    settle(scoped, proposal)
                } catch (error: BinanceError) {
                    ExecResult.Failed(error.message ?: "Binance request failed")
                }
            }
        }

    private suspend fun settle(
        client: BinanceFutures,
        proposal: Proposal,
    ): ExecResult {
        store.positions(Kind.REAL).firstOrNull { it.proposalId == proposal.id }?.let { return protectAgain(client, proposal, it) }
        var order =
            try {
                client.orderByClientOrderId(proposal.symbol, entryOrderId(proposal))
            } catch (error: BinanceError.Rejected) {
                // The exchange can need a moment to know a new order; after that the request never arrived.
                val sentAt = (proposal.pendingUntil ?: 0L) - proposal.waitMs
                if (error.code != ORDER_UNKNOWN || clock() - sentAt < UNKNOWN_GRACE_MS) throw error
                store.saveProposal(proposal.copy(status = ProposalStatus.FAILED))
                return ExecResult.Failed("the entry order did not reach the exchange")
            }
        if (order.status !in ENDED && (order.qty > 0.0 || overdue(client, proposal))) {
            // A partial fill keeps what it has; its rest, or an entry that came too late, is withdrawn.
            withdraw(client, proposal)
            // Unreadable now: what is already known to be filled is protected first.
            order =
                try {
                    client.orderByClientOrderId(proposal.symbol, entryOrderId(proposal))
                } catch (_: BinanceError) {
                    order
                }
        }
        if (order.qty > 0.0 && order.avgPrice > 0.0) return openFilled(client, proposal, order)
        // Something filled but its price is not known yet: never let go of it.
        if (order.status !in ENDED || order.qty > 0.0) return ExecResult.Waiting(proposal)
        store.saveProposal(proposal.copy(status = ProposalStatus.EXPIRED))
        audit("futures entry ended unfilled proposal=${proposal.id}")
        notify(OrderEvent.EntryCancelled(proposal.id))
        return ExecResult.Cancelled
    }

    private fun overdue(
        client: BinanceFutures,
        proposal: Proposal,
    ): Boolean {
        if (clock() >= (proposal.pendingUntil ?: 0L)) return true
        val price = runCatching { client.markPrice(proposal.symbol) }.getOrNull() ?: return false
        return LimitEntry.targetReached(proposal.side, proposal.tp, price)
    }

    private suspend fun openFilled(
        client: BinanceFutures,
        proposal: Proposal,
        fill: Fill,
    ): ExecResult {
        val now = clock()
        val ended = fill.status in ENDED
        val position =
            Position(
                id = "real-${fill.orderId}",
                kind = Kind.REAL,
                proposalId = proposal.id,
                symbol = proposal.symbol,
                side = proposal.side,
                entry = fill.avgPrice,
                qty = fill.qty,
                stop = proposal.stop,
                tp = proposal.tp,
                openedAt = fill.updatedAt?.takeIf { it in proposal.createdAt..now } ?: now,
                lastCandleTime = now,
                setup = proposal.setup,
                triggeredRules = (proposal.gate.blocks + proposal.gate.warnings).map { it.rule }.distinct(),
                originalQty = fill.qty,
                management = proposal.management,
                maxHoldMs = proposal.maxHoldMs,
                invalidation = proposal.invalidation,
                initialRisk = if (ended) fill.qty * abs(fill.avgPrice - proposal.stop) else null,
                contextId = proposal.contextId,
                reconciliationUnknown = !ended,
            )
        store.savePosition(position)
        appendEntry(position, now)
        val result = try {
            protect(client, proposal, position, needStop = true, needTp = true)
        } finally {
            // A fill happens once. Retrying protection must not announce another position.
            notify(OrderEvent.OrderPlaced(position, client.isTestnet))
        }
        // The rest of the order may still be live: look again to withdraw it.
        if (!ended && result is ExecResult.Done) store.saveProposal(proposal)
        return result
    }

    /** A protection whose answer was lost: look at what the exchange holds, then place only what is missing. */
    private suspend fun protectAgain(
        client: BinanceFutures,
        proposal: Proposal,
        stored: Position,
    ): ExecResult {
        // A trade that is over, or never got its stop, may still have a rest that fills.
        if (proposal.unwinding || (stored.closedAt != null && stored.reconciliationUnknown)) return unwind(client, proposal, stored)
        val position = if (stored.reconciliationUnknown) withWholeFill(client, proposal, stored) else stored
        // Looked at again while the rest of the entry may still be live.
        val next = if (position.reconciliationUnknown) proposal else proposal.copy(status = ProposalStatus.APPROVED)
        val exchange =
            client.positions().firstOrNull { it.qty > 0.0 && it.symbol.equals(position.symbol, ignoreCase = true) && it.side == position.side }
        if (position.closedAt != null || exchange == null) {
            // Already closed on the exchange; the account sync records how.
            store.saveProposal(next)
            return ExecResult.Done(position)
        }
        val orders = (client.openOrders() + client.openAlgoOrders()).filter { it.symbol.equals(position.symbol, ignoreCase = true) }
        return protect(client, proposal, position, orders.none { it.isStopFor(exchange) }, orders.none { it.isTakeProfitFor(exchange) })
            .also { if (it is ExecResult.Done) store.saveProposal(next) }
    }

    /**
     * Ends an entry whose trade cannot go on. The rest is withdrawn, the order read again and what the exchange holds of it
     * sold with a reducing order. The proposal stays PENDING, so every look repeats this, also after a restart, until the
     * order is finished and nothing is left. A position that got a stop meanwhile is kept and goes back to its normal way.
     */
    private suspend fun unwind(
        client: BinanceFutures,
        proposal: Proposal,
        stored: Position,
    ): ExecResult {
        withdraw(client, proposal)
        val order =
            try {
                client.orderByClientOrderId(proposal.symbol, entryOrderId(proposal))
            } catch (_: BinanceError) {
                null
            }
        var position = stored
        if (order != null && stored.closedAt == null && stored.localCloseVersion == 0) position = wholeFill(proposal, stored, order)
        val known = position.originalQty ?: position.qty
        val late = ((order?.qty ?: 0.0) - known).takeIf { it > QTY_EPSILON } ?: 0.0
        // Unreadable now: what is known to be filled is sold all the same.
        val held =
            try {
                heldOf(client, position)
            } catch (_: BinanceError) {
                null
            }
        // After the trade closed, more on the exchange is only this entry's when its order filled more.
        val left =
            when {
                position.closedAt == null -> held?.qty ?: position.qty
                late > 0.0 -> held?.qty ?: late
                proposal.unwinding -> held?.qty ?: 0.0
                else -> 0.0
            }
        if (left > 0.0) {
            position = position.reopened(left, known + late)
            if (held != null && runCatching { stopsOf(client, held) }.getOrNull().orEmpty().isNotEmpty()) {
                store.savePosition(position)
                val guarded = proposal.copy(unwinding = false)
                store.saveProposal(guarded)
                return protectAgain(client, guarded, position)
            }
            store.savePosition(position)
            position = closeFully(client, position)
        }
        val finished = order != null && order.status in ENDED && position.closedAt != null && flat(client, position)
        if (finished) {
            store.saveProposal(proposal.copy(status = if (proposal.unwinding) ProposalStatus.FAILED else ProposalStatus.APPROVED))
            audit("futures entry unwound proposal=${proposal.id}")
        }
        return when {
            !proposal.unwinding -> ExecResult.Done(position)
            finished -> ExecResult.Failed("stop placement failed; position closed")
            else -> ExecResult.Failed("stop placement failed; protective close incomplete")
        }
    }

    private fun withdraw(
        client: BinanceFutures,
        proposal: Proposal,
    ) {
        runCatching { client.cancelOrderByClientOrderId(proposal.symbol, entryOrderId(proposal)) }
            .onFailure { audit("futures entry withdraw failed proposal=${proposal.id}") }
    }

    private fun heldOf(
        client: BinanceFutures,
        position: Position,
    ): ExchangePosition? =
        client.positions().firstOrNull { it.qty > 0.0 && it.symbol.equals(position.symbol, ignoreCase = true) && it.side == position.side }

    private fun flat(
        client: BinanceFutures,
        position: Position,
    ): Boolean =
        try {
            heldOf(client, position) == null
        } catch (_: BinanceError) {
            false
        }

    /** Open again with [left] of [filled]; what the parts made is no longer known one by one. */
    private fun Position.reopened(
        left: Double,
        filled: Double,
    ): Position =
        if (closedAt == null && abs(left - qty) <= QTY_EPSILON && abs(filled - (originalQty ?: qty)) <= QTY_EPSILON) {
            this
        } else {
            copy(
                closedAt = null, exit = null, exitReason = null, pnl = null, r = null,
                qty = left, originalQty = filled, reconciliationUnknown = true,
            )
        }

    /** The rest of a partly filled entry is withdrawn; once the order ended, the size and risk of the trade are known. */
    private fun withWholeFill(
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

    private fun wholeFill(
        proposal: Proposal,
        position: Position,
        order: Fill,
    ): Position {
        if (!position.reconciliationUnknown) return position
        if (position.closedAt != null || order.status !in ENDED || order.qty <= 0.0 || order.avgPrice <= 0.0) return position
        return position.copy(
            entry = order.avgPrice,
            qty = order.qty,
            originalQty = order.qty,
            initialRisk = order.qty * abs(order.avgPrice - proposal.stop),
            reconciliationUnknown = false,
        ).also(store::savePosition)
    }

    private suspend fun protect(
        client: BinanceFutures,
        proposal: Proposal,
        position: Position,
        needStop: Boolean,
        needTp: Boolean,
    ): ExecResult {
        if (needStop) {
            audit("futures stop order position=${position.id}")
            try {
                client.stopMarketClose(proposal.symbol, proposal.side, proposal.stop, "s-${position.id.take(32)}")
            } catch (error: BinanceError) {
                audit("futures stop failed position=${position.id}")
                if (position.stopKnown) notify(OrderEvent.StopFailed(position.id, error.message ?: "stop placement failed"))
                if (error !is BinanceError.Rejected || !error.definite) {
                    // The answer was lost; the next look places it unless it arrived.
                    store.savePosition(position.copy(stopKnown = false))
                    return ExecResult.Waiting(proposal)
                }
                // Written down first: a killed app goes on from here.
                val refused = proposal.copy(unwinding = true)
                store.saveProposal(refused)
                store.savePosition(position.copy(stopKnown = false))
                return unwind(client, refused, position.copy(stopKnown = false))
            }
        }
        val guarded = position.copy(stopKnown = true)
        store.savePosition(guarded)
        if (needTp) {
            audit("futures tp order position=${position.id}")
            try {
                client.takeProfitClose(proposal.symbol, proposal.side, proposal.tp, "t-${position.id.take(32)}")
            } catch (error: BinanceError) {
                if (error !is BinanceError.Rejected || !error.definite) return ExecResult.Waiting(proposal)
                // While the rest of the entry may still fill, it is looked at again.
                if (!position.reconciliationUnknown) store.saveProposal(proposal.copy(status = ProposalStatus.FAILED))
                return ExecResult.Failed("take profit placement failed: ${error.message}")
            }
        }
        store.saveProposal(proposal.copy(status = ProposalStatus.APPROVED))
        audit("futures order complete position=${position.id}")
        return ExecResult.Done(guarded)
    }

    private fun entryOrderId(proposal: Proposal): String = "cp-${proposal.id.take(32)}"

    suspend fun tightenStop(
        tap: ConfirmedTap,
        positionId: String,
        newStop: Double,
        cardId: String,
    ): ExecResult = confirmed(tap, ActionBinding.stop(cardId, positionId, newStop), positionId, PositionStep.MoveStop(newStop), cardId)

    /** ADR-0043: moves the take-profit of a REAL position; the new price must be on the profit side of the entry. */
    suspend fun setTakeProfit(
        tap: ConfirmedTap,
        positionId: String,
        price: Double,
        cardId: String,
    ): ExecResult = confirmed(tap, ActionBinding.takeProfit(cardId, positionId, price), positionId, PositionStep.MoveTarget(price), cardId)

    suspend fun partialClose(
        tap: ConfirmedTap,
        positionId: String,
        fraction: Double,
        cardId: String,
    ): ExecResult = confirmed(tap, ActionBinding.partial(cardId, positionId, fraction), positionId, PositionStep.TakePart(fraction), cardId)

    suspend fun closePosition(
        tap: ConfirmedTap,
        positionId: String,
    ): ExecResult = confirmed(tap, ActionBinding.close(positionId), positionId, PositionStep.Close, positionId)

    /** Runs the one step the user confirmed on the device. */
    private suspend fun confirmed(
        tap: ConfirmedTap,
        key: String,
        positionId: String,
        step: PositionStep,
        actionId: String,
    ): ExecResult {
        if (tap.actionKey != key) return ExecResult.Failed("biometric confirmation does not match this action")
        return client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                answered {
                    // What the user closes is what the exchange holds, even when it changed since the last look.
                    onPosition(scoped, contextId, positionId, evenIfChanged = step == PositionStep.Close) { local, exchange ->
                        perform(scoped, local, exchange, step, actionId)
                    }
                }
            }
        }
    }

    /** The user leaves trading on this account to the agent. */
    fun actsAlone(contextId: String): Boolean = autonomous(contextId)

    /**
     * The agent's own step on a position the app opened (ADR-0088). Null while the user keeps approvals on, or when the
     * position is the user's own: the caller files a card instead.
     */
    suspend fun act(
        positionId: String,
        step: PositionStep,
    ): ExecResult? =
        client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                val local = store.positions(Kind.REAL, true).firstOrNull { it.id == positionId && it.contextId == contextId }
                if (local == null || !local.openedByApp || !autonomous(contextId)) return@withLock null
                audit("futures agent step position=$positionId")
                answered {
                    onPosition(scoped, contextId, positionId) { held, exchange ->
                        perform(scoped, held, exchange, step, "agent-${UUID.randomUUID()}")
                    }
                }
            }
        }

    /** A refusal or a lost connection is an answer for the caller, not a crash. */
    private suspend fun answered(act: suspend () -> ExecResult): ExecResult =
        try {
            act()
        } catch (error: BinanceError) {
            comparedAt = 0L
            ExecResult.Failed(error.message ?: "Binance request failed", unsure = !error.refused)
        }

    /** [act] on a position this account holds here and on the exchange, while both still describe the same trade. */
    private suspend fun onPosition(
        client: BinanceFutures,
        contextId: String,
        positionId: String,
        evenIfChanged: Boolean = false,
        act: suspend (Position, ExchangePosition) -> ExecResult,
    ): ExecResult {
        val local =
            store.positions(Kind.REAL, true).firstOrNull { it.id == positionId }
                ?: return ExecResult.Failed("position not found")
        if (local.contextId != contextId) return ExecResult.Blocked(blocked("KEY", "position belongs to a different account context"))
        settingsBlock(client, local.symbol, rules(), validateTradingSettings = false)?.let { return ExecResult.Blocked(it) }
        val exchange =
            client.positions().firstOrNull {
                it.qty > 0.0 && it.symbol.equals(local.symbol, ignoreCase = true) && it.side == local.side
            } ?: return GONE
        if (!evenIfChanged && lifecycleDiverged(local, exchange)) {
            return ExecResult.Blocked(blocked("R9", "the position changed on the exchange; sync before acting"))
        }
        return act(local, exchange)
    }

    private fun perform(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        step: PositionStep,
        actionId: String,
        reason: ExitReason = ExitReason.MANUAL,
    ): ExecResult =
        when (step) {
            is PositionStep.MoveStop -> moveStop(client, local, exchange, step.price, actionId)
            is PositionStep.MoveTarget -> moveTarget(client, local, exchange, step.price, actionId)
            is PositionStep.TakePart -> takePart(client, local, exchange, step.fraction, actionId)
            PositionStep.Close -> closeNow(client, local, exchange, reason)
        }

    private fun stopsOf(
        client: BinanceFutures,
        exchange: ExchangePosition,
    ): List<ExchangeOrder> =
        (client.openOrders() + client.openAlgoOrders()).filter {
            it.symbol.equals(exchange.symbol, ignoreCase = true) && it.isStopFor(exchange)
        }

    private fun tightest(
        stops: List<ExchangeOrder>,
        side: Side,
    ): Double? = stops.map { it.stopPrice }.filter { it > 0.0 }.let { if (side == Side.LONG) it.maxOrNull() else it.minOrNull() }

    private fun moveStop(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        newStop: Double,
        actionId: String,
    ): ExecResult {
        if (!newStop.isFinite() || newStop <= 0.0) return ExecResult.Failed("new stop is invalid")
        // G1/D6: an off-grid stop is rejected by Binance (-4014); round it first (never
        // looser than confirmed) and judge tightness on the price that will be sent.
        val tickSize = runCatching { client.symbolInfo(local.symbol).tickSize }.getOrDefault(0.0)
        val roundedStop = LimitEntry.stopToTick(newStop, tickSize, exchange.side)
        val stops = stopsOf(client, exchange)
        if (stops.any { it.type == "TRAILING_STOP_MARKET" || !it.fixedStopKnown }) {
            return ExecResult.Blocked(blocked("H7", "a trailing or unknown stop cannot be replaced by a fixed stop"))
        }
        val floor = tightest(stops, exchange.side) ?: exchange.entryPrice
        if (if (exchange.side == Side.LONG) roundedStop < floor else roundedStop > floor) {
            audit("futures tighten blocked position=${local.id}")
            return ExecResult.Blocked(blocked("H7", "stop cannot be loosened"))
        }
        audit("futures tighten stop position=${local.id}")
        replace(client, local, exchange.qty, stops, "s-${actionId.take(32)}") { qty, id ->
            client.stopMarketClose(local.symbol, local.side, roundedStop, id, qty)
        }
        val updated =
            local.copy(entry = exchange.entryPrice, qty = exchange.qty, stop = roundedStop, stopKnown = true, lastCandleTime = clock())
        store.savePosition(updated)
        return ExecResult.Done(updated)
    }

    private fun moveTarget(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        price: Double,
        actionId: String,
    ): ExecResult {
        if (!price.isFinite() || price <= 0.0) return ExecResult.Failed("take-profit price is invalid")
        // G1/D6: same tick-grid rounding as the stop (away from entry), judged and sent rounded.
        val tickSize = runCatching { client.symbolInfo(local.symbol).tickSize }.getOrDefault(0.0)
        val roundedPrice = LimitEntry.tpToTick(price, tickSize, exchange.side)
        val profitSide = if (exchange.side == Side.LONG) roundedPrice > exchange.entryPrice else roundedPrice < exchange.entryPrice
        if (!profitSide) {
            audit("futures take-profit blocked position=${local.id}")
            return ExecResult.Blocked(blocked("H8", "take-profit must be on the profit side of the entry"))
        }
        val old =
            (client.openOrders() + client.openAlgoOrders()).filter {
                it.symbol.equals(local.symbol, ignoreCase = true) && it.isTakeProfitFor(exchange)
            }
        audit("futures set take-profit position=${local.id}")
        replace(client, local, exchange.qty, old, "t-${actionId.take(32)}") { qty, id ->
            client.takeProfitClose(local.symbol, local.side, roundedPrice, id, qty)
        }
        val updated = local.copy(tp = roundedPrice, tpKnown = true, lastCandleTime = clock())
        store.savePosition(updated)
        return ExecResult.Done(updated)
    }

    /**
     * Puts a protective order in force before the ones it replaces go, so the position is never without it. Binance keeps
     * one order per kind and direction that closes the whole position: then a reduce-only order of the same size holds the
     * new level while the two change places. [place] takes that size, or null for the whole position.
     */
    private fun replace(
        client: BinanceFutures,
        position: Position,
        qty: Double,
        old: List<ExchangeOrder>,
        id: String,
        place: (Double?, String) -> String,
    ) {
        val bridge =
            try {
                place(null, id)
                null
            } catch (error: BinanceError.Rejected) {
                if (error.code != ONE_CLOSING_ORDER || old.isEmpty()) throw error
                place(qty, "b$id").toLong()
            }
        try {
            for (order in old) {
                audit("futures cancel old protective order position=${position.id} order=${order.orderId}")
                if (order.algo) client.cancelAlgoOrder(order.orderId) else client.cancelOrder(order.symbol, order.orderId)
            }
            if (bridge != null) {
                place(null, id)
                client.cancelAlgoOrder(bridge)
            }
        } catch (_: BinanceError) {
            // The new level is in force; what is left over goes with the next change or with the position.
            audit("futures protective orders not tidied position=${position.id}")
        }
    }

    private fun takePart(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        fraction: Double,
        actionId: String,
    ): ExecResult {
        if (fraction <= 0.0 || fraction >= 1.0) return ExecResult.Failed("partial fraction must be between zero and one")
        val stops = stopsOf(client, exchange)
        if (stops.any { it.type == "TRAILING_STOP_MARKET" || !it.fixedStopKnown }) {
            return ExecResult.Blocked(blocked("R9", "partial close requires known fixed stops"))
        }
        val stop =
            tightest(stops, exchange.side)
                ?: return ExecResult.Blocked(blocked("R9", "partial close requires a stop on the exchange"))
        if (if (exchange.side == Side.LONG) stop < exchange.entryPrice else stop > exchange.entryPrice) {
            audit("futures partial blocked position=${local.id}")
            return ExecResult.Blocked(blocked("R9", "partial close requires a breakeven-or-better stop"))
        }
        val qty = floorToStep(exchange.qty * fraction, client.symbolInfo(exchange.symbol).qtyStep)
        if (qty <= 0.0) return ExecResult.Failed("partial quantity is below the exchange step")
        audit("futures partial close position=${local.id}")
        val position = local.copy(entry = exchange.entryPrice, qty = exchange.qty, stop = stop, stopKnown = true)
        val fill = client.closeMarket(position.symbol, position.side, qty, partOrderId(actionId))
        return sold(position, fill, ExitReason.MANUAL, "partial close returned no fill")
    }

    private fun partOrderId(actionId: String): String = "cp-c-${actionId.take(31)}"

    /** Records what a closing order sold. One that is still working has no outcome yet, like a lost answer. */
    private fun sold(
        position: Position,
        fill: Fill,
        reason: ExitReason,
        nothing: String,
    ): ExecResult {
        if (fill.qty <= 0.0) return if (fill.status in ENDED) ExecResult.Failed(nothing) else throw BinanceError.BadData()
        val updated = applyCloseFill(position, fill, clock(), reason)
        store.savePosition(updated)
        appendClose(updated, realizedPnl(fill, position))
        return ExecResult.Done(updated)
    }

    private fun closeNow(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        reason: ExitReason,
    ): ExecResult {
        audit("futures close position=${local.id}")
        val position =
            if (lifecycleDiverged(local, exchange)) local.copy(qty = exchange.qty, reconciliationUnknown = true) else local
        val fill = client.closeMarket(position.symbol, position.side, position.qty, "cp-x-${local.id.take(31)}")
        return sold(position, fill, reason, "close returned no fill")
    }

    /** An open position of the active account follows a plan. */
    suspend fun hasManaged(): Boolean {
        val planned = store.positions(Kind.REAL, true).filter { it.followsPlan }
        if (planned.isEmpty()) return false
        val contextId = client.contextId()
        return planned.any { it.contextId == contextId }
    }

    /** One look at the planned positions of this account (ADR-0088): what is due is done without asking. */
    suspend fun managePositions() {
        if (!hasManaged()) return
        client.withSnapshot { scoped, contextId ->
            executionMutex.withLock {
                val stops = emergencies
                for (planned in store.positions(Kind.REAL, true).filter { it.followsPlan && it.contextId == contextId }) {
                    try {
                        follow(scoped, contextId, planned.id) { emergencies == stops }
                    } catch (_: BinanceError) {
                        // Read again on the next look.
                    }
                }
            }
        }
    }

    /**
     * Judges a position on fresh candles. Only a due step, a passed level or the time for a comparison costs more than that
     * one request: then the account is read first and every step is judged again on what the exchange holds.
     */
    private suspend fun follow(
        client: BinanceFutures,
        contextId: String,
        positionId: String,
        goOn: () -> Boolean,
    ) {
        fun held() = store.positions(Kind.REAL).firstOrNull { it.id == positionId }?.takeIf { goOn() && it.followsPlan }

        val position = held() ?: return
        // Its stop and target are still being placed; that has its own watch.
        if (position.proposalId?.let(store::proposal)?.status == ProposalStatus.PENDING) return
        val bars = client.klines(position.symbol, Timeframe.H1, PLAN_CANDLES)
        val price = bars.lastOrNull()?.close ?: return
        val info = symbols[position.symbol] ?: client.symbolInfo(position.symbol).also { symbols[position.symbol] = it }

        fun next(p: Position): Management? =
            (p.timeExit(clock()) ?: p.management?.decision(p, bars, clock(), rules().feeRoundTrip, info.tickSize))
                ?.takeIf { clock() >= (restUntil[p.id + it.key] ?: 0L) }
        val ended = LimitEntry.passed(position.side, position.stop, position.tp, price)
        val quiet = next(position) == null && !ended && positionId !in unsure
        if (quiet && clock() - comparedAt < COMPARE_MS) return
        account(client)
        comparedAt = clock()
        if (!answered(client, positionId)) return
        repeat(MAX_STEPS) {
            val current = held() ?: return
            val step = next(current) ?: return
            if (!take(client, contextId, current, step, info)) return
        }
    }

    /** Finds out what became of a step whose answer was lost. False while that is still open. */
    private fun answered(
        client: BinanceFutures,
        positionId: String,
    ): Boolean {
        val lost = unsure[positionId] ?: return true
        val position = store.positions(Kind.REAL).firstOrNull { it.id == positionId } ?: return true
        if (lost.step is Management.Exit) {
            // While it is open the exit is simply due again. The account sync records a close but not whose order it was.
            if (position.closedAt == null) return true
            unsure.remove(positionId)
            if (position.exitReason == ExitReason.MANUAL) store.savePosition(position.copy(exitReason = lost.step.reason))
            appendPlan(position, lost.step)
            return true
        }
        if (clock() - lost.at < UNKNOWN_GRACE_MS) return false
        val fill =
            try {
                client.orderByClientOrderId(position.symbol, lost.orderId)
            } catch (error: BinanceError.Rejected) {
                if (error.code != ORDER_UNKNOWN) throw error
                null
            }
        unsure.remove(positionId)
        if (fill == null || fill.qty <= 0.0) {
            store.savePosition(position.copy(planStep = lost.before.planStep))
            return true
        }
        if (position.closedAt == null && position.qty == lost.before.qty) sold(position, fill, ExitReason.MANUAL, "")
        store.positions(Kind.REAL).firstOrNull { it.id == positionId }?.let { appendPlan(it, lost.step) }
        return true
    }

    /** Takes one step of a plan; false ends this look. */
    private suspend fun take(
        client: BinanceFutures,
        contextId: String,
        position: Position,
        step: Management,
        info: SymbolInfo,
    ): Boolean {
        if (step is Management.Trim) {
            // Counted before it is sent, so a lost answer cannot sell twice; a refusal takes the count back.
            store.savePosition(position.copy(planStep = step.step))
            if (floorToStep(position.qty * step.fraction, info.qtyStep) <= 0.0) {
                audit("futures plan ${step.key} below the exchange step position=${position.id}")
                return true
            }
        }
        audit("futures plan ${step.key} position=${position.id}")
        val actionId = "plan-${UUID.randomUUID()}"
        // An exit the exchange refused is tried on the next look; what needs the user's eye, or is no exit, can wait.
        var rest = step !is Management.Exit
        val refusal =
            try {
                when (val result = onPosition(client, contextId, position.id) { local, exchange -> planned(client, local, exchange, step, actionId) }) {
                    GONE -> {
                        comparedAt = 0L
                        return false
                    }
                    is ExecResult.Blocked -> result.gate.blocks.joinToString("; ") { it.text }.also { rest = true }
                    is ExecResult.Failed -> result.reason
                    else -> null
                }
            } catch (error: BinanceError) {
                comparedAt = 0L
                if (!error.refused) {
                    if (step !is Management.Stop) unsure[position.id] = Unsure(step, position, partOrderId(actionId), clock())
                    return false
                }
                // The price ran back while the stop was on its way: nothing is wrong, unless that stop was all there was.
                if ((error as? BinanceError.Rejected)?.code == WOULD_TRIGGER) {
                    return step.key == Management.GUARD && take(client, contextId, position, Management.Exit(ExitReason.STOP), info)
                }
                if (step.key == Management.GUARD && unguarded.add(position.id)) {
                    notify(OrderEvent.StopFailed(position.id, error.message ?: "stop placement failed"))
                }
                error.message ?: "Binance request failed"
            }
        if (refusal != null) {
            audit("futures plan ${step.key} refused position=${position.id}")
            if (rest) restUntil[position.id + step.key] = clock() + REST_MS
            store.savePosition(position.copy(planFailure = refusal))
            return false
        }
        if (step.key == Management.GUARD) unguarded.remove(position.id)
        unsure.remove(position.id)
        val done = store.positions(Kind.REAL).firstOrNull { it.id == position.id } ?: return false
        if (done.planFailure != null) store.savePosition(done.copy(planFailure = null))
        appendPlan(done, step)
        return true
    }

    private fun planned(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        step: Management,
        actionId: String,
    ): ExecResult =
        when (step) {
            is Management.Trim -> perform(client, local, exchange, PositionStep.TakePart(step.fraction), actionId)
            is Management.Exit -> perform(client, local, exchange, PositionStep.Close, actionId, step.reason)
            is Management.Stop ->
                if (step.key == Management.GUARD) {
                    restoreStop(client, local, exchange, actionId)
                } else {
                    perform(client, local, exchange, PositionStep.MoveStop(step.price), actionId)
                }
        }

    /** Puts a stop the exchange no longer holds back at its last level. */
    private fun restoreStop(
        client: BinanceFutures,
        local: Position,
        exchange: ExchangePosition,
        actionId: String,
    ): ExecResult {
        if (stopsOf(client, exchange).isNotEmpty()) {
            return ExecResult.Blocked(blocked("H7", "a trailing or unknown stop cannot be replaced by a fixed stop"))
        }
        client.stopMarketClose(local.symbol, local.side, local.stop, "s-${actionId.take(32)}")
        val updated = local.copy(stopKnown = true)
        store.savePosition(updated)
        return ExecResult.Done(updated)
    }

    private fun floorToStep(
        qty: Double,
        step: Double,
    ): Double =
        BigDecimal.valueOf(qty)
            .divide(BigDecimal.valueOf(step), 0, RoundingMode.DOWN)
            .multiply(BigDecimal.valueOf(step))
            .stripTrailingZeros()
            .toPlainString()
            .toDouble()

    suspend fun emergencyStop(): ExecResult {
        emergencies += 1
        latchEmergency()
        return try {
            client.withSnapshot { scoped, contextId ->
                executionMutex.withLock { emergencyStopLocked(scoped, contextId) }
            }
        } catch (error: BinanceError) {
            val contextId = runCatching { client.contextId() }.getOrNull()
            emergencyFailure(contextId, error.message ?: "emergency stop failed")
        }
    }

    private suspend fun emergencyStopLocked(
        client: BinanceFutures,
        contextId: String,
    ): ExecResult {
        endPlans()
        return try {
            if (!client.isTestnet && client.checkKey() != KeyCheck.Ok) {
                return emergencyFailure(contextId, "real endpoint key is not validated")
            }
            val orders = client.openOrders() + client.openAlgoOrders()
            val positions = client.positions().filter { it.qty > 0.0 }
            val entryOrders =
                orders.filterNot { order ->
                    positions.any { order.symbol.equals(it.symbol, ignoreCase = true) && order.isProtectiveFor(it) }
                }
            var failures = 0
            for (order in entryOrders) {
                audit("futures emergency cancel entry order=${order.orderId}")
                try {
                    if (order.algo) client.cancelAlgoOrder(order.orderId) else client.cancelOrder(order.symbol, order.orderId)
                } catch (_: BinanceError) {
                    failures += 1
                    audit("futures emergency cancel failed order=${order.orderId}")
                }
            }
            val now = clock()
            store.appendJournal(
                JournalLine(
                    id = "emergency-$now",
                    at = now,
                    event = JournalEvent.SYSTEM,
                    kind = Kind.REAL,
                    text = "emergency stop: scan disabled; cancelled=${entryOrders.size - failures}; failures=$failures",
                    contextId = contextId,
                ),
            )
            audit("futures emergency stop complete failures=$failures")
            if (failures > 0) {
                return emergencyFailure(contextId, "emergency stop completed with $failures cancellation failures")
            }
            notify(OrderEvent.EmergencyStopped(entryOrders.size))
            ExecResult.Stopped
        } catch (error: BinanceError) {
            emergencyFailure(contextId, error.message ?: "emergency stop failed")
        }
    }

    /** After an emergency stop nothing moves by itself on any account; the stops and targets on the exchange stay. */
    private fun endPlans() {
        store.positions(Kind.REAL, true).filter { it.management != null || it.maxHoldMs != null }
            .forEach { store.savePosition(it.copy(management = null, maxHoldMs = null)) }
        store.proposalsByStatus(ProposalStatus.PENDING).filter { it.management != null || it.maxHoldMs != null }
            .forEach { store.saveProposal(it.copy(management = null, maxHoldMs = null)) }
    }

    private fun emergencyFailure(
        contextId: String?,
        reason: String,
    ): ExecResult {
        val now = clock()
        store.appendJournal(
            JournalLine(
                id = "emergency-failed-$now",
                at = now,
                event = JournalEvent.SYSTEM,
                kind = Kind.REAL,
                text = "emergency stop failed: $reason",
                contextId = contextId,
            ),
        )
        notify(OrderEvent.EmergencyFailed(reason))
        audit("futures emergency stop failed")
        return ExecResult.Failed(reason)
    }

    private fun lifecycleDiverged(
        local: Position,
        exchange: ExchangePosition,
    ): Boolean = !sameEntry(local.entry, exchange.entryPrice) || abs(local.qty - exchange.qty) > 1e-8

    private suspend fun settingsBlock(
        client: BinanceFutures,
        symbol: String,
        currentRules: RuleSet,
        validateTradingSettings: Boolean = true,
    ): GateResult? {
        if (!client.isTestnet && client.checkKey() != KeyCheck.Ok) return blocked("KEY", "real endpoint key is not validated", "key_unvalidated")
        if (client.positionMode()) return blocked("ACCOUNT", "hedge mode is not supported", "account_hedge")
        if (!validateTradingSettings) return null
        var config = client.symbolConfig(symbol)
        val marginOff = normalizeMargin(config.marginType) != currentRules.marginMode
        val leverageOff = config.leverage != currentRules.leverage
        if (marginOff || leverageOff) {
            // Binance keeps leverage and margin type per symbol; set this symbol to the app's settings, then read back.
            audit("futures align symbol settings symbol=$symbol")
            try {
                if (marginOff) client.setMarginType(symbol, currentRules.marginMode)
                if (leverageOff) client.setLeverage(symbol, currentRules.leverage)
            } catch (error: BinanceError) {
                return blocked("ACCOUNT", "could not set exchange leverage or margin mode: ${error.message}", "account_set_failed")
            }
            config = client.symbolConfig(symbol)
        }
        if (config.leverage != currentRules.leverage) {
            return blocked("ACCOUNT", "exchange leverage differs from the configured leverage", "account_leverage")
        }
        if (normalizeMargin(config.marginType) != currentRules.marginMode) {
            return blocked("ACCOUNT", "exchange margin mode differs from settings", "account_margin")
        }
        return null
    }

    private fun normalizeMargin(value: String): String =
        when (value.lowercase()) {
            "cross", "crossed" -> "cross"
            "isolated" -> "isolated"
            else -> value.lowercase()
        }

    private fun blocked(
        rule: String,
        text: String,
        code: String? = null,
        args: List<String> = emptyList(),
    ) = GateResult(false, listOf(Finding(rule, text, code, args)), emptyList(), emptyList(), null)

    private suspend fun closeFully(
        client: BinanceFutures,
        position: Position,
    ): Position {
        var current = position
        repeat(3) { attempt ->
            if (current.closedAt != null) return current
            try {
                val fill = client.closeMarket(current.symbol, current.side, current.qty, "cp-e-${position.id.take(20)}-$attempt")
                if (fill.qty <= 0.0) return@repeat
                val realized = realizedPnl(fill, current)
                current = applyCloseFill(current, fill, clock())
                store.savePosition(current)
                appendClose(current, realized)
            } catch (error: BinanceError) {
                audit("futures protective close retry position=${position.id} attempt=$attempt")
                val remainingQty =
                    try {
                        client.positions().firstOrNull {
                            it.symbol.equals(current.symbol, ignoreCase = true) && it.side == current.side && it.qty > 0.0
                        }?.qty ?: 0.0
                    } catch (_: BinanceError) {
                        null
                    }
                if (remainingQty == null) {
                    audit("futures protective close state unknown position=${position.id}")
                    return current
                }
                current =
                    if (remainingQty <= 0.0) {
                        current.copy(
                            closedAt = clock(),
                            pnl = null,
                            r = null,
                            reconciliationUnknown = true,
                            unrealizedPnl = null,
                        ).also { closed ->
                            store.savePosition(closed)
                            appendClose(closed, 0.0)
                        }
                    } else {
                        current.copy(qty = remainingQty)
                    }
            }
        }
        return current
    }

    private fun applyCloseFill(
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

    private fun realizedPnl(
        fill: Fill,
        position: Position,
    ): Double {
        val direction = if (position.side == Side.LONG) 1.0 else -1.0
        val gross = (fill.avgPrice - position.entry) * fill.qty * direction
        val unsyncedEntry = if (position.commissionNet == 0.0 && position.appliedIncomeIds.none { it.startsWith("COMMISSION:") }) position.entry else 0.0
        val fees = (unsyncedEntry + fill.avgPrice) * fill.qty * rules().feeRoundTrip / 2.0
        return gross - fees
    }

    private fun appendEntry(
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

    private fun appendPlan(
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

    private fun appendClose(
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
}

/** Journal text of a step the app took by the trade's plan: the step's key and what it left. */
internal const val PLAN_STEP_TEXT = "plan "

/** Opened by an entry this app sent, and its size and cost are known: the app may run it. */
internal val Position.openedByApp: Boolean get() = proposalId != null && !reconciliationUnknown

/** The exchange refused it; nothing was executed. Any other failure leaves the outcome open. */
private val BinanceError.refused: Boolean get() = this is BinanceError.Rejected && definite

internal val Position.followsPlan: Boolean get() = (management != null || maxHoldMs != null) && openedByApp && closedAt == null

internal fun Position.timeExit(now: Long): Management.Exit? {
    val duration = maxHoldMs ?: return null
    if (duration <= 0 || now - openedAt < duration || pendingUntil != null || closedAt != null || reconciliationUnknown || unfilled) return null
    return Management.Exit(ExitReason.TIME)
}

/** Binance rounds the average price of an order but not the entry price of a position; a basis point apart is the same entry. */
internal fun sameEntry(
    a: Double,
    b: Double,
): Boolean = abs(a - b) <= maxOf(1e-8, abs(b) * 1e-4)
