package dev.clavent.ui.futures

import dev.clavent.futures.FeedItem
import dev.clavent.futures.Finding
import dev.clavent.futures.GateSnapshot
import dev.clavent.futures.OpportunityScore
import dev.clavent.futures.Proposal
import dev.clavent.futures.ProposalStatus
import dev.clavent.futures.RankReason
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.ScanOutcome
import dev.clavent.futures.Side
import dev.clavent.futures.Source
import org.junit.Assert.assertEquals
import org.junit.Test

/** "You skipped it" is only said when the user did; an idea of the agent's own scan says what stopped it. */
class LetGoTest {
    private val at = 1_800_000_000_000L

    private fun idea(
        source: Source = Source.SCAN,
        gate: GateSnapshot = GateSnapshot(true, emptyList(), emptyList(), emptyList(), null),
        strategy: String? = null,
    ) = Proposal(
        "p", source, "DOGEUSDT", Side.LONG, 1.0, 0.9, 1.2, 0.9, "kırılım", "", emptyList(), emptyMap(), emptyList(), at, at + 1, gate,
        ProposalStatus.SKIPPED, strategyId = strategy,
    )

    private fun scan(
        reason: RankReason?,
        started: Long = at - 60_000,
        symbol: String = "DOGEUSDT",
        samples: Int = 0,
    ) = FeedItem.Scan(started, 40, 1, "s$started", listOf(ScanCoin(symbol, ScanOutcome.PAPER, ranking = reason?.let { OpportunityScore(it, samples) })))

    private fun why(
        reason: RankReason?,
        p: Proposal = idea(),
    ) = whyLetGo(p, listOf(scan(reason))).reason

    @Test fun `the ranking of its own scan is the reason`() {
        assertEquals(LetGo.EVIDENCE, why(RankReason.SAMPLE))
        assertEquals(LetGo.TREND, why(RankReason.REGIME))
        assertEquals(LetGo.DEPTH, why(RankReason.DEPTH))
        assertEquals(LetGo.EDGE, why(RankReason.EDGE))
        assertEquals(LetGo.LOWER, why(RankReason.LOWER))
        assertEquals(LetGo.VOTES, why(RankReason.VOTED_DOWN))
        assertEquals(LetGo.CHANGED, why(RankReason.EXPIRED))
        assertEquals(LetGo.CHANGED, why(RankReason.INACTIVE))
    }

    @Test fun `only an idea that was put to the user can be skipped by the user`() {
        assertEquals(LetGo.USER, why(RankReason.SELECTED))
        assertEquals(LetGo.USER, whyLetGo(idea(Source.CHAT), emptyList()).reason)
        assertEquals(LetGo.USER, whyLetGo(idea(strategy = "s1"), emptyList()).reason)
        assertEquals(LetGo.UNRANKED, why(null))
        assertEquals(LetGo.UNRANKED, whyLetGo(idea(), emptyList()).reason)
    }

    @Test fun `a rule that closed the gate comes first`() {
        val closed = GateSnapshot(false, listOf(Finding("H1", "full")), emptyList(), emptyList(), null)
        assertEquals(LetGo.RULE, why(RankReason.SAMPLE, idea(gate = closed)))
    }

    @Test fun `the scan it came from is asked and no other`() {
        val scans =
            listOf(
                scan(RankReason.EDGE, started = at - 3 * 3_600_000),
                scan(RankReason.SAMPLE, started = at - 120_000, samples = 4),
                scan(RankReason.DEPTH, started = at - 60_000, symbol = "SOLUSDT"),
                scan(RankReason.LOWER, started = at + 600_000),
            )
        val found = whyLetGo(idea(), scans)
        assertEquals(LetGo.EVIDENCE, found.reason)
        assertEquals(4, found.samples)
        assertEquals(LetGo.UNRANKED, whyLetGo(idea(), scans.take(1)).reason)
    }
}
