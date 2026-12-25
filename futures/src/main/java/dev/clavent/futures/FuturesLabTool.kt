package dev.clavent.futures

import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

/** What both strategy tools share: reading a plan from the arguments and writing scores the same way. */
internal abstract class StrategyTool(f: Futures) : FuturesTool(f) {
    protected fun JsonObjectBuilder.planProperties() {
        str("tf")
        str("long")
        str("short")
        num("stop_atr")
        num("target_r")
        int("max_bars")
        int("wait_minutes")
        putJsonObject("adaptive_exits") { put("type", "boolean") }
        strings("regimes")
        str("parent_id")
        strings("symbols")
    }

    /** The strategy a variant is derived from, or null for a new one. */
    protected fun JsonObject.parent(): Strategy? {
        val id = text("parent_id")?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        if ("symbols" in this) throw ToolArgumentException("a variant trades its parent's coins; leave symbols out")
        return f.store.strategies().firstOrNull { it.id == id } ?: throw StrategyRuleException("no running strategy $id to vary")
    }

    /** The plan of the arguments. For a variant every field that is not given is its parent's. */
    protected fun JsonObject.plan(parent: StrategyPlan?): StrategyPlan {
        if (parent == null) return written(entryWait())
        val given = written(if ("wait_minutes" in this) entryWait() else parent.waitMinutes)
        return given.copy(
            timeframe = if ("tf" in this) given.timeframe else parent.timeframe,
            long = if ("long" in this) given.long else parent.long,
            short = if ("short" in this) given.short else parent.short,
            stopAtr = if ("stop_atr" in this) given.stopAtr else parent.stopAtr,
            targetR = if ("target_r" in this) given.targetR else parent.targetR,
            maxBars = if ("max_bars" in this) given.maxBars else parent.maxBars,
            adaptiveExits = if ("adaptive_exits" in this) given.adaptiveExits else parent.adaptiveExits,
            regimes = if ("regimes" in this) given.regimes else parent.regimes,
        )
    }

    private fun JsonObject.regimes() =
        stringList("regimes").map { name ->
            MarketRegime.entries.firstOrNull { it.name == name.trim().uppercase(Locale.ROOT) && it != MarketRegime.UNKNOWN }
                ?: throw ToolArgumentException("regimes may contain RANGE, UP, DOWN and SHOCK")
        }

    private fun JsonObject.written(waitMinutes: Int) =
        StrategyPlan(
            timeframe =
                text("tf")?.uppercase(Locale.ROOT)?.let { name ->
                    Timeframe.entries.firstOrNull { it.name == name || it.binance.equals(name, ignoreCase = true) }
                        ?: throw ToolArgumentException("tf must be M15, H1, H4 or D1")
                } ?: Timeframe.H1,
            long = text("long"),
            short = text("short"),
            stopAtr = number("stop_atr") ?: DEFAULT_STOP_ATR,
            targetR = number("target_r") ?: DEFAULT_TARGET_R,
            maxBars = int("max_bars") ?: DEFAULT_MAX_BARS,
            waitMinutes = waitMinutes,
            adaptiveExits = flag("adaptive_exits"),
            regimes = regimes(),
        )

    protected fun JsonObject.coins(): List<String> = stringList("symbols").ifEmpty { f.watchlist().take(StrategyLab.MAX_COINS) }

    protected fun JsonObjectBuilder.score(
        name: String,
        score: StrategyScore,
    ) = putJsonObject(name) { numbers(score) }

    protected fun JsonObjectBuilder.numbers(score: StrategyScore) {
        put("trades", score.trades)
        if (score.trades == 0) return
        if (score.entryDays > 0) put("entry_days", score.entryDays)
        score.withoutBestDayR?.let { put("avg_r_without_best_day", round(it)) }
        put("avg_r", round(score.avgR))
        put("win_rate", round(score.winRate))
        score.error?.let { put("error_r", round(it)) }
        put("max_drawdown_r", round(score.maxDrawdownR))
    }

    protected fun JsonObjectBuilder.planJson(plan: StrategyPlan) {
        put("tf", plan.timeframe.name)
        plan.long?.let { put("long", it) }
        plan.short?.let { put("short", it) }
        put("stop_atr", plan.stopAtr)
        put("target_r", plan.targetR)
        put("max_bars", plan.maxBars)
        put("wait_minutes", plan.waitMinutes)
        put("adaptive_exits", plan.adaptiveExits)
        if (plan.regimes.isNotEmpty()) put("regimes", JsonArray(plan.regimes.map { JsonPrimitive(it.name) }))
    }

