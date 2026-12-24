package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import java.util.UUID

val FUTURES_TOOLS: Set<String> =
    setOf(
        "mcp__phone__market_data",
        "mcp__phone__futures_lab",
        "mcp__phone__futures_strategy",
        "mcp__phone__futures_account",
        "mcp__phone__futures_paper_list",
        "mcp__phone__futures_position_detail",
        "mcp__phone__futures_history",
        "mcp__phone__futures_propose",
        "mcp__phone__futures_paper_open",
        "mcp__phone__futures_note",
        "mcp__phone__futures_rule_propose",
        "mcp__phone__futures_lessons",
        "mcp__phone__futures_daily_report",
        "mcp__phone__futures_stop_propose",
        "mcp__phone__futures_action_propose",
    )

/**
 * A scan already owns one analysis reservation; its result must use futures_propose, not open a second paper analysis. It
 * looks at one coin, so it does not spend a strategy exam either; the workshop has its own run for that.
 */
val FUTURES_SCAN_TOOLS: Set<String> = FUTURES_TOOLS - "mcp__phone__futures_paper_open" - "mcp__phone__futures_strategy"

fun futuresTools(f: Futures): List<PhoneTool> =
    listOf(
        MarketDataTool(f),
        FuturesLabTool(f),
        FuturesStrategyTool(f),
        FuturesAccountTool(f),
        FuturesProposeTool(f),
        FuturesPaperOpenTool(f),
        FuturesNoteTool(f),
        FuturesRuleProposeTool(f),
        FuturesLessonsTool(f),
        FuturesDailyReportTool(f),
        FuturesStopProposeTool(f),
        FuturesActionProposeTool(f),
    ) + futuresPaperTools(f)

