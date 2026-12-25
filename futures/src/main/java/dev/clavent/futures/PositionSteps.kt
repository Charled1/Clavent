package dev.clavent.futures

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

/** [act] on a position this account holds here and on the exchange, while both still describe the same trade. */
internal suspend fun OrderExecutor.onPosition(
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
        } ?: return OrderExecutor.GONE
    if (!evenIfChanged && lifecycleDiverged(local, exchange)) {
        return ExecResult.Blocked(blocked("R9", "the position changed on the exchange; sync before acting"))
    }
    return act(local, exchange)
}

internal fun OrderExecutor.perform(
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

internal fun OrderExecutor.stopsOf(
    client: BinanceFutures,
    exchange: ExchangePosition,
): List<ExchangeOrder> =
    (client.openOrders() + client.openAlgoOrders()).filter {
        it.symbol.equals(exchange.symbol, ignoreCase = true) && it.isStopFor(exchange)
    }

internal fun OrderExecutor.tightest(
    stops: List<ExchangeOrder>,
    side: Side,
): Double? = stops.map { it.stopPrice }.filter { it > 0.0 }.let { if (side == Side.LONG) it.maxOrNull() else it.minOrNull() }

internal fun OrderExecutor.moveStop(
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

internal fun OrderExecutor.moveTarget(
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
internal fun OrderExecutor.replace(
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
            if (error.code != OrderExecutor.ONE_CLOSING_ORDER || old.isEmpty()) throw error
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

internal fun OrderExecutor.takePart(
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

internal fun OrderExecutor.partOrderId(actionId: String): String = "cp-c-${actionId.take(31)}"

/** Records what a closing order sold. One that is still working has no outcome yet, like a lost answer. */
internal fun OrderExecutor.sold(
    position: Position,
    fill: Fill,
    reason: ExitReason,
    nothing: String,
): ExecResult {
    if (fill.qty <= 0.0) return if (fill.status in OrderExecutor.ENDED) ExecResult.Failed(nothing) else throw BinanceError.BadData()
    val updated = applyCloseFill(position, fill, clock(), reason)
    store.savePosition(updated)
    appendClose(updated, realizedPnl(fill, position))
    return ExecResult.Done(updated)
}

internal fun OrderExecutor.closeNow(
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

/**
 * Judges a position on fresh candles. Only a due step, a passed level or the time for a comparison costs more than that
 * one request: then the account is read first and every step is judged again on what the exchange holds.
 */
internal suspend fun OrderExecutor.follow(
    client: BinanceFutures,
    contextId: String,
    positionId: String,
    goOn: () -> Boolean,
) {
    fun held() = store.positions(Kind.REAL).firstOrNull { it.id == positionId }?.takeIf { goOn() && it.followsPlan }

    val position = held() ?: return
    // Its stop and target are still being placed; that has its own watch.
    if (position.proposalId?.let(store::proposal)?.status == ProposalStatus.PENDING) return
    val bars = client.klines(position.symbol, Timeframe.H1, OrderExecutor.PLAN_CANDLES)
    val price = bars.lastOrNull()?.close ?: return
    val info = symbols[position.symbol] ?: client.symbolInfo(position.symbol).also { symbols[position.symbol] = it }

    fun next(p: Position): Management? =
        (p.timeExit(clock()) ?: p.management?.decision(p, bars, clock(), rules().feeRoundTrip, info.tickSize))
            ?.takeIf { clock() >= (restUntil[p.id + it.key] ?: 0L) }
    val ended = LimitEntry.passed(position.side, position.stop, position.tp, price)
    val quiet = next(position) == null && !ended && positionId !in unsure
    if (quiet && clock() - comparedAt < OrderExecutor.COMPARE_MS) return
    account(client)
    comparedAt = clock()
    if (!answered(client, positionId)) return
    repeat(OrderExecutor.MAX_STEPS) {
        val current = held() ?: return
        val step = next(current) ?: return
        if (!take(client, contextId, current, step, info)) return
    }
}

/** Takes one step of a plan; false ends this look. */
internal suspend fun OrderExecutor.take(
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
                OrderExecutor.GONE -> {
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
                if (step !is Management.Stop) unsure[position.id] = OrderExecutor.Unsure(step, position, partOrderId(actionId), clock())
                return false
            }
            // The price ran back while the stop was on its way: nothing is wrong, unless that stop was all there was.
            if ((error as? BinanceError.Rejected)?.code == OrderExecutor.WOULD_TRIGGER) {
                return step.key == Management.GUARD && take(client, contextId, position, Management.Exit(ExitReason.STOP), info)
            }
            if (step.key == Management.GUARD && unguarded.add(position.id)) {
                notify(OrderEvent.StopFailed(position.id, error.message ?: "stop placement failed"))
            }
            error.message ?: "Binance request failed"
        }
    if (refusal != null) {
        audit("futures plan ${step.key} refused position=${position.id}")
        if (rest) restUntil[position.id + step.key] = clock() + OrderExecutor.REST_MS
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

internal fun OrderExecutor.planned(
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
internal fun OrderExecutor.restoreStop(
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

internal fun OrderExecutor.floorToStep(
    qty: Double,
    step: Double,
): Double =
    BigDecimal.valueOf(qty)
        .divide(BigDecimal.valueOf(step), 0, RoundingMode.DOWN)
        .multiply(BigDecimal.valueOf(step))
        .stripTrailingZeros()
        .toPlainString()
        .toDouble()
