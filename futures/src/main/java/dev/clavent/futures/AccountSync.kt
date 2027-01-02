package dev.clavent.futures

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID
import kotlin.math.abs

class AccountSync(
    private val client: BinanceFutures,
    private val store: FuturesStore,
    private val rules: () -> RuleSet = { RuleSet() },
    private val clock: () -> Long,
) {
    private val mutex = Mutex()

    suspend fun sync(): AccountState =
        client.withSnapshot { scoped, contextId ->
            mutex.withLock { syncOnce(scoped, contextId) }
        }

    suspend fun sync(scopedClient: BinanceFutures): AccountState = mutex.withLock { syncOnce(scopedClient, scopedClient.contextId()) }

    suspend fun captureDayStart(): Boolean = captureDayStart(userConfirmed = false)

    suspend fun captureDayStart(userConfirmed: Boolean): Boolean =
        client.withSnapshot { scoped, contextId ->
            mutex.withLock {
                val now = clock()
                if (!userConfirmed) {
                    val zone = TradingDay.zone
                    val midnight =
                        Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                            .atStartOfDay(zone).toInstant().toEpochMilli()
                    if (now !in midnight until midnight + 5_000L) return@withSnapshot false
                }
                val today = TradingDay.dayOf(now)
                val exists =
                    store.journal(Int.MAX_VALUE).any {
                        it.contextId == contextId && it.event == JournalEvent.DAY_START &&
                            it.equity != null && TradingDay.dayOf(it.at) == today
                    }
                if (exists) {
                    true
                } else {
                    val equity = scoped.account().marginBalance
                    store.appendJournal(
                        JournalLine(
                            id = "day-start-$contextId-$today",
                            at = now,
                            event = JournalEvent.DAY_START,
                            kind = Kind.REAL,
                            text =
                                if (userConfirmed) {
                                    "User-confirmed Istanbul day-start equity baseline"
                                } else {
                                    "Istanbul midnight equity snapshot"
                                },
                            equity = equity,
                            contextId = contextId,
                        ),
                    )
                    true
                }
            }
        }

    private suspend fun syncOnce(
        client: BinanceFutures,
        contextId: String,
    ): AccountState {
        backfillExchangeExitReasons(store, clock)
        val now = clock()
        val account = client.account()
        if (client.positionMode()) throw BinanceError.BadData()
        val exchangePositions = client.positions().filter { it.qty > 0.0 }
        val openOrders = client.openOrders() + client.openAlgoOrders()
        val existing = store.positions(Kind.REAL).filter { it.contextId == contextId }
        val earliestOpen = existing.filter { it.closedAt == null }.minOfOrNull { it.openedAt }
        val income = earliestOpen?.let { client.income(it, listOf("REALIZED_PNL", "COMMISSION", "FUNDING_FEE")) }.orEmpty()

        fun incomeFor(position: Position): List<RealizedPnl> {
            val nextOpened =
                existing.filter {
                    it.symbol.equals(position.symbol, ignoreCase = true) && it.openedAt > position.openedAt
                }.minOfOrNull { it.openedAt }
            val end = minOf(now + 1, nextOpened ?: (now + 1))
            return income.filter {
                it.symbol.equals(position.symbol, ignoreCase = true) &&
                    it.time >= position.openedAt && it.time < end
            }
        }

        // A limit entry sent by this app holds a slot and a daily trade until it fills or ends; its fill belongs to the executor.
        val waiting =
            store.proposalsByStatus(ProposalStatus.PENDING).filter { p ->
                p.contextId == contextId && existing.none { it.proposalId == p.id && it.closedAt == null }
            }
        // A fill can be found after the window: until the executor records it, the position is still that entry's.
        // G1/D6: otherwise only a still-live waiting entry (its GTD has not passed) holds a slot, and
        // only today's waiting entries count as today's trades/symbols — a stale PENDING
        // record must not block H1/H6/R8a forever.
        val today = TradingDay.dayOf(now)
        val liveWaiting =
            waiting.filter { p ->
                // Its trade ended while the rest of the order may still fill: that rest is no stranger's position.
                p.unwinding || p.pendingUntil == null || p.pendingUntil > now ||
                    exchangePositions.any { exchange ->
                        exchange.symbol.equals(p.symbol, ignoreCase = true) && exchange.side == p.side &&
                            existing.none { it.closedAt == null && it.symbol.equals(p.symbol, ignoreCase = true) && it.side == p.side }
                    }
            }
        // One whose fill was already recorded as an entry is not counted twice.
        val waitingToday = liveWaiting.filter { p -> TradingDay.dayOf(p.createdAt) == today && existing.none { it.proposalId == p.id } }
        for (exchange in exchangePositions) {
            val current =
                existing.firstOrNull {
                    it.closedAt == null && it.symbol.equals(exchange.symbol, ignoreCase = true) && it.side == exchange.side
                }
            val stopOrders =
                openOrders.filter {
                    it.symbol.equals(exchange.symbol, ignoreCase = true) && it.isStopFor(exchange)
                }
            val fixedStopsKnown = stopOrders.isNotEmpty() && stopOrders.all { it.fixedStopKnown }
            val stop =
                when {
                    fixedStopsKnown ->
                        stopOrders.map { it.stopPrice }.filter { it > 0.0 }.let { stops ->
                            if (exchange.side == Side.LONG) stops.max() else stops.min()
                        }
                    stopOrders.any { it.type == "TRAILING_STOP_MARKET" } ->
                        stopOrders.firstOrNull { it.type == "TRAILING_STOP_MARKET" }?.activatePrice
                    else -> null
                }
            val tp =
                openOrders.firstOrNull {
                    it.symbol.equals(exchange.symbol, ignoreCase = true) && it.isTakeProfitFor(exchange)
                }
            if (current != null) {
                val currentIncome = incomeFor(current)
                val newIncome = currentIncome.filter { it.incomeId() !in current.appliedIncomeIds }
                val entryChanged = !sameEntry(current.entry, exchange.entryPrice)
                val localClosePending = current.localCloseVersion > current.incomeSyncedLocalCloseVersion
                if ((localClosePending || exchange.qty < current.qty) && newIncome.none { it.incomeType == "REALIZED_PNL" }) {
                    store.appendJournal(
                        JournalLine(
                            id = "pending-income-${current.id}-${TradingDay.dayOf(now)}",
                            at = now,
                            event = JournalEvent.SYSTEM,
                            kind = Kind.REAL,
                            text = "position update awaits realized PnL evidence",
                            positionId = current.id,
                            symbol = current.symbol,
                            contextId = contextId,
                        ),
                    )
                    continue
                }
                if (
                    entryChanged || exchange.qty > current.qty ||
                    (
                        exchange.qty == current.qty && newIncome.isNotEmpty() && !localClosePending &&
                            newIncome.any { it.incomeType == "REALIZED_PNL" }
                    )
                ) {
                    store.appendJournal(
                        JournalLine(
                            id = "ambiguous-close-${current.id}-${TradingDay.dayOf(now)}",
                            at = now,
                            event = JournalEvent.SYSTEM,
                            kind = Kind.REAL,
                            text = "position lifecycle is ambiguous; automatic reconciliation skipped",
                            positionId = current.id,
                            symbol = current.symbol,
                            contextId = contextId,
                        ),
                    )
                    continue
                }
            }
            if (
                current == null &&
                liveWaiting.any { it.symbol.equals(exchange.symbol, ignoreCase = true) && it.side == exchange.side }
            ) {
                continue
            }
            if (current == null) {
                val adopted =
                    Position(
                        id = "exchange-${exchange.symbol.uppercase()}-${exchange.side.name}-${UUID.randomUUID()}",
                        kind = Kind.REAL,
                        proposalId = null,
                        symbol = exchange.symbol,
                        side = exchange.side,
                        entry = exchange.entryPrice,
                        qty = exchange.qty,
                        stop = stop ?: exchange.entryPrice,
                        tp = tp?.stopPrice ?: exchange.entryPrice,
                        openedAt = now,
                        lastCandleTime = now,
                        unrealizedPnl = exchange.unrealizedPnl,
                        originalQty = exchange.qty,
                        contextId = contextId,
                        reconciliationUnknown = true,
                        initialRisk =
                            if (fixedStopsKnown && stop != null) {
                                exchange.qty * abs(exchange.entryPrice - stop)
                            } else {
                                null
                            },
                        stopKnown = fixedStopsKnown,
                        tpKnown = tp?.stopPrice?.let { it > 0.0 } == true,
                    )
                store.savePosition(adopted)
                store.appendJournal(
                    JournalLine(
                        id = "entry-${adopted.id}",
                        at = now,
                        event = JournalEvent.ENTRY,
                        kind = Kind.REAL,
                        text = "adopted exchange position",
                        positionId = adopted.id,
                        symbol = adopted.symbol,
                        contextId = contextId,
                    ),
                )
            } else {
                val positionIncome = incomeFor(current)
                val newIncome = positionIncome.filter { it.incomeId() !in current.appliedIncomeIds }
                val localClosePending = current.localCloseVersion > current.incomeSyncedLocalCloseVersion
                store.savePosition(
                    current.observe(exchange.markPrice).copy(
                        entry = exchange.entryPrice,
                        qty = exchange.qty,
                        stop = stop ?: current.stop,
                        tp = tp?.stopPrice ?: current.tp,
                        stopKnown = fixedStopsKnown,
                        tpKnown = tp?.stopPrice?.let { it > 0.0 } == true,
                        unrealizedPnl = exchange.unrealizedPnl,
                        realizedPnl = if (positionIncome.isEmpty()) current.realizedPnl else positionIncome.sumOf { it.income },
                        fundingNet = positionIncome.net("FUNDING_FEE"),
                        commissionNet = positionIncome.net("COMMISSION"),
                        appliedIncomeIds = current.appliedIncomeIds + positionIncome.map { it.incomeId() },
                        incomeSyncedLocalCloseVersion =
                            if (localClosePending && newIncome.any { it.incomeType == "REALIZED_PNL" }) {
                                current.localCloseVersion
                            } else {
                                current.incomeSyncedLocalCloseVersion
                            },
                        contextId = contextId,
                        lastCandleTime = now,
                    ),
                )
            }
        }

        val currentKeys = exchangePositions.map { it.symbol.uppercase() to it.side }.toSet()
        val stale =
            existing.filter {
                it.closedAt == null && (it.symbol.uppercase() to it.side) !in currentKeys
            }
        for (position in stale) {
            val positionIncome = incomeFor(position)
            if (positionIncome.none { it.incomeType == "REALIZED_PNL" }) {
                store.appendJournal(
                    JournalLine(
                        id = "pending-close-${position.id}-${TradingDay.dayOf(now)}",
                        at = now,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.REAL,
                        text = "exchange close awaits realized PnL evidence",
                        positionId = position.id,
                        symbol = position.symbol,
                        contextId = contextId,
                    ),
                )
                continue
            }
            if (positionIncome.isEmpty()) {
                store.appendJournal(
                    JournalLine(
                        id = "unconfirmed-close-${position.id}-${TradingDay.dayOf(now)}",
                        at = now,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.REAL,
                        text = "exchange position disappeared; close PnL is unconfirmed",
                        positionId = position.id,
                        symbol = position.symbol,
                        contextId = contextId,
                    ),
                )
                continue
            }
            if (position.reconciliationUnknown) {
                val closedAt = positionIncome.maxOf { it.time }
                store.savePosition(
                    position.copy(
                        closedAt = closedAt,
                        exit = null,
                        // The exit price is unknown on this branch, so the close reason
                        // cannot be classified and stays MANUAL.
                        exitReason = ExitReason.MANUAL,
                        pnl = null,
                        r = null,
                        realizedPnl = 0.0,
                        unrealizedPnl = null,
                    ),
                )
                store.appendJournal(
                    JournalLine(
                        id = "unknown-close-${position.id}-${UUID.randomUUID()}",
                        at = closedAt,
                        event = JournalEvent.SYSTEM,
                        kind = Kind.REAL,
                        text = "exchange position closed; lifecycle PnL is unknown",
                        positionId = position.id,
                        symbol = position.symbol,
                        contextId = contextId,
                    ),
                )
                continue
            }
            val totalRealized = positionIncome.sumOf { it.income }
            val additionalRealized = positionIncome.filter { it.incomeId() !in position.appliedIncomeIds }.net("REALIZED_PNL")
            val direction = if (position.side == Side.LONG) 1.0 else -1.0
            val closedAt = positionIncome.maxOf { it.time }
            val originalQty = position.originalQty ?: position.qty
            val exit = position.entry + positionIncome.net("REALIZED_PNL") / originalQty * direction
            val initialRisk = position.initialRisk
            val closed =
                position.copy(
                    closedAt = closedAt,
                    exit = exit,
                    // After partial sales only the last part tells which order ended the trade.
                    exitReason = exchangeExitReason(position, position.entry + additionalRealized / position.qty * direction),
                    pnl = totalRealized,
                    r = if (initialRisk != null && initialRisk > 0.0) totalRealized / initialRisk else null,
                    realizedPnl = totalRealized,
                    fundingNet = positionIncome.net("FUNDING_FEE"),
                    commissionNet = positionIncome.net("COMMISSION"),
                    unrealizedPnl = null,
                    appliedIncomeIds = position.appliedIncomeIds + positionIncome.map { it.incomeId() },
                    contextId = contextId,
                )
            store.savePosition(closed)
            store.appendJournal(
                JournalLine(
                    id = "close-${position.id}-${UUID.randomUUID()}",
                    at = closedAt,
                    event = JournalEvent.CLOSE,
                    kind = Kind.REAL,
                    text = EXCHANGE_CLOSE_TEXT,
                    positionId = position.id,
                    symbol = position.symbol,
                    pnl = additionalRealized,
                    contextId = contextId,
                ),
            )
        }

        val stopless =
            exchangePositions.count { exchange ->
                openOrders.none {
                    it.symbol.equals(exchange.symbol, ignoreCase = true) &&
                        it.isStopFor(exchange)
                }
            }
        val journal = store.journal(Int.MAX_VALUE).filter { it.contextId == contextId }
        val dayLine =
            journal.firstOrNull {
                it.event == JournalEvent.DAY_START && it.equity != null && TradingDay.dayOf(it.at) == today
            }
        val peakLine = journal.firstOrNull { it.event == JournalEvent.EQUITY_PEAK && it.equity != null }
        // Money moved in or out is neither a gain nor a loss.
        val moved =
            listOfNotNull(dayLine?.at, peakLine?.at).minOrNull()
                ?.let { client.income(it, listOf("TRANSFER")) }.orEmpty()
        val dayStart = dayLine?.let { line -> line.equity!! + moved.filter { it.time >= line.at }.sumOf { it.income } }
        val currentRules = rules()
        val peak = highest(contextId, account.marginBalance, peakLine, moved, now)
        val baselineMissing = dayStart == null || !dayStart.isFinite() || dayStart <= 0.0
        val lossPct = dayStart?.takeIf { it.isFinite() && it > 0.0 }?.let { (it - account.marginBalance) / it * 100.0 }
        val lossLimitReached = lossPct != null && lossPct >= currentRules.h4DailyLossPct
        // A day that reached the limit stays closed after a recovery, but not once the limit in force is wider than that loss.
        val closedAtLoss =
            journal.firstOrNull { it.event == JournalEvent.LOSS_LIMIT && TradingDay.dayOf(it.at) == today }?.let { line ->
                val lost = line.equity
                // Money moved after the limit was hit moves the start of the day; the loss must move along or the day reopens.
                val since = moved.filter { it.time > line.at }.sumOf { it.income }
                val then = dayStart?.minus(since)
                if (lost == null || baselineMissing || then == null || then <= 0.0) 100.0 else (then - lost) / then * 100.0
            }
        val dayClosed = closedAtLoss != null && closedAtLoss + LOSS_NOISE_PCT >= currentRules.h4DailyLossPct
        val dailyLossBlocked = baselineMissing || dayClosed || lossLimitReached
        if (lossLimitReached && !dayClosed) {
            store.appendJournal(
                JournalLine(
                    id = "loss-limit-$contextId-$today",
                    at = now,
                    event = JournalEvent.LOSS_LIMIT,
                    kind = Kind.REAL,
                    text = "daily loss limit triggered",
                    equity = account.marginBalance,
                    contextId = contextId,
                ),
            )
        }
        val entries =
            journal.filter {
                (it.event == JournalEvent.ENTRY || it.event == JournalEvent.ATTEMPT) &&
                    it.kind == Kind.REAL && TradingDay.dayOf(it.at) == today
            }
        val closed =
            store.positions(
                Kind.REAL,
            ).filter { it.closedAt != null && it.contextId == contextId && !it.reconciliationUnknown }.sortedByDescending { it.closedAt }
        var consecutiveLosses = 0
        var latestLossAt: Long? = null
        for (position in closed) {
            val pnl = position.pnl ?: continue
            // Out near the entry for a few cents: neither a loss that should shrink the next trade nor the end of a streak.
            if (pnl < 0.0 && (position.r ?: -1.0) > -COUNTED_LOSS_R) continue
            if (pnl < 0.0) {
                consecutiveLosses += 1
                val closedAt = position.closedAt
                if (closedAt != null && (latestLossAt == null || closedAt > latestLossAt)) latestLossAt = closedAt
            } else {
                break
            }
        }
        val pauseUntil =
            if (consecutiveLosses >= currentRules.r5Losses && latestLossAt != null) {
                latestLossAt + currentRules.r5PauseHours * 60 * 60 * 1_000L
            } else {
                null
            }

        val unfilled =
            liveWaiting.filter { p ->
                exchangePositions.none { it.symbol.equals(p.symbol, ignoreCase = true) && it.side == p.side }
            }
        val bets =
            exchangePositions.map { OpenBet(it.symbol, it.side, lossToStop(it, openOrders, currentRules.feeRoundTrip)) } +
                unfilled.map { OpenBet(it.symbol, it.side, it.gate.sizing?.risk ?: 0.0) }
        return AccountState(
            equity = account.marginBalance,
            dayStartEquity = dayStart,
            tradesToday = entries.size + waitingToday.size,
            consecutiveLosses = consecutiveLosses,
            pauseUntil = pauseUntil,
            openPositions = exchangePositions.size + unfilled.size,
            stoplessPositions = stopless,
            symbolsTradedToday = (entries.mapNotNull { it.symbol } + waitingToday.map { it.symbol }).map { it.uppercase() }.toSet(),
            dailyLossBlocked = dailyLossBlocked,
            openSymbols = (exchangePositions.map { it.symbol } + unfilled.map { it.symbol }).map { it.uppercase() }.toSet(),
            openRisk = bets.sumOf { it.risk },
            openBets = bets,
            usedMargin =
                exchangePositions.sumOf { it.initialMargin ?: (it.qty * it.entryPrice / currentRules.leverage) } +
                    unfilled.sumOf { it.gate.sizing?.margin ?: 0.0 },
            peakEquity = peak,
        )
    }

    /** Keeps the account's highest point; money moved in or out moves it along. */
    private fun highest(
        contextId: String,
        equity: Double,
        peakLine: JournalLine?,
        moved: List<RealizedPnl>,
        now: Long,
    ): Double? {
        if (!equity.isFinite() || equity <= 0.0) return peakLine?.equity
        val transfers = peakLine?.let { line -> moved.filter { it.time > line.at }.sumOf { it.income } } ?: 0.0
        val before = equity - transfers
        // The same share below the peak before and after the money moved.
        val carried =
            peakLine?.equity?.let {
                if (transfers == 0.0) {
                    it
                } else if (before > 0.0) {
                    it * equity / before
                } else {
                    equity
                }
            }
        val peak = maxOf(carried ?: equity, equity)
        // Not every tick upward is written: each write makes the open screens read again.
        if (carried == null || transfers != 0.0 || peak > carried * PEAK_STEP) {
            store.appendJournal(
                JournalLine("equity-peak-$contextId", now, JournalEvent.EQUITY_PEAK, Kind.REAL, "highest account value", equity = peak, contextId = contextId),
            )
        }
        return peak
    }

    private companion object {
        /** A new highest point is written once it is this much above the last one. */
        const val PEAK_STEP = 1.001
        const val LOSS_NOISE_PCT = 1e-9
    }
}