internal abstract class FuturesTool(
    protected val f: Futures,
) : PhoneTool {
    override val needsUnlock = false
    override val group = "futures"
    protected abstract val allowed: Set<String>

    protected abstract suspend fun run(args: JsonObject): ToolResult

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val unknown = args.keys - allowed
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown field(s): ${unknown.joinToString()}")
        return try {
            withContext(Dispatchers.IO) { run(args) }
        } catch (error: BinanceError) {
            ToolResult(untrusted("binance", "Binance request failed: ${error.message}"), Effect.FAILED)
        }
    }

    protected fun schema(
        required: List<String>,
        props: JsonObjectBuilder.() -> Unit,
    ) = buildJsonObject {
        put("type", "object")
        putJsonObject("properties", props)
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
        put("additionalProperties", false)
    }

    protected fun JsonObjectBuilder.str(name: String) = putJsonObject(name) { put("type", "string") }

    protected fun JsonObjectBuilder.num(name: String) = putJsonObject(name) { put("type", "number") }

    protected fun JsonObjectBuilder.managementSchema() {
        put("management", schema(PLAN_FIELDS.keys.toList()) {
            for ((name, meaning) in PLAN_FIELDS) {
                putJsonObject(name) {
                    put("type", if (name in PLAN_WHOLE) "integer" else "number")
                    put("description", meaning)
                }
            }
        })
    }

    /** The agent always decides how the trade is run; what holding it costs is measured, not guessed. */
    internal fun JsonObject.management(): PositionPlan {
        val given =
            this["management"] as? JsonObject
                ?: throw ToolArgumentException("management is required: decide ${PLAN_FIELDS.keys.joinToString()} for this setup")
        val unknown = given.keys - PLAN_FIELDS.keys
        if (unknown.isNotEmpty()) throw ToolArgumentException("unknown management field(s): ${unknown.joinToString()}")

        fun whole(name: String) = given.int(name) ?: throw ToolArgumentException("management needs $name")

        fun number(name: String) = given.number(name) ?: throw ToolArgumentException("management needs $name")
        return try {
            PositionPlan(
                first = number("first"),
                second = number("second"),
                trim = number("trim"),
                trailAtr = number("trail_atr"),
                weakCloses = whole("weak_closes"),
                holdMinutes = whole("hold_minutes"),
            )
        } catch (error: ToolArgumentException) {
            throw error
        } catch (error: IllegalArgumentException) {
            throw ToolArgumentException("management: ${error.message}")
        }
    }

    protected fun JsonObjectBuilder.int(name: String) = putJsonObject(name) { put("type", "integer") }

    protected fun JsonObjectBuilder.strings(name: String) =
        putJsonObject(name) {
            put("type", "array")
            putJsonObject("items") { put("type", "string") }
        }

    internal fun JsonObject.text(
        name: String,
        required: Boolean = false,
    ): String? =
        when (val value = this[name]) {
            null -> if (required) throw ToolArgumentException("$name is required") else null
            else ->
                (value as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                    ?: throw ToolArgumentException("$name must be a string")
        }

    internal fun JsonObject.number(name: String): Double? =
        when (val value = this[name]) {
            null -> null
            else -> (value as? JsonPrimitive)?.doubleOrNull ?: throw ToolArgumentException("$name must be a number")
        }

    internal fun JsonObject.requiredNumber(name: String): Double = number(name) ?: throw ToolArgumentException("$name is required")

    internal fun JsonObject.flag(name: String): Boolean =
        when (val value = this[name]) {
            null -> false
            else ->
                (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                    ?: throw ToolArgumentException("$name must be true or false")
        }

    internal fun JsonObject.entryWait(): Int =
        int("wait_minutes")?.takeIf { it >= LimitEntry.MIN_WAIT_MINUTES }
            ?: throw ToolArgumentException("choose wait_minutes for this setup, at least 11 whole minutes")

    internal fun JsonObject.int(name: String): Int? =
        when (val value = this[name]) {
            null -> null
            else ->
                (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                    ?: throw ToolArgumentException("$name must be an integer")
        }

    internal fun JsonObject.stringList(name: String): List<String> =
        when (val value = this[name]) {
            null -> emptyList()
            else ->
                (value as? JsonArray)?.map {
                    it.jsonPrimitive.contentOrNull ?: throw ToolArgumentException("$name must contain strings")
                } ?: throw ToolArgumentException("$name must be an array")
        }

    internal fun JsonObject.side(): Side =
        text("side", true)?.uppercase(Locale.ROOT)?.let {
            runCatching { Side.valueOf(it) }.getOrNull() ?: throw ToolArgumentException("side must be LONG or SHORT")
        } ?: error("unreachable")

    internal fun JsonObject.drawings(): List<Drawing> =
        when (val value = this["drawings"]) {
            null -> emptyList()
            else ->
                (value as? JsonArray)?.map { element ->
                    val obj = element.jsonObject
                    val type =
                        obj.text("type", true)?.uppercase(Locale.ROOT)?.let {
                            runCatching { DrawingType.valueOf(it) }.getOrNull()
                                ?: throw ToolArgumentException("unknown drawing type")
                        } ?: error("unreachable")
                    val points =
                        obj["points"]?.jsonArray?.map { pointElement ->
                            val point = pointElement.jsonObject
                            val time =
                                point["time"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                                    ?: point["t"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                                    ?: throw ToolArgumentException("drawing point time is required")
                            val price =
                                point["price"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()
                                    ?: throw ToolArgumentException("drawing point price is required")
                            time to price
                        } ?: emptyList()
                    Drawing(type, points, obj.text("label").orEmpty())
                } ?: throw ToolArgumentException("drawings must be an array")
        }
}

/** What the agent decides about running a trade; each limit is [PositionPlan]'s own. */
private val PLAN_FIELDS =
    mapOf(
        "first" to "First partial target as a fraction of the way from entry to tp, above 0.",
        "second" to "Second partial target, above first and below 1.",
        "trim" to "Part of what is left that is sold at each of the two, 0.1..0.8.",
        "trail_atr" to "How far the stop then follows the price, in hourly ATRs, 0.5..6.",
        "weak_closes" to "Hourly closes in a row against the trade that end it while it is in profit, 2..24.",
        "hold_minutes" to "Longest time in the trade after the fill; then the rest is closed.",
    )
private val PLAN_WHOLE = setOf("weak_closes", "hold_minutes")

private class MarketDataTool(f: Futures) : FuturesTool(f) {
    override val name = "market_data"
    override val description =
        """
        Read Binance USD-M candles, mark price, BTC 24h change, recent funding and EMA/RSI/MACD/ATR indicators for one
        symbol. fundingBps8h above zero means longs pay shorts that many hundredths of a percent every eight hours.
        Set intelligence=true for a live public market snapshot. OI is contracts in base units, imbalance10 is
        (bid-ask)/(bid+ask) by top ten quote depth. cvd20 excludes the forming bar. SELL liquidations close longs.
        Liquidations are incomplete samples over observedMs. null is missing, never neutral. Global stats are CoinPaprika.
        tf is M15, H1, H4 or D1; limit is 1..500. External market data is returned as untrusted data.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("symbol", "tf", "limit", "intelligence", "analysis_id")
    override val inputSchema =
        schema(listOf("symbol")) {
            str("symbol")
            str("tf")
            int("limit")
            putJsonObject("intelligence") { put("type", "boolean") }
            str("analysis_id")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val symbol = args.text("symbol", true)!!.trim().uppercase(Locale.ROOT)
        val tf =
            args.text("tf")?.uppercase(Locale.ROOT)?.let {
                runCatching { Timeframe.valueOf(it) }.getOrNull() ?: throw ToolArgumentException("tf must be M15, H1, H4 or D1")
            } ?: Timeframe.H1
        val limit = args.int("limit") ?: 100
        if (limit !in 1..500) throw ToolArgumentException("limit must be between 1 and 500")
        val detailed = args.flag("intelligence")
        if (detailed && !Regex("[A-Z0-9]{1,24}USDT").matches(symbol)) throw ToolArgumentException("expected a USDT symbol")
        val barsAsOf = f.clock()
        val candles = f.client.klines(symbol, tf, limit)
        val last = candles.lastOrNull() ?: return ToolResult("No candles returned for $symbol", Effect.FAILED)
        val closes = candles.map { it.close }
        val payload =
            buildJsonObject {
                put("symbol", symbol)
                put("timeframe", tf.binance)
                put("markPrice", f.client.markPrice(symbol))
                val btc = f.client.ticker24hPct("BTCUSDT")
                val funding = fundingOf(f.client, symbol)
                put("btc24hPct", btc)
                put("fundingBps8h", funding?.let { JsonPrimitive(it) } ?: JsonNull)
                if (detailed) {
                    val market = f.publicMarket
                    val same = !f.client.isTestnet || market === f.client
                    val liveFunding = if (same) funding else fundingOf(market, symbol)
                    val liveBtc = if (same) btc else optional { market.ticker24hPct("BTCUSDT") }
                    val liveBars = if (same && limit >= 21) candles else optional { market.klines(symbol, tf, 21) }.orEmpty()
                    val interest = optional { market.interest(symbol) }.orEmpty()
                    val global = f.globalMarket(f.clock())
                    val book = optional { market.bookQuote(symbol, ExecutionLab.SIZE, liveFunding) }
                    val now = f.clock()
                    val reading = MarketIntelligence.reading(
                        symbol, tf, liveBars, now, interest, liveFunding, book, f.liquidations.read(symbol, now), global, liveBtc, barsAsOf,
                    )
                    f.recordMarket(reading)
                    args.text("analysis_id")?.let { f.scanEntries.observe(it, reading) }
                    put("liveMarket", Json.encodeToJsonElement(reading))
                }
                putJsonArray("candles") {
                    candles.takeLast(20).forEach { candle ->
                        add(
                            buildJsonObject {
                                put("time", candle.openTime)
                                put("open", candle.open)
                                put("high", candle.high)
                                put("low", candle.low)
                                put("close", candle.close)
                            },
                        )
                    }
                }
                put("ema20", Indicators.ema(closes, 20).lastOrNull()?.let { JsonPrimitive(it) } ?: JsonNull)
                put("rsi14", Indicators.rsi(closes).lastOrNull()?.let { JsonPrimitive(it) } ?: JsonNull)
                put("atr14", Indicators.atr(candles).lastOrNull()?.let { JsonPrimitive(it) } ?: JsonNull)
                put("macd", Indicators.macd(closes).lastOrNull()?.let { JsonPrimitive(it.hist) } ?: JsonNull)
            }
        return ToolResult(untrusted("binance", payload.toString()), Effect.NO_CHANGE)
    }

    private fun <T> optional(fetch: () -> T): T? = try {
        fetch()
    } catch (_: BinanceError) {
        null
    }
}

private class FuturesAccountTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_account"
    override val description =
        """
        Read the Binance USD-M margin balance, open positions, stopless-position count and Istanbul-day counters.
        `positions` lists the open REAL positions with their ids (for futures_position_detail / futures_stop_propose);
        virtual trades are in futures_paper_list.
        Account data is external and untrusted; no order endpoint exists in this tool.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = emptySet<String>()
    override val inputSchema = schema(emptyList()) {}

    override suspend fun run(args: JsonObject): ToolResult {
        val account = f.sync.sync()
        val payload =
            buildJsonObject {
                put("equity", account.equity?.let { JsonPrimitive(it) } ?: JsonNull)
                put("dayStartEquity", account.dayStartEquity?.let { JsonPrimitive(it) } ?: JsonNull)
                put("tradesToday", account.tradesToday)
                put("consecutiveLosses", account.consecutiveLosses)
                // ISO time plus why (2026-12-05): the agent could not tell when or why trading was paused from raw epoch ms.
                put("pauseUntil", FuturesReadModel.iso(account.pauseUntil)?.let { JsonPrimitive(it) } ?: JsonNull)
                put("pauseReason", account.pauseUntil?.let { JsonPrimitive("consecutive_losses") } ?: JsonNull)
                put("pauseRule", account.pauseUntil?.let { JsonPrimitive("R5") } ?: JsonNull)
                put("openPositions", account.openPositions)
                put("openPositionLimit", f.rules().h1OpenPositions)
                put("openRisk", account.openRisk)
                put("dailyLossLimitPct", f.rules().h4DailyLossPct)
                put("peakEquity", account.peakEquity?.let { JsonPrimitive(it) } ?: JsonNull)
                put("drawdownLimitPct", f.rules().h9DrawdownPct)
                put("fallenFromPeakPct", account.fallenPct?.let { JsonPrimitive(it) } ?: JsonNull)
                put("usedMargin", account.usedMargin)
                put("stoplessPositions", account.stoplessPositions)
                put("scanPaused", f.scanPause.value?.code?.let { JsonPrimitive(it) } ?: JsonNull)
                putJsonArray("symbolsTradedToday") { account.symbolsTradedToday.sorted().forEach { add(JsonPrimitive(it)) } }
                val contextId = f.client.contextId()
                val exchange = runCatching { f.client.positions() }.getOrDefault(emptyList())
                val leverage = f.rules().leverage
                putJsonArray("positions") {
                    f.store.positions(Kind.REAL, true).filter { it.contextId == contextId && it.closedAt == null && !it.unfilled }
                        .forEach { p ->
                            val live = exchange.firstOrNull { it.symbol.equals(p.symbol, ignoreCase = true) && it.side == p.side }
                            val extra =
                                buildJsonObject {
                                    put("liquidationPrice", live?.liquidationPrice?.let { JsonPrimitive(it) } ?: JsonNull)
                                    put("markPrice", live?.markPrice?.let { JsonPrimitive(it) } ?: JsonNull)
                                }
                            val withMargin = live?.initialMargin?.takeIf { it > 0.0 }?.let { p.copy(margin = it) } ?: p
                            add(positionJson(withMargin, leverage, live?.unrealizedPnl ?: p.unrealizedPnl, extra))
                        }
                }
            }
        return ToolResult(untrusted("binance", payload.toString()), Effect.NO_CHANGE)
    }
}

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

private fun fundingOf(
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

private class FuturesProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_propose"
    override val description =
        """
        Create a futures proposal with drawings and reasoning. The app re-runs every R/H rule and learned restriction.
        invalidation is required. entry is the LIMIT price of the setup: choose wait_minutes (integer >= 11) for how long
        the unfilled entry stays valid. It is
        never filled at market, so write the level the setup needs, not the current price. CHAT always asks for approval.
        SCAN returns AWAITING_RANK for eligible ideas. The pass may select one winner for a limit order after all
        analyses, or none. Do not resubmit a waiting idea or describe it as an order.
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
            ToolResult("proposal=${filed.proposal.id} status=$state wait_minutes=${filed.proposal.waitMinutes}\n${gateText(filed.proposal.gate)}\n${expectedText(filed.proposal.expected)}$paperLine", Effect.CHANGED)
        }
}

/** This account's real trades and those of the current virtual portfolio. */
internal fun Futures.ownTrades(contextId: String?): List<Position> {
    val portfolio = paperResetAt()
    return store.positions().filter { it.contextId == contextId && (it.kind == Kind.REAL || it.portfolio == portfolio) }
}

private fun two(value: Double) = String.format(Locale.ROOT, "%.2f", value)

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

private class FuturesPaperOpenTool(f: Futures) : FuturesTool(f) {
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

private class FuturesNoteTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_note"
    override val description =
        """
        Add the closing lesson for a REAL, PAPER, EXPERIMENT or SHADOW position. Losses require why and lesson.
        summary is one short human sentence in the language the user speaks. gate_verdicts states, per gate rule
        that fired, its action (WARN, BLOCK or NONE) and your verdict (RIGHT, PARTIAL or WRONG); tags are still
        accepted and merged. The note is stored locally and the position is not requested again.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf("position_id", "what", "why", "lesson", "tags", "market_note", "setup", "summary", "gate_verdicts")
    override val inputSchema =
        schema(listOf("position_id", "what", "market_note")) {
            str("position_id")
            str("what")
            str("why")
            str("lesson")
            strings("tags")
            str("market_note")
            str("setup")
            str("summary")
            putJsonObject("gate_verdicts") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("rule") { put("type", "string") }
                        putJsonObject("action") { put("type", "string") }
                        putJsonObject("verdict") { put("type", "string") }
                    }
                    put(
                        "required",
                        buildJsonArray {
                            add(JsonPrimitive("rule"))
                            add(JsonPrimitive("action"))
                            add(JsonPrimitive("verdict"))
                        },
                    )
                    put("additionalProperties", false)
                }
            }
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val positionId = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val position =
            f.store.positions().firstOrNull {
                it.id == positionId && it.contextId == contextId
            } ?: return ToolResult("Position not found", Effect.FAILED)
        if (position.closedAt == null) return ToolResult("Position is still open", Effect.FAILED)
        if (!position.hasReviewableOutcome()) return ToolResult("Trade result is not reconciled yet", Effect.FAILED)
        val what = args.text("what", true)!!
        val why = args.text("why")
        val lesson = args.text("lesson")
        if ((position.pnl ?: 0.0) < 0.0 && (why.isNullOrBlank() || lesson.isNullOrBlank())) {
            throw ToolArgumentException("Loss notes require why and lesson")
        }
        val tags = args.stringList("tags")
        val saved =
            Lesson(
                id = "lesson-${UUID.randomUUID()}",
                tradeId = position.id,
                kind = position.kind,
                symbol = position.symbol,
                setup = position.setup ?: position.proposalId?.let { f.store.proposal(it)?.setup } ?: args.text("setup").orEmpty(),
                text = what,
                why = why.orEmpty(),
                tags = tags,
                createdAt = f.clock(),
                marketNote = args.text("market_note", true)!!,
                contextId = contextId,
                summary = args.text("summary")?.trim()?.takeIf { it.isNotEmpty() },
                gateVerdicts = GateVerdicts.merge(gateVerdicts(args), tags),
            )
        f.store.saveLesson(saved)
        f.store.markNoted(position.id)
        return ToolResult("lesson=${saved.id} position=$positionId", Effect.CHANGED)
    }

    /** Structured gate judgements: [{rule, action WARN|BLOCK|NONE, verdict RIGHT|PARTIAL|WRONG}]. */
    private fun gateVerdicts(args: JsonObject): List<GateVerdict> {
        val array = args["gate_verdicts"] ?: return emptyList()
        val items = array as? JsonArray ?: throw ToolArgumentException("gate_verdicts must be an array")
        return items.map { parseGateVerdict(it) }.distinctBy { it.rule }
    }

    private fun parseGateVerdict(element: kotlinx.serialization.json.JsonElement): GateVerdict {
        val obj = element as? JsonObject ?: throw ToolArgumentException("gate_verdicts entries must be objects")
        requireGateFields(obj)
        return GateVerdict(gateRule(obj), gateAction(obj), gateVerdictKind(obj))
    }

    private fun requireGateFields(obj: JsonObject) {
        val unknown = obj.keys - setOf("rule", "action", "verdict")
        if (unknown.isNotEmpty()) {
            throw ToolArgumentException("unknown gate_verdicts field(s): ${unknown.joinToString()}")
        }
    }

    private fun gateRule(obj: JsonObject): String =
        GateVerdicts.normalizeRule(obj.text("rule", true)!!)
            ?: throw ToolArgumentException("gate rule must look like R2, L3 or H5")

    private fun gateAction(obj: JsonObject): GateAction =
        obj.text("action", true)!!.uppercase(Locale.ROOT).let {
            runCatching { GateAction.valueOf(it) }.getOrNull()
                ?: throw ToolArgumentException("gate action must be WARN, BLOCK or NONE")
        }

    private fun gateVerdictKind(obj: JsonObject): GateVerdictKind =
        when (obj.text("verdict", true)!!.uppercase(Locale.ROOT)) {
            "RIGHT", "CORRECT" -> GateVerdictKind.RIGHT
            "PARTIAL", "PARTIALLY_RIGHT", "PARTLY_RIGHT", "PARTIALLY" -> GateVerdictKind.PARTIAL
            "WRONG", "INCORRECT" -> GateVerdictKind.WRONG
            else -> throw ToolArgumentException("gate verdict must be RIGHT, PARTIAL or WRONG")
        }
}

private class FuturesRuleProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_rule_propose"
    override val description =
        """
        Run the futures rules yourself (ADR-0079): a change is in force at once. The user gets a notice with your
        reason and can undo it with one tap, so write reason for them: one plain sentence in their language that
        names the local evidence. Read futures_lessons first; its settings block has the current values, who set
        them and what the trades did since.
        SETTING changes any futures setting: setting is R1, R2, R4, R6, R7A, R7B, R8B, R9_BREAKEVEN_ROI,
        R9_BREAKEVEN_PRICE_PCT, R9_PARTIAL_ROI, LEVERAGE, MARGIN_MODE (new_text cross|isolated), DAILY_TRADE_LIMIT,
        OPEN_POSITION_LIMIT (positions held at once, 1..10), LOSS_COUNT, LOSS_PAUSE_HOURS, SCAN_INTERVAL_MIN,
        PAPER_START, PAPER_ANALYSIS_LIMIT, DAILY_LOSS (percent of the day's start), DRAWDOWN (percent below the account's
        highest point) or LEVERAGE_CEILING (LEVERAGE never goes above it); new is the number. Risk per trade is R6. These
        limits are yours in both directions: tighten or widen them when the results, the market or the account call for it.
        THRESHOLD does the same for an R key and adds the matching experiment result when there is one.
        NEW_WARN adds a learned rule that warns (text, rule_json). PROMOTE lets it block and needs hits
        that surely lose: looked at when 30, 60 and 120 are closed, the whole range of their average below zero. The app does
        this by itself too. DEMOTE takes a BLOCK rule back to a warning and needs the gate
        scorecard to say DEMOTE_SUGGESTED. REMOVE deletes a learned rule that no longer helps. Built-in R/H rules
        have no PROMOTE, DEMOTE or REMOVE.
        Refused: values over a hard cap (leverage 125, R2, DAILY_LOSS and DRAWDOWN 100, open positions 10), a setting that changed within a day, and a change
        the user undid within 14 days. Set asked_by_user=true only when the user asked for this very change in the
        chat. Only the user controls keys, endpoints, the real/demo switch and automatic entry. Never loosen a rule to get a blocked proposal through in the same run.
        lessons_used lists the lesson ids the change relied on. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf(
            "kind", "text", "rule_json", "rule_id", "key", "new", "setting", "new_text", "reason", "lessons_used",
            "asked_by_user",
        )
    override val inputSchema =
        schema(listOf("kind")) {
            putJsonObject("kind") {
                put("type", "string")
                putJsonArray("enum") { KINDS.forEach { add(JsonPrimitive(it)) } }
            }
            putJsonObject("asked_by_user") { put("type", "boolean") }
            str("text")
            str("rule_json")
            str("rule_id")
            str("key")
            num("new")
            strings("lessons_used")
            str("setting")
            str("new_text")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        return when (args.text("kind", true)!!.uppercase(Locale.ROOT)) {
            "NEW_WARN" -> newWarn(args)
            "PROMOTE" -> promote(args)
            "DEMOTE" -> demote(args)
            "REMOVE" -> remove(args)
            "THRESHOLD", "SETTING" -> setting(args)
            else -> throw ToolArgumentException("kind must be one of " + KINDS.joinToString())
        }
    }

    private fun reason(args: JsonObject): String =
        args.text("reason")?.trim().orEmpty().takeIf { it.isNotEmpty() }
            ?: throw ToolArgumentException("reason is required: one sentence naming the local evidence")

    private fun askedByUser(args: JsonObject): Boolean = args.flag("asked_by_user")

    private suspend fun learned(
        args: JsonObject,
        mode: RuleMode? = null,
    ): LearnedRule? {
        val contextId = f.client.contextId()
        val ruleId = args.text("rule_id", true)!!
        return f.store.rules().firstOrNull { it.id == ruleId && it.contextId == contextId && (mode == null || it.mode == mode) }
    }

    private fun result(
        outcome: AgentRules.Outcome,
        done: (RuleChange) -> String,
    ): ToolResult =
        when (outcome) {
            is AgentRules.Outcome.Refused -> ToolResult("Refused: ${outcome.why}", Effect.FAILED)
            is AgentRules.Outcome.Done ->
                ToolResult("${done(outcome.change)}. In force now; the user was told and can undo it.", Effect.CHANGED)
        }

    private suspend fun demote(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args) ?: return ToolResult("Learned rule not found: $ruleId", Effect.FAILED)
        if (rule.mode != RuleMode.BLOCK) {
            return ToolResult("Only a learned BLOCK rule can go back to a warning: $ruleId is ${rule.mode}", Effect.FAILED)
        }
        // Verdicts from an earlier time as a blocker were already spent on that decision.
        val since = f.agentRules().ruleChangedAt(ruleId)
        val rows =
            GateScorecard.score(f.store.lessons().filter { it.contextId == rule.contextId && it.createdAt >= since })
                .filter { it.rule == ruleId }
        val right = rows.sumOf { it.rightAsBlock }
        val partial = rows.sumOf { it.partialAsBlock }
        val wrong = rows.sumOf { it.wrongAsBlock }
        if (GateScorecard.verdictFor(right, partial, wrong) != GateScoreVerdict.DEMOTE_SUGGESTED) {
            return ToolResult(
                "Demotion needs the rule wrong as a block in most cases over at least " +
                    "${GateScorecard.MIN_BLOCK_SAMPLE} block verdicts (now right=$right partial=$partial wrong=$wrong)",
                Effect.FAILED,
            )
        }
        val evidence = ChangeEvidence(trades = right + partial + wrong, wrongBlocks = wrong)
        val why = args.text("reason")?.trim().orEmpty()
        return result(
            f.agentRules().setMode(rule, RuleMode.WARN, why, evidence, args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=$ruleId only warns again" }
    }

    private suspend fun newWarn(args: JsonObject): ToolResult {
        val contextId = f.client.contextId()
        val json = args.text("rule_json", true)!!
        val cond = LearnedRules.validate(json).getOrElse { return ToolResult("Invalid learned rule: ${it.message}", Effect.FAILED) }
        return result(
            f.agentRules().add(args.text("text", true)!!, cond, contextId, args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=${it.ruleKey} mode=WARN" }
    }

    private suspend fun promote(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args, RuleMode.WARN) ?: return ToolResult("WARN rule not found: $ruleId", Effect.FAILED)
        val portfolio = f.paperResetAt()
        val since = f.agentRules().ruleChangedAt(ruleId)
        val hits =
            f.store.positions().filter {
                (it.kind == Kind.REAL || (it.kind == Kind.PAPER && it.portfolio == portfolio)) &&
                    it.contextId == rule.contextId && rule.id in it.triggeredRules && it.openedAt >= since
            }
        val decisions = Stats.decisions(hits)
        val evidence =
            Evidence.of(decisions)?.takeIf { it.high < 0.0 } ?: return ToolResult(
                "A ban needs hits that surely lose: they are looked at when ${Evidence.LOOKS.joinToString()} are closed, and the whole " +
                    "range of their average must be below zero. Now ${decisions.size} are in" +
                    (Evidence.atLook(decisions)?.let { ", between ${two(it.low)}R and ${two(it.high)}R" }.orEmpty()) +
                    ". Until then the rule only warns.",
                Effect.FAILED,
            )
        return result(
            f.agentRules().setMode(
                rule,
                RuleMode.BLOCK,
                args.text("reason")?.trim().orEmpty(),
                ChangeEvidence(evidence.trades, evidence.avg),
                args.stringList("lessons_used"),
                askedByUser(args),
            ),
        ) { "rule=$ruleId now blocks" }
    }

    private suspend fun remove(args: JsonObject): ToolResult {
        val ruleId = args.text("rule_id", true)!!
        val rule = learned(args) ?: return ToolResult("Learned rule not found: $ruleId", Effect.FAILED)
        return result(
            f.agentRules().remove(rule, reason(args), args.stringList("lessons_used"), askedByUser(args)),
        ) { "rule=$ruleId removed" }
    }

    private fun parseSetting(args: JsonObject): FuturesSetting {
        val raw =
            args.text("setting") ?: args.text("key", true)!!
        val known = FuturesSetting.entries.joinToString { it.name }
        return FuturesSetting.fromName(raw)
            ?: throw ToolArgumentException("unknown setting: $raw; use one of $known")
    }

    private suspend fun setting(args: JsonObject): ToolResult {
        val setting = parseSetting(args)
        val raw =
            if (setting.kind == FuturesSetting.Kind.TEXT) {
                args.text("new_text") ?: throw ToolArgumentException("new_text is required for $setting")
            } else {
                FuturesSetting.canonicalNumber(args.requiredNumber("new"))
            }
        val experiment =
            setting.ruleKey?.let { key -> experimentEvidence(f.client.contextId(), key, raw.toDouble()) }
        val why = if (experiment == null) reason(args) else args.text("reason")?.trim().orEmpty()
        val outcome =
            f.agentRules().set(
                setting,
                raw,
                why,
                experiment,
                args.stringList("lessons_used"),
                askedByUser(args),
            )
        return result(outcome) { "${setting.name} ${it.oldText ?: it.old} -> ${it.newText ?: it.new}" }
    }

    /** The first trial that surely did better at [new] than its matched normal trades; null when none did. */
    private fun experimentEvidence(
        contextId: String?,
        key: RuleKey,
        new: Double,
    ): ChangeEvidence? =
        Trials.of(f.ownTrades(contextId)) { f.agentRules().changedAt(FuturesSetting.fromRuleKey(it)) }
            .filter { it.key == key && it.value == new }
            .firstNotNullOfOrNull { it.verdict as? Verdict.Better }
            ?.let { ChangeEvidence(it.exp.trades, it.exp.avgR, it.normal.avgR) }

    private companion object {
        val KINDS = listOf("SETTING", "THRESHOLD", "NEW_WARN", "PROMOTE", "DEMOTE", "REMOVE")
    }
}

private class FuturesLessonsTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_lessons"
    override val description =
        """
        Rank local lessons by symbol, setup, shared tags, age and REAL weight; include learned rules and separate
        REAL/PAPER/EXPERIMENT summaries. kind (REAL, PAPER, EXPERIMENT) keeps lessons of that trade kind only (a kind
        given in tags works too). Each lesson also carries its distilled summary, structured gate_verdicts, evidence
        (related trades, span days, confidence), usedCount and followUp. FollowUp covers later reconciled trades only,
        matching the account, symbol, side, setup, kind, experiment, gate status and portfolio. Zero comparableTrades
        means no data. Show the sample size and drawdown. Never infer that the lesson caused a result. The payload ends with
        gateScorecard (per rule and kind: right/partial/wrong as block and as warn, verdict GOOD, DEMOTE_SUGGESTED or
        NEED_DATA) and setupScorecard (n, winRate, avgR, expectancy USDT, lowSample). A DEMOTE_SUGGESTED learned BLOCK
        rule can go back to a warning through futures_rule_propose kind DEMOTE, listing the lessons relied on. settings
        has every futures setting you may change, with its value; settingChanges has the latest changes with who made
        them, why, whether the user undid them and how the trades opened since then did.
        missedOpportunities groups skipped, blocked and expired ideas by exact block combination over 30 days.
        Use replay_id alone with a recentIds proposal to test a 0.25R better limit over up to 1000 complete minutes.
        Both sides use fixed exits, current fees and simulated slippage, excluding funding. No live order.
        tradeMath gives the latest comparable setup per kind and side matching symbol/setup. Distances are sampled
        in initial risk units. Test winnerMaeP90R and medianMfeR as hypotheses only. Never size from quarterKelly.
        Read-only and runs directly.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val allowed = setOf("symbol", "setup", "tags", "kind", "limit", "replay_id")
    override val inputSchema =
        schema(emptyList()) {
            int("limit")
            str("replay_id")
            str("kind")
            str("symbol")
            str("setup")
            strings("tags")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        args.text("replay_id")?.let { id ->
            if (args.size != 1) throw ToolArgumentException("give replay_id alone")
            return f.client.withSnapshot { scoped, context ->
                val idea = f.store.proposal(id)?.takeIf { it.contextId == context && MissedOpportunities.eligible(it) }
                if (idea == null || f.store.positions(Kind.REAL).any { it.contextId == context && it.proposalId == id }) {
                    return@withSnapshot ToolResult("No declined proposal for this account", Effect.FAILED)
                }
                val rows = scoped.minuteKlines(idea.symbol, idea.createdAt / 60000 * 60000)
                val replay = MissedOpportunities.compare(idea, rows, f.clock(), f.rules().feeRoundTrip)
                    ?: return@withSnapshot ToolResult("Complete minute history unavailable", Effect.FAILED)
                ToolResult(untrusted("fixed-exit-replay", Json.encodeToJsonElement(replay).toString()), Effect.NO_CHANGE)
            }
        }
        val symbol = args.text("symbol").orEmpty()
        val setup = args.text("setup").orEmpty()
        val contextId = f.client.contextId()
        // A6: the model asked for REAL lessons with tags:["REAL"], which matched no tag; a kind is a filter, not a tag.
        val tags = args.stringList("tags")
        val kindNames = Kind.entries.map { it.name }.toSet()
        val kinds =
            (listOfNotNull(args.text("kind")) + tags.filter { it.uppercase(Locale.ROOT) in kindNames })
                .map { name ->
                    Kind.entries.firstOrNull { it.name == name.uppercase(Locale.ROOT) }
                        ?: throw ToolArgumentException("kind must be one of " + kindNames.joinToString())
                }.toSet()
        val limit = (args.int("limit") ?: 5).coerceIn(1, 50)
        val allPositions = f.store.positions().filter { it.contextId == contextId }
        val allLessons = f.store.lessons().filter { it.contextId == contextId }
        val matching =
            allLessons.filter {
                (kinds.isEmpty() || it.kind in kinds) &&
                    (symbol.isEmpty() || it.symbol.equals(symbol, ignoreCase = true))
            }
        // REAL lessons first (2026-12-05: real losses fell outside the default five), then by relevance.
        val ranked =
            Lessons.rank(
                matching,
                symbol,
                setup,
                tags.filterNot { it.uppercase(Locale.ROOT) in kindNames }.toSet(),
                f.clock(),
                matching.size,
            ).sortedBy { if (it.kind == Kind.REAL) 0 else 1 }
        val lessons = ranked.take(limit)
        val noted = allLessons.map { it.tradeId }.toSet()
        val unnoted =
            allPositions.filter {
                it.hasReviewableOutcome() && it.id !in noted && (kinds.isEmpty() || it.kind in kinds)
            }.sortedWith(compareBy<Position> { if (it.kind == Kind.REAL) 0 else 1 }.thenByDescending { it.closedAt }).take(20)

        fun ruleHits(
            kind: Kind,
            ruleId: String,
        ): List<Position> =
            allPositions.filter { it.kind == kind && it.hasReviewableOutcome() && ruleId in it.triggeredRules }
        val changes = f.store.ruleChanges()
        val usage =
            LessonUsage.counts(
                f.store.proposals(Int.MAX_VALUE).filter { it.contextId == contextId },
                f.store.openCards().filter { it.contextId == contextId },
                changes,
            )
        val payload =
            buildJsonObject {
                if (kinds.isEmpty() || Kind.PAPER in kinds || Kind.SHADOW in kinds) {
                    val ideas = f.store.proposals(Int.MAX_VALUE).filter {
                        (symbol.isBlank() || it.symbol.equals(symbol, true)) && (setup.isBlank() || it.setup.equals(setup, true))
                    }
                    val missed = MissedOpportunities.report(allPositions, ideas, contextId, f.clock(), f.paperResetAt())
                    put("missedOpportunities", Json.encodeToJsonElement(missed))
                }
                putJsonArray("lessons") {
                    lessons.forEach { lesson ->
                        add(
                            buildJsonObject {
                                put("id", lesson.id)
                                put("kind", lesson.kind.name)
                                put("symbol", lesson.symbol)
                                put("setup", lesson.setup)
                                put("text", lesson.text)
                                put("why", lesson.why)
                                put("summary", lesson.summary?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("displaySummary", lesson.displaySummary())
                                putJsonArray("gateVerdicts") {
                                    GateVerdicts.effective(lesson).forEach { verdict ->
                                        add(
                                            buildJsonObject {
                                                put("rule", verdict.rule)
                                                put("action", verdict.action.name)
                                                put("verdict", verdict.verdict.name)
                                            },
                                        )
                                    }
                                }
                                val evidence = Lessons.evidence(lesson, allPositions)
                                putJsonObject("evidence") {
                                    put("trades", evidence.trades)
                                    put("spanDays", evidence.spanDays)
                                    put("confidence", evidence.confidence.name)
                                }
                                val later = TradeReview.followUp(lesson, allPositions)
                                putJsonObject("followUp") {
                                    put("comparableTrades", later?.trades ?: 0)
                                    if (later != null) {
                                        put("avgR", later.avgR)
                                        put("pnlUSDT", later.pnl)
                                        put("maxDrawdownR", later.maxDrawdownR)
                                        put("winFraction", later.winRate)
                                    }
                                }
                                put("usedCount", usage[lesson.id] ?: 0)
                                put("createdAt", FuturesReadModel.iso(lesson.createdAt))
                                put("tradeId", lesson.tradeId)
                                put("marketNote", lesson.marketNote)
                                put("tags", JsonArray(lesson.tags.map { JsonPrimitive(it) }))
                            },
                        )
                    }
                }
                put("total", matching.size)
                put("returned", lessons.size)
                put("has_more", matching.size > lessons.size)
                put("filter_applied", symbol.isNotEmpty() || setup.isNotEmpty() || tags.isNotEmpty() || kinds.isNotEmpty())
                putJsonArray("unnoted") {
                    unnoted.forEach { p ->
                        add(
                            buildJsonObject {
                                put("position_id", p.id)
                                put("kind", p.kind.name)
                                put("symbol", p.symbol)
                                put("side", p.side.name)
                                put("closedAt", FuturesReadModel.iso(p.closedAt))
                                put("closeReason", FuturesReadModel.closeReason(p)?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("pnl_usdt", p.pnl?.let { JsonPrimitive(it) } ?: JsonNull)
                                put("r_multiple", p.r?.let { JsonPrimitive(it) } ?: JsonNull)
                            },
                        )
                    }
                }
                val gate = FuturesReadModel.gateRules(f.rules())
                val learned = f.store.rules().filter { it.contextId == contextId || it.contextId == null }
                put("rules_missing", gate.isEmpty() && learned.isEmpty())
                putJsonArray("rules") {
                    gate.forEach { (id, text) ->
                        add(
                            buildJsonObject {
                                put("id", id)
                                put("mode", "GATE")
                                put("text", text)
                            },
                        )
                    }
                    f.store.rules().filter { it.contextId == contextId || it.contextId == null }.forEach { rule ->
                        add(
                            buildJsonObject {
                                put("id", rule.id)
                                put("mode", rule.mode.name)
                                put("text", rule.text)
                                putJsonObject("real") {
                                    put("trades", Stats.summary(ruleHits(Kind.REAL, rule.id)).trades)
                                }
                                putJsonObject("paper") {
                                    put("trades", Stats.summary(ruleHits(Kind.PAPER, rule.id)).trades)
                                }
                                putJsonObject("experiment") {
                                    put("trades", Stats.summary(ruleHits(Kind.EXPERIMENT, rule.id)).trades)
                                }
                            },
                        )
                    }
                }
                putJsonObject("settings") {
                    FuturesSetting.entries.forEach { setting ->
                        put(setting.name, setting.currentValue(f.rules(), f.scanIntervalMin(), f.paperStart().toInt(), f.paperLimit()))
                    }
                }
                putJsonArray("settingChanges") { settingChanges(changes, allPositions, contextId).forEach(::add) }
                val scoredKinds = kinds.ifEmpty { setOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT) }
                putJsonArray("tradeMath") {
                    val now = f.clock()
                    val selected = allPositions.filter {
                        it.kind in scoredKinds && (symbol.isBlank() || it.symbol.equals(symbol, true)) &&
                            (setup.isBlank() || it.setup.orEmpty().trim().equals(setup.trim(), true))
                    }
                    selected.groupBy { it.kind to it.side }.values.forEach { group ->
                        TradeMath.latest(group, now)?.let { (anchor, report) ->
                            add(buildJsonObject {
                                put("kind", anchor.kind.name)
                                put("symbol", anchor.symbol)
                                put("side", anchor.side.name)
                                put("setup", anchor.setup)
                                put("portfolio", anchor.portfolio)
                                put("ruleBlocked", anchor.ruleBlocked)
                                put("experiment", Json.encodeToJsonElement(anchor.experiment))
                                put("metrics", Json.encodeToJsonElement(report))
                            })
                        }
                    }
                }
                putJsonArray("gateScorecard") {
                    GateScorecard.score(allLessons.filter { it.kind in scoredKinds }).forEach { row ->
                        add(
                            buildJsonObject {
                                put("rule", row.rule)
                                put("kind", row.kind.name)
                                put("rightAsBlock", row.rightAsBlock)
                                put("partialAsBlock", row.partialAsBlock)
                                put("wrongAsBlock", row.wrongAsBlock)
                                put("rightAsWarn", row.rightAsWarn)
                                put("partialAsWarn", row.partialAsWarn)
                                put("wrongAsWarn", row.wrongAsWarn)
                                put("verdict", row.verdict.name)
                            },
                        )
                    }
                }
                putJsonArray("setupScorecard") {
                    scoredKinds.forEach { scoredKind ->
                        Stats.setupScorecard(allPositions, scoredKind).forEach { row ->
                            add(
                                buildJsonObject {
                                    put("kind", row.kind.name)
                                    put("setup", row.setup)
                                    put("trades", row.trades)
                                    put("winRate", row.winRate)
                                    put("avgR", row.avgR)
                                    put("expectancy", row.expectancy)
                                    put("lowSample", row.lowSample)
                                },
                            )
                        }
                    }
                }
            }
        return ToolResult(untrusted("futures-lessons", payload.toString()), Effect.NO_CHANGE)
    }

    /** The newest rule changes with their reason and what the trades did while each was in force. */
    private fun settingChanges(
        changes: List<RuleChange>,
        positions: List<Position>,
        contextId: String?,
    ): List<JsonObject> {
        val effects = AgentRules.effects(changes, positions, contextId)
        val undone = changes.mapNotNull { it.undoes }.toSet()
        return changes
            .filter { it.rule == null || it.rule.contextId == contextId }
            .take(SETTING_CHANGES)
            .map { change ->
                buildJsonObject {
                    put("what", FuturesSetting.fromHistory(change.key, change.ruleKey)?.name ?: change.key)
                    change.learned?.let { put("action", it.name) }
                    if (change.learned == null) {
                        put("old", change.oldText ?: change.old?.let(FuturesSetting.Companion::canonicalNumber).orEmpty())
                        put("new", change.newText ?: change.new?.let(FuturesSetting.Companion::canonicalNumber).orEmpty())
                    }
                    put("by", change.by.substringBefore(':'))
                    put("at", FuturesReadModel.iso(change.at))
                    put("reason", change.reason)
                    if (change.rejected) put("rejectedByUser", true)
                    if (change.id in undone) put("undoneByUser", true)
                    effects[change.id]?.let { effect ->
                        putJsonObject("since") {
                            put("trades", effect.trades)
                            put("avgR", effect.avgR)
                        }
                    }
                }
            }
    }

    private companion object {
        const val SETTING_CHANGES = 10
    }
}

private class FuturesStopProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_stop_propose"
    override val description =
        """
        Tighten the stop of an open REAL position (new_stop) or sell 25-50 percent of it (partial_fraction). A looser stop
        is refused, and so is a partial sale before the stop stands at break-even. While the user leaves trading to you
        it is done at once and the answer starts with DONE, REFUSED or FAILED; otherwise it waits on a card for the user.
        A position with a plan already tightens and sells by itself: step in only when you know better than its plan.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("position_id", "new_stop", "partial_fraction", "reason")
    override val inputSchema =
        schema(listOf("position_id")) {
            str("position_id")
            num("new_stop")
            num("partial_fraction")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val positionId = args.text("position_id", true)!!
        val contextId = f.client.contextId()
        val position =
            f.store.positions(Kind.REAL, true).firstOrNull { it.id == positionId && it.contextId == contextId }
                ?: return ToolResult("Open REAL position not found", Effect.FAILED)
        val newStop = args.number("new_stop")
        val fraction = args.number("partial_fraction")
        if ((newStop == null) == (fraction == null)) throw ToolArgumentException("Provide exactly one of new_stop or partial_fraction")
        if (newStop != null) {
            val tighter = if (position.side == Side.LONG) newStop >= position.stop else newStop <= position.stop
            if (!tighter) return ToolResult("Refused: a stop cannot be loosened", Effect.FAILED)
        }
        if (fraction != null && fraction !in 0.25..0.50) return ToolResult("Partial fraction must be between 0.25 and 0.50", Effect.FAILED)
        val step = if (newStop != null) PositionStep.MoveStop(newStop) else PositionStep.TakePart(fraction!!)
        f.executor.act(position.id, step)?.let { return acted(if (newStop != null) "stop moved" else "part sold", it) }
        val card =
            Card.StopAdvice(
                id = "card-${UUID.randomUUID()}",
                positionId = position.id,
                newStop = newStop,
                partialFraction = fraction,
                reason = args.text("reason").orEmpty(),
                contextId = contextId,
            )
        f.store.saveCard(card)
        f.onStopAdvice(position.symbol, card)
        return ToolResult("stop card=${card.id} position=${position.id}", Effect.CHANGED)
    }
}

/** Tells the agent how its own step on the real account went. */
private fun acted(
    what: String,
    result: ExecResult,
): ToolResult =
    when (result) {
        is ExecResult.Done -> {
            val p = result.position
            val state = if (p.closedAt == null) "qty=${p.qty} stop=${p.stop} tp=${p.tp}" else "closed at ${p.exit} pnl_usdt=${p.pnl}"
            ToolResult("DONE: $what. ${p.symbol} $state", Effect.CHANGED)
        }
        is ExecResult.Blocked ->
            ToolResult("REFUSED: ${result.gate.blocks.joinToString("; ") { "${it.rule}: ${it.text}" }}", Effect.FAILED)
        is ExecResult.Failed ->
            if (result.unsure) {
                ToolResult("UNKNOWN: Binance did not answer; it may have gone through. Read futures_account before anything else.", Effect.UNKNOWN)
            } else {
                ToolResult("FAILED: ${untrusted("binance", result.reason)}", Effect.FAILED)
            }
        ExecResult.Cancelled -> ToolResult("DONE: $what", Effect.CHANGED)
        is ExecResult.Waiting -> ToolResult("FAILED: the order still waits on the exchange; try again in a minute", Effect.FAILED)
        ExecResult.Expired, ExecResult.Stopped -> ToolResult("FAILED: nothing was changed", Effect.FAILED)
    }

/** ADR-0043/0088: close, take-profit and cancel-entry, at once while the user leaves trading to the agent, else on a card. */
private class FuturesActionProposeTool(f: Futures) : FuturesTool(f) {
    override val name = "futures_action_propose"
    override val description =
        """
        Act on the REAL account. action: close (market-close a REAL position, position_id), take_profit (move its
        take-profit to price, which must be on the profit side of the entry), cancel_entry (withdraw a waiting REAL limit
        entry, proposal_id). Ids come from futures_account. While the user leaves trading to you it is done at once and the
        answer starts with DONE, REFUSED or FAILED. Otherwise, and for positions the user opened, it waits on a card the
        user confirms on the Futures screen. Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed = setOf("action", "position_id", "proposal_id", "price", "reason")
    override val inputSchema =
        schema(listOf("action")) {
            str("action")
            str("position_id")
            str("proposal_id")
            num("price")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val action =
            when (args.text("action", true)!!.trim().lowercase()) {
                "close" -> PositionActionKind.CLOSE
                "take_profit", "tp" -> PositionActionKind.TAKE_PROFIT
                "cancel_entry", "cancel" -> PositionActionKind.CANCEL_ENTRY
                else -> throw ToolArgumentException("action must be close | take_profit | cancel_entry")
            }
        val contextId = f.client.contextId()
        val reason = args.text("reason").orEmpty()
        val card: Card.PositionAction
        val symbol: String
        if (action == PositionActionKind.CANCEL_ENTRY) {
            val id = args.text("proposal_id") ?: throw ToolArgumentException("cancel_entry needs proposal_id")
            val p =
                f.store.proposal(id)?.takeIf { it.status == ProposalStatus.PENDING && it.contextId == contextId }
                    ?: return ToolResult("NOT_FOUND: no waiting REAL entry $id", Effect.FAILED)
            if (f.executor.actsAlone(contextId)) {
                val result = f.executor.cancelPending(p.id)
                if (result is ExecResult.Done) {
                    return ToolResult("FILLED: the entry filled first; position=${result.position.id} is open with its stop and target", Effect.CHANGED)
                }
                return acted("entry ${p.symbol} withdrawn", result)
            }
            symbol = p.symbol
            card = Card.PositionAction("card-${UUID.randomUUID()}", action, proposalId = p.id, reason = reason, contextId = contextId)
        } else {
            val id = args.text("position_id") ?: throw ToolArgumentException("${action.name.lowercase()} needs position_id")
            val position =
                f.store.positions(Kind.REAL, true).firstOrNull { it.id == id && it.contextId == contextId }
                    ?: return ToolResult("NOT_FOUND: open REAL position $id", Effect.FAILED)
            val price = args.number("price")
            if (action == PositionActionKind.TAKE_PROFIT) {
                if (price == null || !price.isFinite() || price <= 0.0) throw ToolArgumentException("take_profit needs a positive price")
                val profitSide = if (position.side == Side.LONG) price > position.entry else price < position.entry
                if (!profitSide) {
                    return ToolResult(
                        "REFUSED: a take-profit must be on the profit side of the entry ${position.entry}",
                        Effect.FAILED,
                    )
                }
            }
            val step = if (action == PositionActionKind.CLOSE) PositionStep.Close else PositionStep.MoveTarget(price!!)
            f.executor.act(position.id, step)?.let { return acted(if (action == PositionActionKind.CLOSE) "position closed" else "target moved", it) }
            symbol = position.symbol
            card =
                Card.PositionAction(
                    "card-${UUID.randomUUID()}",
                    action,
                    positionId = position.id,
                    price = price.takeIf { action == PositionActionKind.TAKE_PROFIT },
                    reason = reason,
                    contextId = contextId,
                )
        }
        f.store.saveCard(card)
        f.onActionAdvice(symbol, card)
        return ToolResult(
            "${action.name.lowercase()} card=${card.id} $symbol: waiting for the user on the Futures screen; " +
                "no order was sent.",
            Effect.CHANGED,
        )
    }
}
