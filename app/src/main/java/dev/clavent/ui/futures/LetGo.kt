package dev.clavent.ui.futures

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.futures.Council
import dev.clavent.futures.FeedItem
import dev.clavent.futures.OpportunityScore
import dev.clavent.futures.Proposal
import dev.clavent.futures.RankReason
import dev.clavent.futures.Seat
import dev.clavent.futures.Source

/** Why an idea never became a real trade. */
internal enum class LetGo { RULE, USER, EVIDENCE, TREND, DEPTH, EDGE, LOWER, VOTES, CHANGED, UNRANKED }

internal class WhyLetGo(val reason: LetGo, val samples: Int = 0, val yes: Int = 0)

/** A look over every coin takes minutes; an idea older than this belongs to another one. */
private const val ONE_SCAN_MS = 60 * 60_000L

/**
 * An idea of the agent's own scan is saved as skipped until the ranking picks one of them (ADR-0092), so the status alone
 * does not say that the user skipped it: only what was put to the user can be.
 */
internal fun whyLetGo(
    p: Proposal,
    scans: List<FeedItem.Scan>,
): WhyLetGo {
    if (!p.gate.go && p.gate.blocks.isNotEmpty()) return WhyLetGo(LetGo.RULE)
    if (p.source != Source.SCAN || p.strategyId != null) return WhyLetGo(LetGo.USER)
    val rank =
        scans.filter { p.createdAt - it.at in 0..ONE_SCAN_MS }.sortedByDescending { it.at }
            .firstNotNullOfOrNull { scan -> scan.details.firstOrNull { it.symbol == p.symbol }?.ranking }
            ?: return WhyLetGo(LetGo.UNRANKED)
    val reason =
        when (rank.reason) {
            RankReason.SELECTED -> LetGo.USER
            RankReason.SAMPLE -> LetGo.EVIDENCE
            RankReason.REGIME -> LetGo.TREND
            RankReason.DEPTH -> LetGo.DEPTH
            RankReason.EDGE -> LetGo.EDGE
            RankReason.LOWER -> LetGo.LOWER
            RankReason.VOTED_DOWN -> LetGo.VOTES
            RankReason.EXPIRED, RankReason.INACTIVE -> LetGo.CHANGED
        }
    return WhyLetGo(reason, rank.samples, rank.yes ?: 0)
}

@Composable
internal fun letGoWords(
    p: Proposal,
    scans: List<FeedItem.Scan>,
): String {
    val why = whyLetGo(p, scans)
    return when (why.reason) {
        LetGo.RULE -> findingText(LocalContext.current, p.gate.blocks.first())
        LetGo.USER -> stringResource(R.string.vd_ev_skipped)
        LetGo.EVIDENCE -> stringResource(R.string.vd_ev_evidence, why.samples, OpportunityScore.ENOUGH)
        LetGo.TREND -> stringResource(R.string.vd_ev_trend)
        LetGo.DEPTH -> stringResource(R.string.vd_ev_depth)
        LetGo.EDGE -> stringResource(R.string.vd_ev_edge)
        LetGo.LOWER -> stringResource(R.string.vd_ev_lower)
        LetGo.VOTES -> stringResource(R.string.vd_ev_votes, Seat.entries.size, why.yes, Council.NEED)
        LetGo.CHANGED -> stringResource(R.string.vd_ev_changed)
        LetGo.UNRANKED -> stringResource(R.string.vd_ev_unranked)
    }
}
