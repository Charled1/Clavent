package dev.clavent.futures

import dev.clavent.automation.RunResult
import kotlinx.coroutines.CancellationException
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.WeekFields
import java.util.UUID

class LearningLoop(
    private val store: FuturesStore,
    private val market: suspend (String) -> List<Candle>,
    private val run: suspend (String) -> RunResult,
    private val rules: () -> RuleSet,
    private val agentRules: AgentRules,
    private val clock: () -> Long,
    private val contextId: suspend () -> String? = { null },
    /** 1-minute candles of a symbol from a start time, so a waiting virtual limit fills only on a real touch (PaperEngine.fill). */
    private val minutes: suspend (String, Long) -> List<Candle> = { _, _ -> emptyList() },
    private val paperResetAt: () -> Long = { 0L },
    private val onPaperOpened: (Position) -> Unit = {},
    /** Whether the user decides about this real position on cards; not while the agent runs it by itself. */
    private val asks: (Position) -> Boolean = { true },
    /** What holding a symbol really cost since a time; null when unknown. */
    private val funding: suspend (String, Long) -> FundingRates? = { _, _ -> null },
) {
    private fun currentPortfolio(position: Position): Boolean = position.kind == Kind.REAL || position.portfolio == paperResetAt()

    suspend fun tick() {
        val now = clock()
        val currentRules = rules()
        val activeContext = contextId()
        val openPaper =
            store.positions(
                open = true,
            ).filter { it.kind != Kind.REAL && currentPortfolio(it) && (activeContext == null || it.contextId == activeContext) }
        val openReal = store.positions(Kind.REAL, true).filter { activeContext == null || it.contextId == activeContext }
        val symbols = (openPaper.map { it.symbol } + openReal.map { it.symbol }).distinct()
        val candles = mutableMapOf<String, List<Candle>>()
        for (symbol in symbols) {
            runCatching {
                market(symbol)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { candles[symbol] = it }
        }

        val waitingFrom =
            openPaper.filter { it.pendingUntil != null }.groupBy { it.symbol }
                .mapValues { (_, ps) -> ps.minOf { maxOf(it.openedAt, it.lastCandleTime) } }
        val minuteRows = mutableMapOf<String, List<Candle>>()
        for ((symbol, from) in waitingFrom) {
            runCatching {
                minutes(symbol, from - 60_000L)
            }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.let { minuteRows[symbol] = it }
        }
        for (position in openPaper) {
            val rows = candles[position.symbol].orEmpty()
            val entered = checkEntry(position, minuteRows[position.symbol], now)
            // Payments fall on full hours, so most looks have nothing to ask for.
            val since = PaperEngine.funded(entered).takeIf { it.pendingUntil == null && it.closedAt == null }?.fundedUntil
            val rates = since?.takeIf { it / HOUR_MS != now / HOUR_MS }?.let { funding(position.symbol, it) }
            val held = if (rates == null) entered else PaperEngine.funded(entered)
            val advanced = PaperEngine.advance(held, rows, currentRules.feeRoundTrip)
            val managed = PaperEngine.manage(advanced, rows, now, currentRules.feeRoundTrip)
            store.savePosition(if (rates == null && managed.closedAt == null) managed else PaperEngine.fund(held, managed, rates, now))
            if (position.kind == Kind.PAPER && position.pendingUntil != null && entered.pendingUntil == null && !entered.unfilled) {
                onPaperOpened(entered)
            }
        }

        val allProposals = createShadows(now, activeContext) // one proposals read, reused by promotion below
        requestNotes(now, activeContext)
        promoteLosingRules(activeContext, allProposals)
        adoptBetterThresholds(activeContext)
        runWeeklyReview(now, activeContext)
        createR9Advice(openReal, candles)
    }

    /** Advance one page per tick after a long absence. Re-read the last minute as it may still be forming. */
    private fun checkEntry(
        position: Position,
        minutes: List<Candle>?,
        now: Long,
    ): Position {
        if (position.pendingUntil == null || minutes == null) return position
        val last = minutes.maxOfOrNull { it.openTime } ?: return PaperEngine.fill(position, minutes, now)
        val covered = if (minutes.size >= 1000) minOf(now, last + 60_000L) else now
        val result = PaperEngine.fill(position, minutes, covered)
        if (result.pendingUntil == null || result.closedAt != null) return result
        return result.copy(lastCandleTime = maxOf(position.lastCandleTime, minOf(last, now)))
    }

    private fun createShadows(
        now: Long,
        contextId: String?,
    ): List<Proposal> {
        // A proposal already followed on paper needs no shadow.
        val existing = store.followedProposals()
        val allProposals = store.proposals(Int.MAX_VALUE)
        val proposals = allProposals.filter { contextId == null || it.contextId == contextId }
        for (proposal in proposals) {
            val expired = proposal.status == ProposalStatus.OPEN && now >= proposal.expiresAt
            if (proposal.id in existing) {
                if (expired) store.saveProposal(proposal.copy(status = ProposalStatus.EXPIRED))
                continue
            }
            if (expired) store.saveProposal(proposal.copy(status = ProposalStatus.EXPIRED))
            if (!MissedOpportunities.eligible(if (expired) proposal.copy(status = ProposalStatus.EXPIRED) else proposal)) continue
            if (proposal.createdAt < paperResetAt() || now < proposal.createdAt || now >= proposal.createdAt + proposal.waitMs) continue
            val shadow =
                Position(
                    id = "shadow-${UUID.randomUUID()}",
                    kind = Kind.SHADOW,
                    proposalId = proposal.id,
                    symbol = proposal.symbol,
                    side = proposal.side,
                    entry = proposal.entry,
                    qty = proposal.gate.sizing?.qty?.takeIf { it.isFinite() && it > 0 } ?: 1.0,
                    stop = proposal.stop,
                    tp = proposal.tp,
                    openedAt = proposal.createdAt,
                    lastCandleTime = proposal.createdAt,
                    contextId = proposal.contextId,
                    pendingUntil = proposal.createdAt + proposal.waitMs,
                    setup = proposal.setup,
                    management = proposal.management,
                    invalidation = proposal.invalidation,
                    maxHoldMs = proposal.maxHoldMs,
                    triggeredRules = proposal.gate.blocks.map { it.rule }.distinct(),
                    ruleBlocked = proposal.gate.blocks.isNotEmpty(),
                    portfolio = paperResetAt(),
                )
            store.savePosition(shadow)
        }
        return allProposals
    }

    private suspend fun requestNotes(
        now: Long,
        contextId: String?,
    ) {
        val pending =
            store.noteNeeded()
                .filter { it.hasReviewableOutcome() && currentPortfolio(it) && it.closedAt!! <= now }
                .filter { contextId == null || it.contextId == contextId }
                .sortedWith(compareByDescending<Position> { (it.pnl ?: 0.0) < 0.0 }.thenByDescending { it.closedAt })
                .take(5)
        if (pending.isEmpty()) return
        val trades =
            pending.joinToString("; ") {
                val gate = if (it.ruleBlocked) "realGateBlocked" else "realGateRaised"
                val rules = if (it.triggeredRules.isEmpty()) "" else " $gate=${it.triggeredRules.joinToString(",")}"
                val evidence = TradeReview.reviewEvidence(it, it.proposalId?.let(store::proposal))
                val cost =
                    TradeReview.paperGross(it)?.let { gross ->
                        " simulatedGrossUSDT=$gross simulatedCostsUSDT=${gross - it.pnl!!}"
                    }.orEmpty()
                "${it.id} (${it.kind} ${it.symbol} ${it.side} setup=${it.setup.orEmpty()} exit=${it.exitReason} pnl=${it.pnl} r=${it.r}$rules$cost$evidence)"
            }
        val result =
            try {
                run(
                    "Write futures_note for these closed trades, losses first. Separate observable facts from hypotheses. " +
                        "For each loss critique your plan, fill and management separately. Positive adverseEntryBps " +
                        "means a worse entry than planned. Check losses beyond one R and changed levels against evidence. " +
                        "State what you would keep or change and a falsifiable test. Mark missing evidence unknown. " +
                        "Assess the decision separately from the outcome. A win alone does not validate the process. " +
                        "Where simulated costs are provided, distinguish losses caused by costs from adverse moves. " +
                        "Compare net P/L with skipping (zero), without treating hindsight as a trading rule. " +
                        "Include one checkable condition for the next review and what would contradict the lesson. " +
                        "Do not invent causes, entry data or market conditions. Each lesson names the coin, " +
                        "what to repeat or avoid next time, includes summary (one short human sentence in " +
                        "the user's language), and, for every gate rule that fired, a structured " +
                        "gate_verdicts entry {rule, action WARN|BLOCK|NONE, verdict RIGHT|PARTIAL|WRONG} " +
                        "judging whether the rule was right; keep the matching tags too: $trades",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                RunResult(false, error.message ?: "scan run failed", null)
            }
        if (!result.ok) {
            store.appendJournal(
                JournalLine(
                    id = "note-run-failed-${UUID.randomUUID()}",
                    at = now,
                    event = JournalEvent.SYSTEM,
                    kind = pending.firstOrNull()?.kind ?: Kind.PAPER,
                    text = "note run requested",
                    contextId = contextId,
                ),
            )
            journalCache?.add("note run requested")
            journalCacheVersion = store.changes.value
            return
        }
        store.appendJournal(
            JournalLine(
                id = "note-run-${UUID.randomUUID()}",
                at = now,
                event = JournalEvent.SYSTEM,
                kind = pending.firstOrNull()?.kind ?: Kind.PAPER,
                text = "note run completed",
                contextId = contextId,
            ),
        )
        journalCache?.add("note run completed")
        journalCacheVersion = store.changes.value
    }

    /** A warning rule whose hits surely lose starts blocking ([Evidence]; ADR-0079: the app tells the user, who can undo it). */
    private fun promoteLosingRules(
        contextId: String?,
        allProposals: List<Proposal>,
    ) {
        // Reuses the proposals createShadows loaded: promotion reads gate warnings, which its writes never change.
        val byRule = proposalsByRule(allProposals, contextId)
        val allPositions = store.positions()
        for (rule in store.rules().filter { (contextId == null || it.contextId == contextId) && it.mode == RuleMode.WARN }) {
            if (wasRejected("promote", rule.id, contextId) || agentRules.wasUndone(rule.id, LearnedAction.TO_BLOCK)) continue
            // Hits from before the last mode change already had their say; counting them again would flip it back.
            val since = agentRules.ruleChangedAt(rule.id)
            val proposalIds = byRule[rule.id].orEmpty().toSet()
            val hits = promotionHits(allPositions, contextId, proposalIds).filter { it.openedAt >= since }
            val loses = Evidence.of(Stats.decisions(hits))?.takeIf { it.high < 0.0 } ?: continue
            agentRules.setMode(rule, RuleMode.BLOCK, reason = "", ChangeEvidence(loses.trades, loses.avg))
        }
    }

    /** Rule id to the proposals whose gate raised it, within [contextId]. */
    private fun proposalsByRule(
        allProposals: List<Proposal>,
        contextId: String?,
    ): Map<String, List<String>> =
        allProposals
            .filter { contextId == null || it.contextId == contextId }
            .flatMap { proposal -> proposal.gate.warnings.map { it.rule to proposal.id } }
            .groupBy({ it.first }, { it.second })

    /** Non-shadow trades of [proposalIds] within [contextId]: the promotion evidence pool. */
    private fun promotionHits(
        allPositions: List<Position>,
        contextId: String?,
        proposalIds: Set<String>,
    ): List<Position> =
        allPositions.filter {
            (contextId == null || it.contextId == contextId) &&
                currentPortfolio(it) && it.proposalId in proposalIds && it.kind != Kind.SHADOW
        }

    /** A threshold that surely did better in experiments than the one in force takes its place ([Trials]). */
    private fun adoptBetterThresholds(contextId: String?) {
        val own = store.positions().filter { currentPortfolio(it) && (contextId == null || it.contextId == contextId) }
        for (trial in Trials.of(own) { agentRules.changedAt(FuturesSetting.fromRuleKey(it)) }) {
            val verdict = trial.verdict as? Verdict.Better ?: continue
            val setting = FuturesSetting.fromRuleKey(trial.key)
            val inForce = rules().value(trial.key) == trial.value
            if (inForce || wasRejected("threshold", trial.key.name, contextId) || agentRules.wasUndone(setting)) continue
            agentRules.set(
                setting,
                FuturesSetting.canonicalNumber(trial.value),
                reason = "",
                evidence = ChangeEvidence(verdict.exp.trades, verdict.exp.avgR, verdict.normal.avgR),
            )
        }
    }

    private suspend fun runWeeklyReview(
        now: Long,
        contextId: String?,
    ) {
        val time = ZonedDateTime.ofInstant(Instant.ofEpochMilli(now), TradingDay.ZONE)
        if (time.dayOfWeek != DayOfWeek.SUNDAY || time.hour < 20) return
        val week = time.get(WeekFields.ISO.weekOfWeekBasedYear())
        val marker = "weekly review $contextId ${time.year}-W$week"
        if (marker in journalTexts) return
        val report = TradeReview.weekly(store.positions().filter(::currentPortfolio), now, contextId)
        val result =
            run(
                "Run the weekly futures review in the user’s language. Last 7 days by close time:\n$report\n" +
                    "Keep accounts separate. Report counts, exclusions, P/L, average R and peak-to-trough drawdown in R. " +
                    "Zero trades means no evidence. Flag sparse data and conflicting outcomes. Compare prior lessons " +
                    "with later comparable trades (followUp), without assuming causation. Separate facts from hypotheses. " +
                    "Then act on it: read futures_lessons, and where the evidence is clear change your settings and " +
                    "learned rules with futures_rule_propose; leave what has too few trades alone. No orders. " +
                    "End with one measurable check for next week.",
            )
        if (!result.ok) return
        store.appendJournal(
            JournalLine(
                id = "weekly-${UUID.randomUUID()}",
                at = now,
                event = JournalEvent.SYSTEM,
                kind = Kind.REAL,
                text = marker,
                contextId = contextId,
            ),
        )
        journalCache?.add(marker)
        journalCacheVersion = store.changes.value
    }

    private fun createR9Advice(
        positions: List<Position>,
        candles: Map<String, List<Candle>>,
    ) {
        val currentRules = rules()
        val cards = store.openCards()
        for (position in positions.filter { !it.followsPlan && asks(it) }) {
            val price = candles[position.symbol]?.lastOrNull()?.close ?: continue
            val favorableMove = if (position.side == Side.LONG) price - position.entry else position.entry - price
            val roi = favorableMove / position.entry * 100.0 * currentRules.leverage
            val pricePct = favorableMove / position.entry * 100.0
            if (roi >= currentRules.r9BreakevenRoi || pricePct >= currentRules.r9BreakevenPricePct) {
                val marker = "r9-breakeven:${position.id}"
                val exists =
                    cards.any {
                        it is Card.StopAdvice && it.positionId == position.id && it.newStop == position.entry && it.partialFraction == null
                    }
                if (!exists && marker !in journalTexts) {
                    store.saveCard(
                        Card.StopAdvice(
                            id = "stop-${UUID.randomUUID()}",
                            positionId = position.id,
                            newStop = position.entry,
                            partialFraction = null,
                            reason = "R9 breakeven threshold reached",
                            contextId = position.contextId,
                        ),
                    )
                    store.appendJournal(
                        JournalLine(
                            "$marker-${UUID.randomUUID()}",
                            clock(),
                            JournalEvent.SYSTEM,
                            Kind.REAL,
                            marker,
                            contextId = position.contextId,
                        ),
                    )
                    journalCache?.add(marker)
                    journalCacheVersion = store.changes.value
                }
            }
            if (roi >= currentRules.r9PartialRoi) {
                val marker = "r9-partial:${position.id}"
                val exists =
                    cards.any {
                        it is Card.StopAdvice && it.positionId == position.id && it.partialFraction != null
                    }
                if (!exists && marker !in journalTexts) {
                    store.saveCard(
                        Card.StopAdvice(
                            id = "partial-${UUID.randomUUID()}",
                            positionId = position.id,
                            newStop = null,
                            partialFraction = 0.5,
                            reason = "R9 partial-profit threshold reached",
                            contextId = position.contextId,
                        ),
                    )
                    store.appendJournal(
                        JournalLine(
                            "$marker-${UUID.randomUUID()}",
                            clock(),
                            JournalEvent.SYSTEM,
                            Kind.REAL,
                            marker,
                            contextId = position.contextId,
                        ),
                    )
                    journalCache?.add(marker)
                    journalCacheVersion = store.changes.value
                }
            }
        }
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }

    private fun wasRejected(
        kind: String,
        id: String,
        contextId: String?,
    ): Boolean = "card-rejected:$contextId:$kind:$id" in journalTexts

    /**
     * Journal texts seen so far, keyed to [FuturesStore.changes]: every save bumps that counter, so a tick
     * that changed nothing reuses the set instead of re-reading (and re-decoding) the whole journal. Lines
     * this loop appends mid-tick are folded into the set at each append site and re-key it, so reuse never
     * hides a line this process wrote. A changed counter always means a fresh read.
     */
    private var journalCache: MutableSet<String>? = null

    private var journalCacheVersion = Long.MIN_VALUE

    private val journalTexts: MutableSet<String>
        get() {
            val version = store.changes.value
            journalCache?.let { if (journalCacheVersion == version) return it }
            val fresh = store.journal(Int.MAX_VALUE).map { it.text }.toMutableSet()
            journalCache = fresh
            journalCacheVersion = store.changes.value
            return fresh
        }
}