/** A closed trade counts as a loss from this much of its risk on. */
private const val COUNTED_LOSS_R = 0.25

/** What [position] would still lose from the current price to its stop, costs included; without a stop H2 blocks entries anyway. */
private fun lossToStop(
    position: ExchangePosition,
    orders: List<ExchangeOrder>,
    fee: Double,
): Double {
    val direction = if (position.side == Side.LONG) 1.0 else -1.0
    val stops =
        orders.filter { it.symbol.equals(position.symbol, ignoreCase = true) && it.isStopFor(position) }
            .map { it.stopPrice }.filter { it > 0.0 }
    // The stop nearest to the price goes first; a trailing one without a level yet counts as the whole way to the entry.
    val stop = (if (position.side == Side.LONG) stops.maxOrNull() else stops.minOrNull()) ?: position.entryPrice
    val price = position.markPrice ?: (position.entryPrice + direction * position.unrealizedPnl / position.qty)
    val cost = stop * position.qty * (fee / 2 + PaperEngine.SLIPPAGE)
    return ((price - stop) * direction * position.qty + cost).coerceAtLeast(0.0)
}

private fun List<RealizedPnl>.net(type: String) = filter { it.incomeType == type }.sumOf { it.income }

private fun RealizedPnl.incomeId(): String = "$incomeType:${tranId?.toString() ?: tradeId ?: "$symbol-$time-$income"}"

