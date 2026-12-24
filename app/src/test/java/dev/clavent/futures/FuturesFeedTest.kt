package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Test

class FuturesFeedTest {
    private val now = 1_800_000_000_000L

    private val baseProposal =
        Proposal(
            "p", Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 94.0, "trend", "reason",
            emptyList(), emptyMap(), emptyList(), now, now + 60_000,
            GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.OPEN,
        )

    private val basePosition =
        Position("pos", Kind.PAPER, null, "ETHUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, now, now)

    private fun proposal(
        id: String,
        at: Long,
        symbol: String = "BTCUSDT",
        status: ProposalStatus = ProposalStatus.OPEN,
        contextId: String? = null,
    ) = baseProposal.copy(id = id, createdAt = at, symbol = symbol, status = status, contextId = contextId)

    private fun position(
        id: String,
        at: Long,
        symbol: String = "ETHUSDT",
        closedAt: Long? = null,
    ) = basePosition.copy(id = id, openedAt = at, symbol = symbol, closedAt = closedAt)

    private fun scan(
        at: Long,
        scanned: Int,
        candidates: Int,
    ) = JournalLine(
        "${ScanSummary.PREFIX}$at",
        at,
        JournalEvent.SYSTEM,
        Kind.PAPER,
        "scan-summary scanned=$scanned candidates=$candidates",
    )

    @Test fun orderedOldestFirst() {
        val feed = futuresFeed(listOf(proposal("p", 30)), listOf(position("x", 10)), listOf(scan(20, 20, 1)), null)
        assertEquals(listOf(10L, 20L, 30L), feed.map { it.at })
        assertEquals(FeedItem.Scan(20, 20, 1, "${ScanSummary.PREFIX}20"), feed[1])
    }

    @Test fun limitKeepsNewest() {
        val feed = futuresFeed((1..5).map { proposal("p$it", it.toLong(), status = ProposalStatus.SKIPPED) }, emptyList(), emptyList(), null, limit = 2)
        assertEquals(listOf(4L, 5L), feed.map { it.at })
    }

    @Test fun closedPositionsExcluded() {
        val feed = futuresFeed(emptyList(), listOf(position("open", 1), position("shut", 2, closedAt = 3)), emptyList(), null)
        assertEquals(listOf("open"), feed.map { (it as FeedItem.PositionItem).position.id })
    }

    @Test fun otherContextExcluded() {
        val feed = futuresFeed(listOf(proposal("a", 1, contextId = "A"), proposal("b", 2, contextId = "B")), emptyList(), emptyList(), "A")
        assertEquals(listOf("a"), feed.map { (it as FeedItem.ProposalItem).proposal.id })
    }

    @Test fun onlySummaryJournalLinesBecomeScanItems() {
        val other = JournalLine("scan-unknown-1", 5, JournalEvent.SYSTEM, Kind.PAPER, "unknown symbol skipped: X")
        val feed = futuresFeed(emptyList(), emptyList(), listOf(other, scan(6, 3, 0)), null)
        assertEquals(listOf<FeedItem>(FeedItem.Scan(6, 3, 0, "${ScanSummary.PREFIX}6")), feed)
    }

    @Test fun activeSymbolsFromOpenProposalAndPosition() {
        val symbols =
            activeSymbols(
                listOf(proposal("a", 1, "SOLUSDT"), proposal("b", 2, "XRPUSDT", ProposalStatus.SKIPPED)),
                listOf(position("x", 1, "ETHUSDT"), position("y", 1, "DOGEUSDT", closedAt = 2)),
            )
        assertEquals(setOf("SOLUSDT", "ETHUSDT"), symbols)
    }

    private fun scanLine(
        id: String,
        at: Long,
    ) = JournalLine(id, at, JournalEvent.SYSTEM, Kind.PAPER, "scan-summary scanned=3 candidates=1")

    @Test fun openProposalKeptBeyondLimit() {
        val old = proposal("old", now - 10_000)
        val scans = (1..3).map { scanLine(ScanSummary.PREFIX + it, now + it) }
        val feed = futuresFeed(listOf(old), emptyList(), scans, null, limit = 2)
        assertEquals(true, feed.any { it is FeedItem.ProposalItem && it.proposal.id == "old" })
    }

    @Test fun scanItemCarriesLineId() {
        val feed = futuresFeed(emptyList(), emptyList(), listOf(scanLine(ScanSummary.PREFIX + "a", now)), null)
        assertEquals(ScanSummary.PREFIX + "a", (feed.single() as FeedItem.Scan).id)
    }
}