    protected fun round(value: Double) = Math.round(value * 1_000) / 1_000.0

    protected companion object {
        const val DEFAULT_STOP_ATR = 2.0
        const val DEFAULT_TARGET_R = 2.0
        const val DEFAULT_MAX_BARS = 48
    }
}

/** The agent's workbench: try a rule on the open part of the history, or look at what it already built (ADR-0080). */
internal class FuturesLabTool(f: Futures) : StrategyTool(f) {
    override val name = "futures_lab"
    override val description =
        """
        Your strategy workbench. With long and/or short it tests that entry rule on the open 70 % of the history of up to
        8 coins (default: the watchlist), after commission, slippage and funding; repeat freely. Without a rule it lists your
        strategies, how they do live, and what failed; with strategy_id it shows one of them. The newest 30 % stays sealed
        for the single exam futures_strategy takes.
        """.trimIndent() + "\n" + StrategyLanguage.HELP + "\n" +
            """
            diagnostics: points is a practice rating, not odds. stress resamples active exit days in blocks of three.
            folds choose fixed or adaptive exits on prior trades only. links are synchronized candle-return correlations.
            execution: hypothetical 1000 USDT practice attempts, prior-bar liquidity, variable spread, fees, adverse
            carry and delay. OUTAGE misses about 10% of timestamps. CRASH forces a 5% or worse adverse gap.
            market_symbol with optional tf (default H1) compares each observed factor's positive vs negative readings
            by next complete hourly candle return (% before costs). Check counts. This is descriptive, not a trade rule.
            Use book_symbol and book_usdt alone for current bid/ask, depth fills and recent funding, never historical data.
            strategy_id includes execution_gap: signals traded both in the simulation and for real, the ones whose real order never filled, and the difference per signal.
            Optional adaptive_exits=true: increase target_r by 25% in aligned trends (cap 10), stop_atr by 25% on
            volatility shocks (cap 6). Compare regimes and avg_r_without_best_day against the fixed plan before SAVE.
            Choose wait_minutes (integer >= 11) for future unfilled limit entries. Simulation enters at next open.
            regimes limits entries to signal candles in RANGE, UP, DOWN and/or SHOCK (default: any).
            parent_id tries a variant of a running strategy: fields you leave out are the parent's, the coins and tf always
            are. vs_parent compares both on the same practice period. A race in the list compares a variant with its
            incumbent on the same live candles only: a decision falls at 15, 25, 40, 60 or 90 blocks in which the two
            differ, and needed_r grows with the family's trial number.
            Exits: stop = stop_atr x ATR(14) (default 2), target = target_r x the stop distance (default 2), closed after
            max_bars candles (default 48). tf is M15, H1, H4 or D1 (default H1). Results are in R, the risk of one trade.
            any_entry_r is what the same exits earn without your rule: beat it, or the rule adds nothing. Look for a gain in
            all three periods, on most coins and with few conditions; a rule tuned to one lucky stretch fails the exam.
            Policy: runs directly.
            """.trimIndent()
    override val risk = Risk.READ
    override val allowed =
        setOf("tf", "long", "short", "stop_atr", "target_r", "max_bars", "wait_minutes", "adaptive_exits", "regimes", "parent_id", "symbols", "strategy_id", "book_symbol", "book_usdt", "market_symbol")
    override val inputSchema =
        schema(emptyList()) {
            planProperties()
            str("strategy_id")
            str("book_symbol")
            str("market_symbol")
            num("book_usdt")
        }