/**
 * Classifies an exchange-side close by its exit price: the protective stop or the
 * take-profit the app placed on the exchange. A level counts when the exit is at or
 * beyond it in its direction, or within 10% of the entry-to-level distance of it,
 * which absorbs the slippage of a market-triggered order. Anything else — including
 * an unknown level — is MANUAL, since the app cannot prove its own order closed it.
 */
private const val EXIT_LEVEL_TOLERANCE = 0.1

internal fun exchangeExitReason(
    position: Position,
    exit: Double,
): ExitReason {
    if (!exit.isFinite()) return ExitReason.MANUAL
    val tpTolerance = abs(position.tp - position.entry) * EXIT_LEVEL_TOLERANCE
    val stopTolerance = abs(position.entry - position.stop) * EXIT_LEVEL_TOLERANCE
    val tpHit =
        position.tpKnown &&
            if (position.side == Side.LONG) {
                exit >= position.tp - tpTolerance
            } else {
                exit <= position.tp + tpTolerance
            }
    val stopHit =
        position.stopKnown &&
            if (position.side == Side.LONG) {
                exit <= position.stop + stopTolerance
            } else {
                exit >= position.stop - stopTolerance
            }
    return when {
        tpHit && stopHit ->
            if (abs(exit - position.tp) <= abs(exit - position.stop)) {
                ExitReason.TP
            } else {
                ExitReason.STOP
            }
        tpHit -> ExitReason.TP
        stopHit -> ExitReason.STOP
        else -> ExitReason.MANUAL
    }
}

