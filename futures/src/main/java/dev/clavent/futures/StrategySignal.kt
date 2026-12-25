package dev.clavent.futures

/**
 * Offers a proven strategy's fresh trade to the user as a normal proposal: the same order gate, the same entry policy.
 * The entry is the price now, the stop and target are the strategy's. Null when the price already left them.
 */
suspend fun proposeSignal(
    f: Futures,
    strategy: Strategy,
    trade: StrategyTrade,
): Proposal? =
    f.client.withSnapshot { client, contextId ->
        if (strategy.status != StrategyStatus.PROVEN || trade.strategyId != strategy.id || !trade.open) return@withSnapshot null
        val price = client.markPrice(trade.symbol)
        if (LimitEntry.passed(trade.side, trade.stop, trade.target, price)) return@withSnapshot null
        val tick = client.symbolInfo(trade.symbol).tickSize
        val args =
            ProposalArgs(
                symbol = trade.symbol,
                side = trade.side,
                entry = price,
                stop = LimitEntry.toTick(trade.stop, tick),
                tp = LimitEntry.toTick(trade.target, tick),
                invalidation = LimitEntry.toTick(trade.stop, tick),
                setup = strategy.name,
                reasoning = strategy.how,
                drawings = emptyList(),
                lessonsUsed = emptyList(),
                source = Source.SCAN,
                waitMinutes = strategy.plan.waitMinutes,
            )
        fileProposal(
            f,
            client,
            args,
            contextId,
            strategy.id,
            maxHoldMs = strategy.plan.maxBars * strategy.plan.timeframe.millis,
            signalId = trade.id,
        ).proposal
    }