    override suspend fun run(args: JsonObject): ToolResult {
        val id = args.text("strategy_id")?.trim()?.uppercase(Locale.ROOT)
        val book = args.text("book_symbol")?.trim()?.uppercase(Locale.ROOT)
        val payload =
            when {
                "market_symbol" in args -> {
                    val symbol = args.text("market_symbol", true)!!.trim().uppercase(Locale.ROOT)
                    if (!Regex("[A-Z0-9]{1,24}USDT").matches(symbol) || args.keys.any { it !in setOf("tf", "market_symbol") }) {
                        throw ToolArgumentException("give market_symbol and optional tf alone")
                    }
                    val tf =
                        Timeframe.entries.find { it.name.equals(args.text("tf") ?: "H1", true) }
                            ?: throw ToolArgumentException("tf must be M15, H1, H4 or D1")
                    val rows = f.marketHistory(symbol, tf).filter { it.symbol == symbol && it.timeframe == tf }
                    val candles = if (rows.isEmpty()) emptyList() else f.publicMarket.klines(symbol, Timeframe.H1, 500)
                    buildJsonObject {
                        put("symbol", symbol)
                        put("tf", tf.name)
                        put("observations", rows.size)
                        put("nextFullHour", Json.encodeToJsonElement(MarketIntelligence.evaluate(rows, candles, f.clock())))
                    }
                }
                book != null || "book_usdt" in args -> {
                    val size = args.number("book_usdt") ?: ExecutionLab.SIZE
                    if (book == null || !Regex("[A-Z0-9]{1,24}USDT").matches(book) || size !in 1.0..10000000.0 ||
                        args.keys.any { it != "book_symbol" && it != "book_usdt" }
                    ) {
                        throw ToolArgumentException("give book_symbol and optionally book_usdt (1..10000000) alone")
                    }
                    Json.encodeToJsonElement(f.client.bookQuote(book, size))
                }
                id != null -> {
                    val strategy = f.store.strategies().firstOrNull { it.id == id } ?: return ToolResult("no strategy $id", Effect.FAILED)
                    detail(strategy, f.client.contextId())
                }
                "parent_id" !in args && args.text("long").isNullOrBlank() && args.text("short").isNullOrBlank() -> overview()
                else ->
                    try {
                        val parent = args.parent()
                        report(f.strategyLab().practice(args.plan(parent?.plan), if (parent == null) args.coins() else emptyList(), parent?.id))
                    } catch (e: StrategyRuleException) {
                        return ToolResult("RULE: ${e.message}", Effect.FAILED)
                    }
            }
        return ToolResult(untrusted("futures-lab", payload.toString()), Effect.NO_CHANGE)
    }

    private fun report(practice: StrategyLab.Practice) =
        buildJsonObject {
            put("from", FuturesReadModel.iso(practice.from))
            put("to", FuturesReadModel.iso(practice.sealedFrom))
            put("adaptive_exits", practice.code.plan.adaptiveExits)
            practice.versus?.let { versus ->
                putJsonObject("vs_parent") {
                    put("parent_id", versus.parentId)
                    put("changed", JsonArray(versus.changes.map { JsonPrimitive(it.name) }))
                    score("variant", versus.own)
                    score("parent", versus.parent)
                }
            }
            put("coins_tested", JsonArray(practice.symbols.map(::JsonPrimitive)))
            if (practice.missing.isNotEmpty()) put("left_out_no_history", JsonArray(practice.missing.map(::JsonPrimitive)))
            score("result", practice.score)
            put("any_entry_r", round(practice.anyEntryR))
            putJsonArray("periods_old_to_new") { practice.periods.forEach { add(buildJsonObject { numbers(it) }) } }
            if (practice.sides.size > 1) putJsonObject("sides") { practice.sides.forEach { (side, score) -> score(side.name, score) } }
            putJsonObject("regimes") { practice.regimes.forEach { (regime, score) -> score(regime.name, score) } }
            putJsonObject("coins") { practice.coins.forEach { (coin, score) -> score(coin, score) } }
            putJsonObject("exits") { practice.exits.forEach { (exit, count) -> put(exit.name, count) } }
            put("diagnostics", Json.encodeToJsonElement(practice.diagnostics))
            put("ready_for_exam", practice.notReady == null)
            practice.notReady?.let { put("why_not", it) }
            val least = f.rules().r8bMinRr
            if (practice.code.plan.targetR < least) {
                put("order_gate", "base target_r is below $least (R8b). The gate checks each final target after costs.")
            }
        }

    private fun overview() =
        buildJsonObject {
            val all = f.store.strategies()
            val trades = f.store.strategyTrades().groupBy { it.strategyId }
            put("active", all.count { it.active })
            put("room_for", (StrategyLab.MAX_ACTIVE - all.count { it.active }).coerceAtLeast(0))
            putJsonArray("strategies") { all.take(LISTED).forEach { add(line(it, trades[it.id].orEmpty(), all, trades)) } }
        }