/** Journal text of the stale-close path in [AccountSync.syncOnce]; [OrderExecutor] never writes it. */
internal const val EXCHANGE_CLOSE_TEXT = "exchange position closed"

/**
 * Journal text every app-sent close writes via OrderExecutor.appendClose
 * (user close, partial, protective closeFully).
 */
internal const val REAL_CLOSE_TEXT = "real close"

/**
 * Prefix of the per-position correction line the backfill appends;
 * [notedPositionIds] treats it as reopening the note.
 */
internal const val EXIT_REASON_CORRECTION_TEXT = "exit-reason corrected"

private const val EXIT_REASON_BACKFILL_TEXT = "exit-reason backfill v1"

/**
 * One-time repair for REAL closes stored before [exchangeExitReason] existed: they all
 * carry MANUAL. Runs from the first account sync after the update and persists its own
 * journal marker, so it never runs twice.
 *
 * A close the app itself sent is never re-labelled: every OrderExecutor close (user
 * confirmed closePosition, partialClose, protective closeFully) appends a CLOSE line
 * with [REAL_CLOSE_TEXT], and a partial close also bumps localCloseVersion. Either
 * trace excludes the position — its stored exit blends app fills, so the stop/TP
 * levels cannot prove who closed the remainder. Positions with neither trace were
 * closed on the exchange (AccountSync's stale-close path, [EXCHANGE_CLOSE_TEXT]).
 *
 * A re-labelled position whose lesson was already written from the wrong reason gets
 * a correction journal line and its stale lessons are deleted; [notedPositionIds]
 * then treats the older NOTE as superseded, so LearningLoop asks for a fresh note.
 */
