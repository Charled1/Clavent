package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import java.util.UUID

internal data class ProposalArgs(
    val symbol: String,
    val side: Side,
    val entry: Double,
    val stop: Double,
    val tp: Double,
    val invalidation: Double,
    val setup: String,
    val reasoning: String,
    val drawings: List<Drawing>,
    val lessonsUsed: List<String>,
    val source: Source,
    val waitMinutes: Int,
    val management: PositionPlan? = null,
)

private fun FuturesTool.proposalArgs(
    args: JsonObject,
    usualPlan: PositionPlan? = null,
): ProposalArgs {
    val symbol = args.text("symbol", true)!!.trim().uppercase(Locale.ROOT)
    val setup = args.text("setup", true)!!.trim()
    val reasoning = args.text("reasoning", true)!!.trim()
    val source =
        args.text("source")?.uppercase(Locale.ROOT)?.let {
            runCatching { Source.valueOf(it) }.getOrNull() ?: throw ToolArgumentException("source must be CHAT or SCAN")
        } ?: Source.CHAT
    return ProposalArgs(
        symbol,
        args.side(),
        args.requiredNumber("entry"),
        args.requiredNumber("stop"),
        args.requiredNumber("tp"),
        args.requiredNumber("invalidation"),
        setup,
        reasoning,
        args.drawings(),
        args.stringList("lessons_used"),
        source,
        args.entryWait(),
        usualPlan ?: args.management(),
    )
}

internal fun fundingOf(
    client: BinanceFutures,
    symbol: String,
): Double? =
    try {
        client.fundingBps8h(symbol)
    } catch (_: BinanceError) {
        null
    }

/** The plan with what holding [side] has cost lately; the usual rate when that cannot be read. */
private fun PositionPlan.measured(
    client: BinanceFutures,
    symbol: String,
    side: Side,
): PositionPlan {
    val longsPay = fundingOf(client, symbol) ?: return this
    return copy(fundingBps8h = (if (side == Side.LONG) longsPay else -longsPay).coerceIn(0.0, 1000.0))
}

internal data class Prepared(
    val data: GateInputData,
    val account: AccountState,
    val gate: GateResult,
    val contextId: String,
    val expected: Expectation?,
)

private suspend fun prepareWithClient(
    f: Futures,
    args: ProposalArgs,
    mode: GateMode,
    rules: RuleSet,
    client: BinanceFutures,
    contextId: String,
): Prepared {
    val data = loadGateInputData(client, args.symbol, args.side, args.entry)
    val synced = AccountSync(client, f.store, f.rules, f.clock).sync()
    // A virtual trade is judged and sized against the virtual portfolio, not the real balance.
    val account = if (mode == GateMode.PAPER) synced.copy(equity = f.paperStart()) else synced
    val context =
        ProposalContext(
            symbol = args.symbol,
            side = args.side,
            setup = args.setup,
            atMs = f.clock(),
            indicators = data.indicators,
        )
    val (learnedBlocks, learnedWarnings) = LearnedRules.evaluate(f.store.rules().filter { it.contextId == contextId }, context)
    val expected = Expectation.forSetup(f.store.positions(), contextId, args.setup, args.side, f.paperResetAt())
    val gate =
        OrderGate.check(
            GateInput(
                args.symbol,
                args.side,
                data.entry,
                args.stop,
                args.tp,
                args.invalidation,
                data.trend4h,
                data.atr1h,
                data.atr3d,
                data.wickFor(args.side),
                data.btc24hPct,
                data.qtyStep,
                data.symbolInfo?.tickSize ?: 0.0,
                data.symbolInfo?.minNotional,
                data.symbolInfo?.trading ?: true,
                args.management,
                expected,
                if (mode == GateMode.REAL) SameBet.together(client, args.symbol, account.openBets.map { it.symbol }) else emptyMap(),
            ),
            account,
            rules,
            mode,
            f.clock(),
            learnedBlocks,
        ).let { it.copy(warnings = it.warnings + learnedWarnings) }
    return Prepared(data, account, gate, contextId, expected)
}

/**
 * The gate for the model: a plain summary line it can relay in one sentence, then one finding per line (Orion report
 * 2026-12-05 C2: `go=false blocks=R1: …; R7b: …` on one line was hard to relay), then `go=` for the record.
 */
