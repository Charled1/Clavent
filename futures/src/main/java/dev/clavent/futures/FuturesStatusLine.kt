package dev.clavent.futures

/** The one-line summary at the top of the Futures screen. [tradesToday] is null while the account has not synced. */
data class FuturesStatus(
    val demo: Boolean,
    val tradesToday: Int?,
    val limit: Int,
    val paperOpen: Int,
)

fun futuresStatus(
    demo: Boolean,
    tradesToday: Int?,
    limit: Int,
    positions: List<Position>,
): FuturesStatus =
    FuturesStatus(
        demo = demo,
        tradesToday = tradesToday,
        limit = limit,
        paperOpen = positions.count { it.closedAt == null && it.pendingUntil == null && (it.kind == Kind.PAPER || it.kind == Kind.EXPERIMENT) },
    )
