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
        put(
            "management",
            schema(PLAN_FIELDS.keys.toList()) {
                for ((name, meaning) in PLAN_FIELDS) {
                    putJsonObject(name) {
                        put("type", if (name in PLAN_WHOLE) "integer" else "number")
                        put("description", meaning)
                    }
                }
            },
        )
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

internal class MarketDataTool(f: Futures) : FuturesTool(f) {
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

    /** The same reading for the judges (ADR-0128), who have no tools. */
    suspend fun read(args: JsonObject): ToolResult = run(args)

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
        if (candles.isEmpty()) return ToolResult("No candles returned for $symbol", Effect.FAILED)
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
                    val reading =
                        MarketIntelligence.reading(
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

    private fun <T> optional(fetch: () -> T): T? =
        try {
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

internal fun two(value: Double) = String.format(Locale.ROOT, "%.2f", value)
