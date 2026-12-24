package dev.clavent.futures

/**
 * The Vadeli Kokpit (user pick 2026-11-29, reports/vadeli-kokpit2.html), pure parts: the radar (how far each coin got
 * through the scanner's filter), the timeline (real events, quiet scans folded), the price bar, the thesis checks, the
 * daily risk fuel and the virtual scorecard. Display only: nothing here decides or places a trade.
 */
object Cockpit {
    /** 0 no data · 1 trend/BTC dropped it · 2 EMA/ATR dropped it · 3 candidate without a trade · 4 proposed or paper. */
    fun stage(outcome: ScanOutcome): Int =
        when (outcome) {
            ScanOutcome.NO_DATA, ScanOutcome.LIMIT -> 0
            ScanOutcome.TREND_FLAT, ScanOutcome.BTC_DOWN -> 1
            ScanOutcome.FAR_FROM_EMA, ScanOutcome.NO_ATR, ScanOutcome.BAD_EMA -> 2
            ScanOutcome.NO_SETUP, ScanOutcome.BLOCKED, ScanOutcome.FAILED -> 3
            ScanOutcome.PROPOSED, ScanOutcome.PAPER -> 4
        }

    data class Funnel(
        val total: Int,
        val trend: Int,
        val candidates: Int,
        val proposals: Int,
    )

    private fun coins(details: List<ScanCoin>) = details.filter { it.outcome != ScanOutcome.LIMIT }

    fun funnel(details: List<ScanCoin>): Funnel {
        val c = coins(details)
        return Funnel(c.size, c.count { stage(it.outcome) >= 2 }, c.count { stage(it.outcome) >= 3 }, c.count { stage(it.outcome) >= 4 })
    }

    /** The coins of one scan, closest to a trade first. */
    fun grid(details: List<ScanCoin>): List<ScanCoin> = coins(details).sortedByDescending { stage(it.outcome) }

    sealed interface Event {
        val at: Long

        data class Suggested(val proposal: Proposal) : Event {
            override val at get() = proposal.createdAt
        }

        data class Opened(val position: Position) : Event {
            override val at get() = position.openedAt
        }

        data class Closed(val position: Position) : Event {
            override val at get() = position.closedAt ?: position.openedAt
        }

        data class ScanHit(val scan: FeedItem.Scan) : Event {
            override val at get() = scan.at
        }

        /** [count] scans in a row that found no candidate. */
        data class Quiet(val count: Int, override val at: Long) : Event
    }

    /** Newest first; a run of scans without a candidate folds into one [Event.Quiet]. */
    fun timeline(
        scans: List<FeedItem.Scan>,
        proposals: List<Proposal>,
        positions: List<Position>,
    ): List<Event> {
        val raw =
            scans.map { if (it.candidates > 0) Event.ScanHit(it) else Event.Quiet(1, it.at) } +
                proposals.map { Event.Suggested(it) } +
                positions.map { Event.Opened(it) } +
                positions.filter { it.closedAt != null }.map { Event.Closed(it) }
        val out = mutableListOf<Event>()
        for (e in raw.sortedWith(compareByDescending<Event> { it.at }.thenBy { if (it is Event.Closed) 0 else 1 })) {
            val last = out.lastOrNull()
            if (e is Event.Quiet && last is Event.Quiet) out[out.lastIndex] = last.copy(count = last.count + 1) else out += e
        }
        return out
    }

    /** Where [price] sits between stop (0) and take profit (1), clamped. */
    fun barFraction(
        side: Side,
        stop: Double,
        tp: Double,
        price: Double,
    ): Double {
        val span = tp - stop
        if (span == 0.0) return 0.5
        // A short has stop above and target below: the same ratio works for both sides.
        return ((price - stop) / span).coerceIn(0.0, 1.0)
    }

    enum class Check { TREND, BTC }

    /** [flags]: what the latest scan says about the trade's reasons; [roomPct]: distance to the invalidation level. */
    data class Thesis(
        val flags: List<Pair<Check, Boolean>>,
        val roomPct: Double?,
    )

    fun thesis(
        side: Side,
        latest: ScanCoin?,
        price: Double?,
        invalidation: Double?,
    ): Thesis {
        val flags =
            when {
                latest == null || latest.outcome == ScanOutcome.NO_DATA || latest.outcome == ScanOutcome.LIMIT -> emptyList()
                else -> listOf(Check.TREND to (latest.outcome != ScanOutcome.TREND_FLAT), Check.BTC to (latest.outcome != ScanOutcome.BTC_DOWN))
            }
        val room =
            if (price == null || invalidation == null || price <= 0.0) {
                null
            } else if (side == Side.LONG) {
                (price - invalidation) / price * 100.0
            } else {
                (invalidation - price) / price * 100.0
            }
        return Thesis(flags, room)
    }

    /** Whole minutes to the next scan, 0 when it is due; null before the first scan. */
    fun nextScanMinutes(
        lastScanAt: Long?,
        intervalMin: Int,
        now: Long,
    ): Int? {
        lastScanAt ?: return null
        val left = lastScanAt + intervalMin * 60_000L - now
        return if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
    }
}