internal fun backfillExchangeExitReasons(
    store: FuturesStore,
    clock: () -> Long,
): Int {
    val journal = store.journal(Int.MAX_VALUE)
    if (journal.any { it.text == EXIT_REASON_BACKFILL_TEXT }) return 0
    val appSentIds =
        journal
            .filter { it.event == JournalEvent.CLOSE && it.text == REAL_CLOSE_TEXT }
            .mapNotNull { it.positionId }
            .toSet()
    val at = clock()
    val relabels =
        store.positions(Kind.REAL)
            .filter { backfillable(it, appSentIds) }
            .mapNotNull { position ->
                val reason = exchangeExitReason(position, position.exit ?: return@mapNotNull null)
                if (reason == ExitReason.MANUAL) null else position to reason
            }
    for ((position, reason) in relabels) {
        relabelExitReason(store, position, reason, at)
    }
    val changed = relabels.size
    store.appendJournal(
        JournalLine(
            id = EXIT_REASON_BACKFILL_TEXT,
            at = at,
            event = JournalEvent.SYSTEM,
            kind = Kind.REAL,
            text = EXIT_REASON_BACKFILL_TEXT,
        ),
    )
    return changed
}

/** A stored MANUAL close the backfill may re-label; see [backfillExchangeExitReasons]. */
private fun backfillable(
    position: Position,
    appSentIds: Set<String>,
): Boolean =
    position.closedAt != null &&
        position.exit != null &&
        position.exitReason == ExitReason.MANUAL &&
        !position.reconciliationUnknown &&
        position.id !in appSentIds &&
        position.localCloseVersion == 0

private fun relabelExitReason(
    store: FuturesStore,
    position: Position,
    reason: ExitReason,
    at: Long,
) {
    store.savePosition(position.copy(exitReason = reason))
    store.appendJournal(
        JournalLine(
            id = "exit-reason-correction-${position.id}",
            at = at,
            event = JournalEvent.SYSTEM,
            kind = Kind.REAL,
            text = "$EXIT_REASON_CORRECTION_TEXT: MANUAL -> $reason",
            positionId = position.id,
            symbol = position.symbol,
            contextId = position.contextId,
        ),
    )
    val staleLessons = store.lessons().filter { it.tradeId == position.id }.map { it.id }.toSet()
    if (staleLessons.isNotEmpty()) store.deleteLessons(staleLessons)
}