internal fun gateText(gate: GateResult): String =
    buildList {
        if (gate.blocks.isEmpty()) {
            add("Allowed: no rule blocks this trade.")
        } else {
            val n = gate.blocks.size
            val rules = gate.blocks.joinToString(", ") { it.rule }
            add("Not allowed: $n ${if (n == 1) "rule blocks" else "rules block"} this trade ($rules). Tell the user in one sentence; the details are below.")
            gate.blocks.forEach { add("- ${it.rule}: ${it.text}") }
        }
        if (gate.warnings.isNotEmpty()) {
            add("Warnings:")
            gate.warnings.forEach { add("- ${it.rule}: ${it.text}") }
        }
        add("go=${gate.go}")
    }.joinToString("\n")

private fun openPaper(
    f: Futures,
    proposalId: String?,
    args: ProposalArgs,
    gate: GateResult,
    experiment: Experiment?,
    contextId: String?,
    reservationId: String,
    qtyStep: Double,
): Position? {
    val sizing = f.paperPortfolio(contextId).sizing(args.entry, args.stop, args.tp, f.rules(), qtyStep, args.management)
    val sourceProposal = proposalId?.let { f.store.proposal(it) }
    val position =
        Position(
            id = "paper-${UUID.randomUUID()}",
            kind = if (experiment == null) Kind.PAPER else Kind.EXPERIMENT,
            proposalId = proposalId,
            symbol = args.symbol,
            side = args.side,
            entry = args.entry,
            qty = sizing.qty,
            stop = args.stop,
            tp = args.tp,
            openedAt = f.clock(),
            lastCandleTime = f.clock(),
            pendingUntil = f.clock() + args.waitMinutes * 60_000L,
            management = args.management,
            invalidation = args.invalidation,
            experiment = experiment,
            setup = sourceProposal?.setup ?: args.setup,
            triggeredRules = (gate.blocks.map { it.rule } + gate.warnings.map { it.rule }).distinct(),
            contextId = contextId,
            margin = sizing.margin,
            portfolio = f.paperResetAt(),
        )
    if (!f.store.savePaperAnalysis(position, f.paperLimit(), reservationId)) return null
    f.store.appendJournal(
        JournalLine(
            id = "paper-${position.id}",
            at = f.clock(),
            event = JournalEvent.SYSTEM,
            kind = position.kind,
            text = "paper analysis opened",
            positionId = position.id,
            symbol = position.symbol,
            contextId = contextId,
        ),
    )
    return position
}

