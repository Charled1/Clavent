package dev.clavent.futures

/** One bubble in the Vadeli feed, ordered by [at]. */
sealed interface FeedItem {
    val at: Long

    data class Scan(
        override val at: Long,
        val scanned: Int,
        val candidates: Int,
        val id: String,
        val details: List<ScanCoin> = emptyList(),
    ) : FeedItem

    data class ProposalItem(val proposal: Proposal) : FeedItem {
        override val at: Long get() = proposal.createdAt
    }

    data class PositionItem(val position: Position) : FeedItem {
        override val at: Long get() = position.openedAt
    }
}

/**
 * Scan summaries, proposals and open positions, oldest first like a chat. Open proposals and open positions are always
 * kept (a notification may point at one); the rest is trimmed to the newest [limit].
 */
fun futuresFeed(
    proposals: List<Proposal>,
    positions: List<Position>,
    journal: List<JournalLine>,
    contextId: String?,
    limit: Int = 30,
): List<FeedItem> {
    fun inContext(id: String?) = contextId == null || id == contextId
    val items =
        journal.filter { inContext(it.contextId) }.mapNotNull { line ->
            ScanSummary.parse(line)?.let { (scanned, candidates) -> FeedItem.Scan(line.at, scanned, candidates, line.id, ScanSummary.details(line).orEmpty()) }
        } +
            proposals.filter { inContext(it.contextId) }.map { FeedItem.ProposalItem(it) } +
            positions.filter { it.closedAt == null && inContext(it.contextId) }.map { FeedItem.PositionItem(it) }
    val pinned = items.filter { (it is FeedItem.ProposalItem && it.proposal.status == ProposalStatus.OPEN) || it is FeedItem.PositionItem }
    val rest = (items - pinned.toSet()).sortedBy { it.at }.takeLast(limit)
    return (pinned + rest).sortedBy { it.at }
}

/** Symbols that get a dot in the Top 20 strip: an open proposal or an open position. */
fun activeSymbols(
    proposals: List<Proposal>,
    positions: List<Position>,
): Set<String> =
    proposals.filter { it.status == ProposalStatus.OPEN || it.status == ProposalStatus.PENDING }.map { it.symbol }.toSet() +
        positions.filter { it.closedAt == null }.map { it.symbol }