    private fun line(
        strategy: Strategy,
        trades: List<StrategyTrade>,
        all: List<Strategy>,
        byStrategy: Map<String, List<StrategyTrade>>,
    ) = buildJsonObject {
        put("id", strategy.id)
        put("name", strategy.name)
        put("status", strategy.status.name)
        strategy.lineage?.let { put("variant_of", it.parentId) }
        val rival = if (strategy.racing) all.firstOrNull { it.id == strategy.lineage?.rival } else null
        if (rival != null) put("race", race(rival, StrategyRace.of(strategy, rival, trades, byStrategy[rival.id].orEmpty())))
        put("how", strategy.how)
        planJson(strategy.plan)
        strategy.steps.lastOrNull()?.let { put("last_step", it.kind.name + (it.note?.let { note -> ": $note" } ?: "")) }
        if (strategy.status != StrategyStatus.REFUSED) score("live", StrategyScore.of(trades))
    }

    /** The shared live window only; the lifetime numbers of the two must not be compared. */
    private fun race(
        rival: Strategy,
        race: StrategyRace,
    ) = buildJsonObject {
        put("against", rival.id)
        put("verdict", race.verdict.name)
        put("family_trial", race.trial)
        put("block_days", race.blockDays)
        put("blocks_that_differ", race.evidence)
        race.nextLook?.let { put("decided_earliest_at", it) }
        if (race.evidence > 0) put("gain_r_per_block", round(race.gain))
        race.needed?.let { put("needed_r_per_block", round(it)) }
        score("variant", race.own)
        score("incumbent", race.other)
    }

    private fun detail(
        strategy: Strategy,
        context: String,
    ) = buildJsonObject {
        val all = f.store.strategies()
        val everyTrade = f.store.strategyTrades().groupBy { it.strategyId }
        val trades = everyTrade[strategy.id].orEmpty()
        val gap = ExecutionLab.gap(trades, f.store.positions(Kind.REAL), f.store.proposals(Int.MAX_VALUE), context)
        put("execution_gap", Json.encodeToJsonElement(gap))
        line(strategy, trades, all, everyTrade).forEach { (key, value) -> put(key, value) }
        put("idea", strategy.idea)
        put("coins", JsonArray(strategy.symbols.map(::JsonPrimitive)))
        put("created", FuturesReadModel.iso(strategy.createdAt))
        score("practice", strategy.exam.practice)
        strategy.exam.diagnostics?.let { put("diagnostics", Json.encodeToJsonElement(it)) }
        put("live_trades_needed_for_a_verdict", StrategyJudge.MIN_LIVE)
        putJsonObject("live_regimes") {
            trades.filter { it.counts }.groupBy { it.regime }.forEach { (regime, rows) ->
                score(regime.name, StrategyScore.of(rows))
            }
        }
        put(
            "trades",
            buildJsonArray {
                trades.take(TRADES).forEach { t ->
                    add(
                        buildJsonObject {
                            put("symbol", t.symbol)
                            put("side", t.side.name)
                            put("regime", t.regime.name)
                            put("entry_at", FuturesReadModel.iso(t.entryAt))
                            put("r", round(t.r))
                            put("end", t.reason?.name ?: "OPEN")
                        },
                    )
                }
            },
        )
    }

    private companion object {
        const val LISTED = 20
        const val TRADES = 20
    }
}

/** The agent puts a strategy to its exam, or ends one (ADR-0080). */
internal class FuturesStrategyTool(f: Futures) : StrategyTool(f) {
    override val name = "futures_strategy"
    override val description =
        """
        Put a strategy you developed in futures_lab to work, or end one. No approval is needed; the user is told.
        kind SAVE: the strategy takes its only exam on the sealed newest 30 % of the history. Passed: it is followed with
        virtual trades on live prices, and after at least 20 of them that stand out from luck it counts as proven; from then
        on its gated signals can submit orders if automatic entry is enabled. Failed: it is kept as refused, and you are told
        why but not the numbers, so the next rule is not fitted to them. A refused idea is not retried with small changes.
        Needs name (short, in the user's language), how (one plain sentence a layman understands, in the user's language),
        idea (why the market should pay for this), and the same rule fields as futures_lab.
        Choose stop_atr, target_r and wait_minutes (integer >= 11 for an unfilled entry).
        Carry over adaptive_exits and regimes from the tested rule.
        With parent_id it is a variant of that running strategy: give only the fields that change. It takes the same exam,
        then races its parent with virtual trades on the same live candles. It replaces the parent only when it earned
        clearly more over enough independent blocks of days, and each further variant of a family has to show more. A proven
        parent is replaced only by a variant that carries its own live proof. Until then the parent keeps its place.
        kind SET_WAIT: set wait_minutes for future entries of active strategy_id. Existing orders keep their deadlines.
        kind RETIRE: ends strategy_id with a reason. Losing strategies are also retired by the app.
        Policy: runs directly.
        """.trimIndent()
    override val risk = Risk.WRITE
    override val allowed =
        setOf("kind", "name", "how", "idea", "tf", "long", "short", "stop_atr", "target_r", "max_bars", "wait_minutes", "adaptive_exits", "regimes", "parent_id", "symbols", "strategy_id", "reason")
    override val inputSchema =
        schema(listOf("kind")) {
            putJsonObject("kind") {
                put("type", "string")
                putJsonArray("enum") { listOf("SAVE", "SET_WAIT", "RETIRE").forEach { add(JsonPrimitive(it)) } }
            }
            str("name")
            str("how")
            str("idea")
            planProperties()
            str("strategy_id")
            str("reason")
        }

