package dev.clavent.futures

import kotlinx.coroutines.flow.MutableStateFlow

class Futures(
    val store: FuturesStore,
    val client: BinanceFutures,
    val sync: AccountSync,
    val executor: OrderExecutor,
    val rules: () -> RuleSet,
    val paperLimit: () -> Int,
    val onProposal: (Proposal) -> Unit,
    val clock: () -> Long,
    /** A proposal no longer waits for the user (its notice goes away). */
    val onProposalSettled: (String) -> Unit = {},
    /** The virtual portfolio: its limit and when it was last reset. */
    val paperStart: () -> Double = { PAPER_START_DEFAULT },
    val paperResetAt: () -> Long = { 0L },
    /** A stop-tighten or partial-close card waits for the user (A4): the app posts it as a notification. */
    val onStopAdvice: (String, Card.StopAdvice) -> Unit = { _, _ -> },
    /** ADR-0043: a close / take-profit / cancel card waits on the Futures screen. */
    val onActionAdvice: (String, Card.PositionAction) -> Unit = { _, _ -> },
) {
    val scanEntries = ScanEntries()
    val liquidations = LiquidationTape()
    var globalMarket: (Long) -> GlobalMarket? = { null }
    var recordMarket: (MarketReading) -> Unit = {}
    var marketHistory: (String, Timeframe) -> List<MarketReading> = { _, _ -> emptyList() }
    var publicMarket: BinanceFutures = client

    /** Opt-in for fresh scan and strategy proposals on this account only. */
    var autoEntryEnabled: (String) -> Boolean = { false }

    /** ADR-0128: one judge's answer to a prompt, without any tool; null when none came. Unwired, nobody says yes. */
    var askJudge: suspend (String) -> String? = { null }

    /** The language the judges give their reasons in. */
    var language: () -> String = { "en" }

    /** The scan interval in minutes, one of the settings the agent manages; the app wires the live value. */
    var scanIntervalMin: () -> Int = { SCAN_INTERVAL_DEFAULT }

    /** ADR-0079: the agent's own rule changes; the app wires the live settings and the notice. */
    var agentRules: () -> AgentRules = { error("agent rules are not wired") }

    /** ADR-0080: the agent's own strategies; the app wires the history and the notices. */
    var strategyLab: () -> StrategyLab = { error("strategy lab is not wired") }

    /** Coins a strategy is tested on when the agent names none. */
    var watchlist: () -> List<String> = { emptyList() }

    /** Why automatic scanning waits right now (4b); null = it runs. The scanner sets it each tick. */
    val scanPause = MutableStateFlow<ScanPause?>(null)

    /** ADR-0095: the report of each finished trading day, written from stored trades. */
    val dailyReports =
        DailyReports(store, clock, paperResetAt) { client.withSnapshot { c, id -> ReportAccount(id, c.isTestnet) } }

    fun paperPortfolio(contextId: String?): PaperPortfolio = PaperPortfolio.of(store.positions().filter { it.contextId == contextId }, paperStart(), paperResetAt(), rules().leverage)

    private companion object {
        const val PAPER_START_DEFAULT = 1_000.0
        const val SCAN_INTERVAL_DEFAULT = 60
    }
}