internal class FuturesProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_propose"
    override val description =
        """
        Create a futures proposal with drawings and reasoning. The app re-runs every R/H rule and learned restriction.
        invalidation is required. entry is the LIMIT price of the setup: choose wait_minutes (integer >= 11) for how long
        the unfilled entry stays valid. It is
        never filled at market, so write the level the setup needs, not the current price. CHAT always asks for approval.
        SCAN returns AWAITING_RANK for eligible ideas. The app selects the best one and four separate judges
        vote on it; three yes votes send a limit order. Do not resubmit a waiting idea or describe it as an order.
        management is yours to decide for every setup: after the fill the app follows it by itself, on the real account
        too, and asks nobody. At the first target the stop goes to break-even with fees and funding and a part is sold, at
        the second another part, then the stop trails. The rest closes when an hourly candle closes beyond invalidation,
        when the move weakens or when the time is up. Nothing in it can add risk. The app measures the funding itself.
        Risk and reward count commission and slippage, and the reward is what your management really keeps on the way to the
        target, not the full distance. The answer gives the expected range of earlier trades with the same setup name and
        side; keep setup names stable so evidence adds up. A setup whose whole range loses is refused for real money.
        source CHAT is normal; SCAN requires the scanner-provided analysis_id. Every setup with valid levels is also opened on paper
        by the app, blocked or not, while the virtual portfolio has room; do not call futures_paper_open for it.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf(
            "symbol", "side", "entry", "stop", "tp", "invalidation", "setup", "reasoning",
            "drawings", "lessons_used", "source", "wait_minutes", "management", "analysis_id",
        )
    override val inputSchema =
        schema(listOf("symbol", "side", "entry", "stop", "tp", "invalidation", "setup", "reasoning", "wait_minutes", "management")) {
            str("symbol")
            str("side")
            num("entry")
            num("stop")
            num("tp")
            num("invalidation")
            int("wait_minutes")
            managementSchema()
            str("setup")
            str("reasoning")
            putJsonObject("drawings") { put("type", "array") }
            strings("lessons_used")
            str("source")
            str("analysis_id")
        }

    override suspend fun run(args: JsonObject): ToolResult =
        f.client.withSnapshot { client, contextId ->
            val written = proposalArgs(args)
            val analysisId = args.text("analysis_id")?.takeIf { it.isNotBlank() }
            if (written.source == Source.SCAN && analysisId == null) {
                throw ToolArgumentException("source SCAN requires analysis_id from the scanner")
            }
            if (written.source == Source.CHAT && analysisId != null) {
                throw ToolArgumentException("analysis_id is only valid with source SCAN")
            }
            if (analysisId != null && !f.store.paperReservationValid(analysisId, contextId, f.clock())) {
                return@withSnapshot ToolResult("Paper analysis reservation is no longer available", Effect.FAILED)
            }
            val filed = fileProposal(f, client, written, contextId, analysisId = analysisId)
            val paperLine =
                when {
                    filed.paper != null -> "\npaper=${filed.paper.id}"
                    filed.paperFull -> "\npaper not opened: the virtual portfolio has no room; the user can reset it"
                    else -> "\npaper not opened: invalid levels, the price is already past the stop or target, or this coin and side already run on paper"
                }
            val state = if (filed.queued) "AWAITING_RANK" else filed.proposal.status.name
            ToolResult(
                "proposal=${filed.proposal.id} status=$state wait_minutes=${filed.proposal.waitMinutes}\n${gateText(filed.proposal.gate)}\n${expectedText(filed.proposal.expected)}$paperLine",
                Effect.CHANGED,
            )
        }
}

/** This account's real trades and those of the current virtual portfolio. */
internal fun Futures.ownTrades(contextId: String?): List<Position> {
    val portfolio = paperResetAt()
    return store.positions().filter { it.contextId == contextId && (it.kind == Kind.REAL || it.portfolio == portfolio) }
}

private fun expectedText(expected: Expectation?): String {
    if (expected == null) return "expected=unknown: fewer than ${Expectation.MIN_TRADES} closed trades of this setup and side; say so in your reasoning"
    return "expected=${two(expected.avgR)}R from ${expected.trades} trades, truly between ${two(expected.low)}R and ${two(expected.high)}R; name this range in your reasoning"
}

/** A stored proposal and its virtual trade; [paperFull] when the virtual portfolio had no room for one. */
internal class FiledProposal(
    val proposal: Proposal,
    val paper: Position?,
    val paperFull: Boolean,
    val queued: Boolean = false,
)

/**
 * The one way a setup becomes a proposal, from the agent or from a proven strategy: through every gate rule, stored
 * whatever the gate said, offered to the user only on a go, and followed on paper either way.
 */
internal suspend fun fileProposal(
    f: Futures,
    client: BinanceFutures,
    written: ProposalArgs,
    contextId: String,
    strategyId: String? = null,
    analysisId: String? = null,
    maxHoldMs: Long? = null,
    signalId: String? = null,
): FiledProposal {
    val tickSize = client.symbolInfo(written.symbol).tickSize
    val parsed = written.copy(entry = LimitEntry.toTick(written.entry, tickSize))
    val prepared = prepareWithClient(f, parsed, GateMode.REAL, f.rules(), client, contextId)
    val now = f.clock()
    val proposal =
        Proposal(
            id = "proposal-${UUID.randomUUID()}",
            source = parsed.source,
            symbol = parsed.symbol,
            side = parsed.side,
            entry = parsed.entry,
            stop = parsed.stop,
            tp = parsed.tp,
            invalidation = parsed.invalidation,
            setup = parsed.setup,
            reasoning = parsed.reasoning,
            drawings = parsed.drawings,
            indicators = prepared.data.indicators.mapKeys { "${it.key.first.name}:${it.key.second.name}" },
            lessonsUsed = parsed.lessonsUsed,
            createdAt = now,
            expiresAt = now + Proposal.VALID_FOR_MS,
            gate = prepared.gate,
            status = if (prepared.gate.go) ProposalStatus.OPEN else ProposalStatus.BLOCKED,
            contextId = contextId,
            strategyId = strategyId,
            maxHoldMs = maxHoldMs,
            signalId = signalId,
            waitMinutes = parsed.waitMinutes,
            management = parsed.management?.measured(client, parsed.symbol, parsed.side),
            expected = prepared.expected,
        )
    val deferred = analysisId != null && prepared.gate.go
    val saved = if (deferred) proposal.copy(status = ProposalStatus.SKIPPED) else proposal
    f.store.saveProposal(saved)
    if (prepared.gate.go && !deferred) {
        if (strategyId != null && f.autoEntryEnabled(contextId)) {
            f.executor.executeScan(proposal, client, f.autoEntryEnabled)
        }
        if (f.store.proposal(proposal.id)?.status == ProposalStatus.OPEN) f.onProposal(proposal)
    }
    val portfolio = f.paperPortfolio(contextId)
    val paper = if (portfolio.exhausted || priceRanThrough(client, parsed)) null else autoPaper(f, proposal, prepared, portfolio)
    if (paper != null && !prepared.gate.go && parsed.source == Source.SCAN && prepared.gate.countOnly) {
        f.store.saveProposal(proposal.copy(status = ProposalStatus.SKIPPED))
    }
    val queued = deferred && f.scanEntries.stage(analysisId!!, ScanOffer(saved, prepared.data.regime, f.autoEntryEnabled(contextId)))
    return FiledProposal(f.store.proposal(proposal.id) ?: saved, paper, portfolio.exhausted, queued)
}

/** The live price is past the stop or target: a trade opened at the limit price would close at once with a made-up result. */
private fun priceRanThrough(
    client: BinanceFutures,
    args: ProposalArgs,
): Boolean =
    try {
        LimitEntry.passed(args.side, args.stop, args.tp, client.markPrice(args.symbol))
    } catch (_: BinanceError) {
        false
    }

/** Findings that make a setup untradable rather than unwise. */
private val UNUSABLE_RULES = setOf("INPUT", "LEVEL", "SYMBOL", "PRICE", "RULE")

/** Follows a found setup on paper whatever the real gate said (user decision 2026-12-01), once per coin and side. */
private fun autoPaper(
    f: Futures,
    proposal: Proposal,
    prepared: Prepared,
    portfolio: PaperPortfolio,
): Position? {
    if (prepared.gate.blocks.any { it.rule in UNUSABLE_RULES }) return null
    val running =
        f.store.positions(Kind.PAPER, true).any {
            it.contextId == proposal.contextId && it.symbol == proposal.symbol && it.side == proposal.side && it.portfolio == f.paperResetAt()
        }
    if (running) return null
    val sizing = portfolio.sizing(proposal.entry, proposal.stop, proposal.tp, f.rules(), prepared.data.qtyStep, proposal.management)
    if (sizing.qty <= 0.0) return null
    val now = f.clock()
    val position =
        Position(
            id = "paper-${UUID.randomUUID()}",
            kind = Kind.PAPER,
            proposalId = proposal.id,
            symbol = proposal.symbol,
            side = proposal.side,
            entry = proposal.entry,
            qty = sizing.qty,
            stop = proposal.stop,
            tp = proposal.tp,
            openedAt = now,
            lastCandleTime = now,
            pendingUntil = now + proposal.waitMs,
            management = proposal.management,
            maxHoldMs = proposal.maxHoldMs,
            invalidation = proposal.invalidation,
            setup = proposal.setup,
            triggeredRules = (prepared.gate.blocks + prepared.gate.warnings).map { it.rule }.distinct(),
            contextId = proposal.contextId,
            margin = sizing.margin,
            portfolio = f.paperResetAt(),
            auto = true,
            ruleBlocked = prepared.gate.blocks.isNotEmpty() && !prepared.gate.countOnly,
        )
    f.store.savePosition(position)
    f.store.appendJournal(
        JournalLine(
            id = "paper-${position.id}",
            at = now,
            event = JournalEvent.SYSTEM,
            kind = Kind.PAPER,
            text = "paper trade opened for a found setup; real gate: ${prepared.gate.blocks.joinToString { it.rule }.ifEmpty { "go" }}",
            positionId = position.id,
            symbol = position.symbol,
            contextId = proposal.contextId,
        ),
    )
    return position
}

internal class FuturesPaperOpenTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_paper_open"
    override val description =
        """
        Choose wait_minutes (integer >= 11) for the unfilled limit. Open a PAPER position, or an EXPERIMENT position changing exactly one numeric RuleKey threshold.
        management as in futures_propose is required. For an experiment leave it out: the app then runs it by the plan of the
        newest normal virtual trade of the same setup, so that only the threshold differs. R6 cannot be tried.
        A trial counts at 30, 60 and 120 closed trades on both sides and wins only when the whole range of the difference
        is above zero; the app then puts the threshold in force by itself.
        The Istanbul-day paper analysis limit applies. No real order is sent and real counters are skipped.
        On this virtual layer the R rules (R1-R8b) only warn; input, account, H and learned rules still block.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf(
            "symbol", "side", "entry", "stop", "tp", "invalidation", "setup", "reasoning",
            "drawings", "lessons_used", "source", "wait_minutes", "management", "experiment_key", "experiment_value",
        )
    override val inputSchema =
        schema(listOf("symbol", "side", "entry", "stop", "tp", "invalidation", "setup", "reasoning", "wait_minutes")) {
            str("symbol")
            str("side")
            num("entry")
            num("stop")
            num("tp")
            num("invalidation")
            int("wait_minutes")
            managementSchema()
            str("setup")
            str("reasoning")
            putJsonObject("drawings") { put("type", "array") }
            strings("lessons_used")
            str("source")
            str("experiment_key")
            num("experiment_value")
        }

    /** The plan of the newest normal virtual trade of this setup, so that a trial leaves its trades the same way. */
    private fun usualPlan(
        contextId: String,
        args: JsonObject,
    ): PositionPlan? {
        val setup = args.text("setup")?.trim()
        return f.store.positions(Kind.PAPER)
            .filter { it.contextId == contextId && it.experiment == null && it.management != null && it.setup?.trim().equals(setup, true) }
            .maxByOrNull { it.openedAt }?.management
    }

    override suspend fun run(args: JsonObject): ToolResult =
        f.client.withSnapshot { client, contextId ->
            val key = args.text("experiment_key")?.uppercase(Locale.ROOT)
            val written = proposalArgs(args, usualPlan = if (key == null || "management" in args) null else usualPlan(contextId, args))
            val parsed = written.copy(management = written.management?.measured(client, written.symbol, written.side))
            val value = args.number("experiment_value")
            if ((key == null) != (value == null)) {
                throw ToolArgumentException(
                    "experiment_key and experiment_value must be provided together",
                )
            }
            val ruleKey =
                key?.let {
                    runCatching { RuleKey.valueOf(it) }.getOrNull() ?: throw ToolArgumentException("unknown experiment RuleKey")
                }
            if (ruleKey != null && !Trials.measurable(ruleKey)) {
                throw ToolArgumentException("$ruleKey cannot be tried: results are counted per unit of risk, so any risk looks the same")
            }
            val experiment = if (ruleKey != null && value != null) Experiment(ruleKey, value) else null
            if (f.paperPortfolio(contextId).exhausted) {
                return@withSnapshot ToolResult("The virtual portfolio has no room; the user can reset it", Effect.FAILED)
            }
            if (priceRanThrough(client, parsed)) {
                return@withSnapshot ToolResult("The price is already past the stop or target of this setup", Effect.FAILED)
            }
            val reservation =
                f.store.reservePaperAnalysis(contextId, f.clock(), f.paperLimit())
                    ?: return@withSnapshot ToolResult("Daily paper analysis limit reached (${f.paperLimit()})", Effect.FAILED)
            val rules = experiment?.let { f.rules().withValue(it.key, it.value) } ?: f.rules()
            val prepared = prepareWithClient(f, parsed, GateMode.PAPER, rules, client, contextId)
            if (!prepared.gate.go) {
                return@withSnapshot ToolResult(gateText(prepared.gate), Effect.FAILED)
            }
            val position =
                openPaper(f, null, parsed, prepared.gate, experiment, contextId, reservation, prepared.data.qtyStep)
                    ?: return@withSnapshot ToolResult("Paper analysis reservation is no longer available", Effect.FAILED)
            ToolResult("paperPosition=${position.id}\n${gateText(prepared.gate)}", Effect.CHANGED)
        }
}