    override suspend fun run(args: JsonObject): ToolResult =
        when (args.text("kind", true)!!.trim().uppercase(Locale.ROOT)) {
            "SAVE" -> save(args)
            "SET_WAIT" -> changeWait(args)
            "RETIRE" -> retire(args)
            else -> throw ToolArgumentException("kind must be SAVE, SET_WAIT or RETIRE")
        }

    private fun save(args: JsonObject): ToolResult {
        val strategy =
            try {
                val parent = args.parent()
                if (parent == null && ("stop_atr" !in args || "target_r" !in args)) {
                    throw ToolArgumentException("choose stop_atr and target_r before SAVE")
                }
                f.strategyLab().submit(
                    StrategyDraft(
                        name = args.text("name", true)!!,
                        how = args.text("how", true)!!,
                        idea = args.text("idea", true)!!,
                        plan = args.plan(parent?.plan),
                        symbols = if (parent == null) args.coins() else parent.symbols,
                        parentId = parent?.id,
                    ),
                )
            } catch (e: StrategyRuleException) {
                return ToolResult("NOT_EXAMINED: ${e.message}", Effect.FAILED)
            }
        val text =
            when (strategy.steps.last().kind) {
                StrategyStepKind.PASSED ->
                    if (strategy.racing) {
                        "${strategy.id} passed the sealed exam and now races ${strategy.lineage?.rival} on the same live prices, " +
                            "as try ${strategy.lineage?.trial} of its family. The app decides; until then ${strategy.lineage?.rival} stays."
                    } else {
                        "${strategy.id} passed the sealed exam and is on trial now: it trades virtually on live prices. " +
                            "The app judges it after ${StrategyJudge.MIN_LIVE} closed trades. It is not proven yet; do not call it profitable."
                    }
                StrategyStepKind.FAILED_FEW -> "${strategy.id} failed: too few trades in the sealed part to judge it. It is refused."
                StrategyStepKind.FAILED_LOSS -> "${strategy.id} failed: it lost on the sealed part. It is refused; look for a different idea."
                else ->
                    "${strategy.id} failed: on the sealed part it did no better than entering at any moment with the same exits. " +
                        "It is refused; look for a different idea."
            }
        return ToolResult(text, Effect.CHANGED)
    }

    private fun changeWait(args: JsonObject): ToolResult {
        val id = args.text("strategy_id", true)!!.trim().uppercase(Locale.ROOT)
        val minutes = args.entryWait()
        f.strategyLab().setEntryWait(id, minutes) ?: return ToolResult("no active strategy $id", Effect.FAILED)
        return ToolResult("$id future entry wait_minutes=$minutes. Existing orders unchanged.", Effect.CHANGED)
    }

    private fun retire(args: JsonObject): ToolResult {
        val id = args.text("strategy_id", true)!!.trim().uppercase(Locale.ROOT)
        val reason = args.text("reason", true)!!.trim()
        if (reason.isEmpty()) throw ToolArgumentException("reason is required")
        val strategy =
            try {
                f.strategyLab().retire(id, StrategyStepKind.RETIRED_BY_AGENT, reason.take(StrategyLab.MAX_HOW))
            } catch (e: StrategyRuleException) {
                return ToolResult("NOT_RETIRED: ${e.message}", Effect.FAILED)
            } ?: return ToolResult("no active strategy $id", Effect.FAILED)
        return ToolResult("${strategy.id} (${strategy.name}) is retired. Its trades stay in the history.", Effect.CHANGED)
    }
}
