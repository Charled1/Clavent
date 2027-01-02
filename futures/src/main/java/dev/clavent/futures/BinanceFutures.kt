package dev.clavent.futures

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.math.BigDecimal
import java.net.URLEncoder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

sealed class BinanceError(
    msg: String,
) : Exception(msg) {
    class RateLimited : BinanceError("Binance rate limited the request")

    class ClockSkew : BinanceError("Binance rejected the request timestamp")

    class Rejected(
        val code: Int,
        val msg: String,
    ) : BinanceError("Binance rejected the request ($code): $msg") {
        /** The exchange refused it; nothing was executed. Other rejections leave the outcome open. */
        val definite: Boolean get() = (code < 0 && code !in UNCERTAIN_CODES) || code in 400..499

        private companion object {
            val UNCERTAIN_CODES = setOf(-1000, -1001, -1003, -1006, -1007, -1008, -1015)
        }
    }

    class Network : BinanceError("Binance network request failed")

    class BadData : BinanceError("Binance returned invalid data")
}

data class SymbolInfo(
    val symbol: String,
    val qtyStep: Double,
    val tickSize: Double,
    val minNotional: Double,
    val trading: Boolean,
)

data class FuturesAccount(
    val marginBalance: Double,
    val walletBalance: Double,
    val availableBalance: Double,
    val totalUnrealizedProfit: Double,
)

data class ExchangePosition(
    val symbol: String,
    val side: Side,
    val qty: Double,
    val entryPrice: Double,
    val unrealizedPnl: Double,
    val liquidationPrice: Double? = null,
    val markPrice: Double? = null,
    val initialMargin: Double? = null,
)

data class SymbolConfig(
    val symbol: String,
    val leverage: Int,
    val marginType: String,
)

data class ExchangeOrder(
    val orderId: Long,
    val symbol: String,
    val side: String,
    val type: String,
    val stopPrice: Double,
    val price: Double,
    val reduceOnly: Boolean,
    val closePosition: Boolean,
    val status: String,
    val algo: Boolean = false,
    val fixedStopKnown: Boolean = true,
    val activatePrice: Double? = null,
    val callbackRate: Double? = null,
)

data class RealizedPnl(
    val symbol: String,
    val income: Double,
    val time: Long,
    val tradeId: String?,
    val tranId: Long? = null,
    val incomeType: String = "REALIZED_PNL",
)

data class Fill(
    val orderId: Long,
    val symbol: String,
    val side: String,
    val qty: Double,
    val avgPrice: Double,
    val status: String,
    val updatedAt: Long? = null,
)

/** What "Check" shows: the gate's [check] plus whether the key is locked to an IP list (mobile data changes the IP). */
data class KeyStatus(
    val check: KeyCheck,
    val ipRestricted: Boolean = false,
    /** Binance's error code when it refused the key (-1022 bad signature, -2015/-2008 unknown key, IP or permission). */
    val rejectCode: Int? = null,
)

sealed interface KeyCheck {
    object Ok : KeyCheck

    object WithdrawEnabled : KeyCheck

    object FuturesDisabled : KeyCheck

    object Invalid : KeyCheck

    object SkippedOnTestnet : KeyCheck
}

internal data class FuturesClientContext(
    val baseUrl: String,
    val credentials: Pair<String, String>?,
    val id: String,
) {
    override fun toString(): String = "FuturesClientContext(baseUrl=$baseUrl, id=$id)"
}

class BinanceFutures(
    private val http: Http,
    private val baseUrl: () -> String,
    private val key: () -> Pair<String, String>?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val contextMutex: Mutex = Mutex(),
    private val health: KeyHealth? = null,
    private val onKeyAlert: (KeyAlert) -> Unit = {},
) {
    private val json = Json { ignoreUnknownKeys = true }

    val isTestnet: Boolean
        get() = baseUrl().contains("testnet", ignoreCase = true) || baseUrl().contains("demo-fapi", ignoreCase = true)

    suspend fun contextId(): String = contextMutex.withLock { snapshotContext().id }

    suspend fun <T> withSnapshot(block: suspend (BinanceFutures, String) -> T): T =
        contextMutex.withLock {
            val context = snapshotContext()
            val scoped =
                BinanceFutures(
                    http,
                    { context.baseUrl },
                    { context.credentials },
                    clock,
                    health = health,
                    onKeyAlert = onKeyAlert,
                )
            block(scoped, context.id)
        }

    private fun snapshotContext(): FuturesClientContext {
        val endpoint = baseUrl()
        val credentials = key()
        val identity = "$endpoint\u0000${credentials?.first.orEmpty()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return FuturesClientContext(endpoint, credentials, digest.joinToString("") { "%02x".format(it) })
    }

    /** The newest [limit] candles, the last one still forming; with [endTime], the ones opened up to then. */
    fun klines(
        symbol: String,
        tf: Timeframe,
        limit: Int,
        endTime: Long? = null,
    ): List<Candle> =
        publicGet(
            "/fapi/v1/klines",
            listOf("symbol" to symbol, "interval" to tf.binance, "limit" to limit.toString()) +
                listOfNotNull(endTime?.let { "endTime" to it.toString() }),
        ) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val row = element.jsonArray
                Candle(
                    openTime = row[0].jsonPrimitive.long,
                    open = row[1].jsonPrimitive.double,
                    high = row[2].jsonPrimitive.double,
                    low = row[3].jsonPrimitive.double,
                    close = row[4].jsonPrimitive.double,
                    volume = row[5].jsonPrimitive.double,
                    takerBuy = row.getOrNull(9)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.takeIf(Double::isFinite),
                )
            }
        }

    /** 1-minute candles from [startTime] (at most [limit]); only for checking whether a waiting virtual limit was touched. */
    fun minuteKlines(
        symbol: String,
        startTime: Long,
        limit: Int = 1000,
    ): List<Candle> =
        publicGet(
            "/fapi/v1/klines",
            listOf("symbol" to symbol, "interval" to "1m", "startTime" to startTime.toString(), "limit" to limit.toString()),
        ) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val row = element.jsonArray
                Candle(
                    openTime = row[0].jsonPrimitive.long,
                    open = row[1].jsonPrimitive.double,
                    high = row[2].jsonPrimitive.double,
                    low = row[3].jsonPrimitive.double,
                    close = row[4].jsonPrimitive.double,
                    volume = row[5].jsonPrimitive.double,
                    takerBuy = row.getOrNull(9)?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.takeIf(Double::isFinite),
                )
            }
        }

    fun ticker24hPct(symbol: String): Double =
        publicGet("/fapi/v1/ticker/24hr", listOf("symbol" to symbol)) { body ->
            json.parseToJsonElement(body).jsonObject.requiredDouble("priceChangePercent")
        }

    internal fun executionMark(symbol: String): ExecutionMark =
        publicGet("/fapi/v1/premiumIndex", listOf("symbol" to symbol)) { body ->
            val row = json.parseToJsonElement(body).jsonObject
            ExecutionMark(row.requiredString("symbol"), row.requiredDouble("markPrice"), row.requiredLong("time"))
        }

    fun markPrice(symbol: String): Double =
        publicGet("/fapi/v1/premiumIndex", listOf("symbol" to symbol)) { body ->
            json.parseToJsonElement(body).jsonObject.requiredDouble("markPrice")
        }

    internal fun bookQuote(
        symbol: String,
        size: Double,
        funding: Double? = optionalFunding(symbol),
    ): BookQuote {
        return publicGet("/fapi/v1/depth", listOf("symbol" to symbol, "limit" to "100")) { body ->
            val root = body.toObject()

            fun levels(key: String) =
                root.getValue(key).jsonArray.map {
                    val row = it.jsonArray
                    row[0].jsonPrimitive.double to row[1].jsonPrimitive.double
                }
            ExecutionLab.quote(symbol, root.requiredLong("T"), size, levels("bids"), levels("asks"), funding)
        }
    }

    private fun optionalFunding(symbol: String) =
        try {
            fundingBps8h(symbol)
        } catch (_: BinanceError) {
            null
        }

    internal fun interest(symbol: String): List<Pair<Long, Double>> =
        publicGet("/futures/data/openInterestHist", listOf("symbol" to symbol, "period" to "1h", "limit" to "3")) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val row = element.jsonObject
                row.requiredLong("timestamp") to row.requiredDouble("sumOpenInterest")
            }
        }

    /** What the last funding payments came to per eight hours, in basis points: above zero longs pay shorts. Null when unknown. */
    fun fundingBps8h(symbol: String): Double? =
        publicGet("/fapi/v1/fundingRate", listOf("symbol" to symbol, "limit" to "3")) { body ->
            val paid =
                json.parseToJsonElement(body).jsonArray.map { element ->
                    val row = element.jsonObject
                    row.requiredLong("fundingTime") to row.requiredDouble("fundingRate")
                }.sortedBy { it.first }
            // Coins settle every one, two, four or eight hours.
            val every = paid.zipWithNext { a, b -> b.first - a.first }.filter { it > 0 }.minOrNull() ?: FUNDING_PERIOD_MS
            paid.takeIf { it.isNotEmpty() }?.let { rates -> rates.map { it.second }.average() * 10_000 * FUNDING_PERIOD_MS / every }
        }

    /** Each funding payment of [symbol] since [from], oldest first: its time and rate. */
    fun fundingRates(
        symbol: String,
        from: Long,
    ): List<Pair<Long, Double>> =
        publicGet(
            "/fapi/v1/fundingRate",
            listOf("symbol" to symbol, "startTime" to from.toString(), "limit" to FundingHistory.PAGE.toString()),
        ) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val row = element.jsonObject
                row.requiredLong("fundingTime") to row.requiredDouble("fundingRate")
            }.sortedBy { it.first }
        }

    /** Mark prices for many symbols in one call (the premium index without a symbol lists every symbol). */
    fun markPrices(symbols: Set<String>): Map<String, Double> {
        val wanted = symbols.map { it.uppercase() }.toSet()
        if (wanted.isEmpty()) return emptyMap()
        // A single cockpit row needs only one quote, not the whole exchange every five seconds.
        wanted.singleOrNull()?.let { symbol ->
            return publicGet("/fapi/v1/premiumIndex", listOf("symbol" to symbol)) { body ->
                val row = json.parseToJsonElement(body).jsonObject
                if (row.requiredString("symbol").uppercase() != symbol) throw BinanceError.BadData()
                mapOf(symbol to row.requiredDouble("markPrice"))
            }
        }
        return publicGet("/fapi/v1/premiumIndex", emptyList()) { body ->
            json.parseToJsonElement(body).jsonArray.mapNotNull { element ->
                val row = element.jsonObject
                val symbol = row.requiredString("symbol").uppercase()
                if (symbol in wanted) symbol to row.requiredDouble("markPrice") else null
            }.toMap()
        }
    }

    /** The automatic watchlist (public data, no key): see [TopSymbols]. */
    fun topUsdtPerpetuals(n: Int = TopSymbols.COUNT): List<String> {
        val tickers = publicGet("/fapi/v1/ticker/24hr", emptyList()) { it }
        val info = publicGet("/fapi/v1/exchangeInfo", emptyList()) { it }
        return TopSymbols.rank(tickers, info, n)
    }

    fun symbolInfo(symbol: String): SymbolInfo =
        publicGet("/fapi/v1/exchangeInfo", listOf("symbol" to symbol)) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            val item =
                root.requiredArray("symbols").firstOrNull {
                    it.jsonObject.requiredString("symbol").equals(symbol, ignoreCase = true)
                }?.jsonObject ?: throw BinanceError.BadData()
            val filters = item.requiredArray("filters").map { it.jsonObject }

            fun filter(type: String): JsonObject? = filters.firstOrNull { it.requiredString("filterType") == type }
            val lot = filter("LOT_SIZE") ?: throw BinanceError.BadData()
            val price = filter("PRICE_FILTER") ?: throw BinanceError.BadData()
            val minNotional = filter("MIN_NOTIONAL") ?: throw BinanceError.BadData()
            val info =
                SymbolInfo(
                    symbol = item.requiredString("symbol"),
                    qtyStep = lot.requiredDouble("stepSize"),
                    tickSize = price.requiredDouble("tickSize"),
                    minNotional = minNotional.requiredDouble("notional"),
                    trading = item.requiredString("status") == "TRADING",
                )
            if (!info.qtyStep.isFinite() || info.qtyStep <= 0.0 ||
                !info.tickSize.isFinite() || info.tickSize <= 0.0 ||
                !info.minNotional.isFinite() || info.minNotional < 0.0
            ) {
                throw BinanceError.BadData()
            }
            info
        }

    fun account(): FuturesAccount =
        signedGet("/fapi/v2/account", emptyList()) { body ->
            val root = json.parseToJsonElement(body).jsonObject
            FuturesAccount(
                marginBalance = root.requiredDouble("totalMarginBalance"),
                walletBalance = root.requiredDouble("totalWalletBalance"),
                availableBalance = root.requiredDouble("availableBalance"),
                totalUnrealizedProfit = root.requiredDouble("totalUnrealizedProfit"),
            )
        }

    fun positions(): List<ExchangePosition> =
        signedGet("/fapi/v3/positionRisk", emptyList()) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val root = element.jsonObject
                val amount = root.requiredDouble("positionAmt")
                val positionSide = root.optionalString("positionSide")
                val side =
                    when {
                        positionSide.equals("LONG", ignoreCase = true) -> Side.LONG
                        positionSide.equals("SHORT", ignoreCase = true) -> Side.SHORT
                        amount > 0.0 -> Side.LONG
                        else -> Side.SHORT
                    }
                ExchangePosition(
                    symbol = root.requiredString("symbol"),
                    side = side,
                    qty = abs(amount),
                    entryPrice = root.requiredDouble("entryPrice"),
                    unrealizedPnl = root.requiredDouble("unRealizedProfit"),
                    liquidationPrice = root.optionalDouble("liquidationPrice")?.takeIf { it > 0.0 },
                    markPrice = root.optionalDouble("markPrice"),
                    initialMargin = root.optionalDouble("initialMargin"),
                )
            }
        }

    fun openOrders(): List<ExchangeOrder> =
        signedGet("/fapi/v1/openOrders", emptyList()) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val root = element.jsonObject
                val type = root.requiredString("type")
                val stopPrice = root.optionalDouble("stopPrice") ?: 0.0
                ExchangeOrder(
                    orderId = root.requiredLong("orderId"),
                    symbol = root.requiredString("symbol"),
                    side = root.requiredString("side"),
                    type = type,
                    stopPrice = stopPrice,
                    price = root.optionalDouble("price") ?: 0.0,
                    reduceOnly = root.optionalBoolean("reduceOnly") ?: false,
                    closePosition = root.optionalBoolean("closePosition") ?: false,
                    status = root.requiredString("status"),
                    fixedStopKnown =
                        type != "TRAILING_STOP_MARKET" &&
                            (type !in setOf("STOP_MARKET", "STOP", "TAKE_PROFIT_MARKET", "TAKE_PROFIT") || stopPrice > 0.0),
                    activatePrice = root.optionalDouble("activatePrice"),
                    callbackRate = root.optionalDouble("callbackRate"),
                )
            }
        }

    fun openAlgoOrders(): List<ExchangeOrder> =
        signedGet("/fapi/v1/openAlgoOrders", listOf("algoType" to "CONDITIONAL")) { body ->
            json.parseToJsonElement(body).jsonArray.map { element ->
                val root = element.jsonObject
                ExchangeOrder(
                    orderId = root.requiredLong("algoId"),
                    symbol = root.requiredString("symbol"),
                    side = root.requiredString("side"),
                    type = root.requiredString("orderType"),
                    stopPrice = root.optionalDouble("triggerPrice") ?: 0.0,
                    price = root.optionalDouble("price") ?: 0.0,
                    reduceOnly = root.optionalBoolean("reduceOnly") ?: false,
                    closePosition = root.optionalBoolean("closePosition") ?: false,
                    status = root.requiredString("algoStatus"),
                    algo = true,
                    fixedStopKnown =
                        root.requiredString("orderType") != "TRAILING_STOP_MARKET" &&
                            root.optionalDouble("triggerPrice")?.let { it > 0.0 } == true,
                    activatePrice = root.optionalDouble("activatePrice"),
                    callbackRate = root.optionalDouble("callbackRate"),
                )
            }
        }

    fun symbolConfig(symbol: String): SymbolConfig =
        signedGet("/fapi/v1/symbolConfig", listOf("symbol" to symbol)) { body ->
            val root =
                json.parseToJsonElement(body).jsonArray.firstOrNull {
                    it.jsonObject.requiredString("symbol").equals(symbol, ignoreCase = true)
                }?.jsonObject ?: throw BinanceError.BadData()
            SymbolConfig(
                symbol = root.requiredString("symbol"),
                leverage = root.requiredLong("leverage").toInt(),
                marginType = root.requiredString("marginType"),
            )
        }

    /** Sets [symbol]'s leverage on the exchange (Binance keeps it per symbol). */
    fun setLeverage(
        symbol: String,
        leverage: Int,
    ) {
        signedPost("/fapi/v1/leverage", listOf("symbol" to symbol, "leverage" to leverage.toString())) { }
    }

    /** Sets [symbol]'s margin type; [mode] is the app's "cross" or "isolated". */
    fun setMarginType(
        symbol: String,
        mode: String,
    ) {
        val type = if (mode.equals("isolated", ignoreCase = true)) "ISOLATED" else "CROSSED"
        signedPost("/fapi/v1/marginType", listOf("symbol" to symbol, "marginType" to type)) { }
    }

    fun positionMode(): Boolean =
        signedGet("/fapi/v1/positionSide/dual", emptyList()) { body ->
            json.parseToJsonElement(body).jsonObject.requiredBoolean("dualSidePosition")
        }

    fun income(
        sinceMs: Long,
        incomeTypes: List<String> = listOf("REALIZED_PNL"),
    ): List<RealizedPnl> {
        val now = clock()
        val rows = mutableListOf<RealizedPnl>()
        val seen = mutableSetOf<String>()
        val inUsdt = mutableMapOf<String, Double?>()
        for (incomeType in incomeTypes) {
            var start = maxOf(sinceMs, now - INCOME_KEPT_MS)
            while (start <= now) {
                // The page's own size and last time, before any row is left out: they say whether another page follows.
                var size = 0
                var last = 0L
                val page =
                    signedGet(
                        "/fapi/v1/income",
                        listOf(
                            "incomeType" to incomeType,
                            "startTime" to start.toString(),
                            "endTime" to now.toString(),
                            "limit" to "1000",
                        ),
                    ) { body ->
                        val all = json.parseToJsonElement(body).jsonArray
                        size = all.size
                        last = all.maxOfOrNull { it.jsonObject.requiredLong("time") } ?: 0L
                        all.mapNotNull { element ->
                            val root = element.jsonObject
                            val asset = root.optionalString("asset") ?: "USDT"
                            // A fee paid in another coin (BNB) is still a cost of the trade: at today's price, as the exchange gives no older one here.
                            val rate =
                                when {
                                    asset == "USDT" -> 1.0
                                    incomeType == "COMMISSION" -> inUsdt.getOrPut(asset) { runCatching { markPrice("${asset}USDT") }.getOrNull() }
                                    else -> null
                                } ?: return@mapNotNull null
                            if (incomeType in setOf("FUNDING_FEE", "TRANSFER") && root.optionalString("incomeType") != incomeType) return@mapNotNull null
                            RealizedPnl(
                                symbol = root.requiredString("symbol"),
                                income = root.requiredDouble("income") * rate,
                                time = root.requiredLong("time"),
                                tradeId = root.optionalString("tradeId")?.takeIf { it.isNotBlank() },
                                tranId = root.optionalLong("tranId"),
                                incomeType = root.optionalString("incomeType") ?: incomeType,
                            )
                        }
                    }
                page.forEach { row ->
                    val id = row.tranId?.toString() ?: row.tradeId ?: "${row.symbol}-${row.time}-${row.income}"
                    if (seen.add("${row.incomeType}:$id")) rows += row
                }
                if (size < 1000) break
                // Rows of the same millisecond can fall on two pages; the ones already read are skipped above.
                val next = if (last > start) last else last + 1
                if (next <= start) break
                start = next
            }
        }
        return rows.sortedWith(compareBy<RealizedPnl> { it.time }.thenBy { it.incomeType })
    }

    /** A limit entry the exchange drops by itself at [goodTill] (GTD keeps whole seconds only). */
    fun limitOrder(
        symbol: String,
        side: Side,
        qty: Double,
        price: Double,
        goodTill: Long,
        clientOrderId: String,
    ) {
        signedPost(
            "/fapi/v1/order",
            listOf(
                "symbol" to symbol,
                "side" to side.entryOrderSide(),
                "type" to "LIMIT",
                "timeInForce" to "GTD",
                "price" to number(price),
                "quantity" to number(qty),
                "goodTillDate" to (goodTill / 1_000 * 1_000).toString(),
                "newClientOrderId" to clientOrderId,
            ),
        ) { }
    }

    /** Closes the whole position at [stopPrice], or only reduces it by [qty] when that is given. */
    fun stopMarketClose(
        symbol: String,
        side: Side,
        stopPrice: Double,
        clientAlgoId: String? = null,
        qty: Double? = null,
    ): String = protectiveOrder("STOP_MARKET", symbol, side, stopPrice, clientAlgoId, qty)

    /** Closes the whole position at [price], or only reduces it by [qty] when that is given. */
    fun takeProfitClose(
        symbol: String,
        side: Side,
        price: Double,
        clientAlgoId: String? = null,
        qty: Double? = null,
    ): String = protectiveOrder("TAKE_PROFIT_MARKET", symbol, side, price, clientAlgoId, qty)

    private fun protectiveOrder(
        type: String,
        symbol: String,
        side: Side,
        trigger: Double,
        clientAlgoId: String?,
        qty: Double?,
    ): String =
        signedPost(
            "/fapi/v1/algoOrder",
            buildList {
                add("algoType" to "CONDITIONAL")
                add("symbol" to symbol)
                add("side" to side.closeOrderSide())
                add("type" to type)
                add("triggerPrice" to number(trigger))
                if (qty == null) {
                    add("closePosition" to "true")
                } else {
                    add("quantity" to number(qty))
                    add("reduceOnly" to "true")
                }
                clientAlgoId?.let { add("clientAlgoId" to it) }
            },
        ) { it.toObject().requiredString("algoId") }

    fun cancelOrder(
        symbol: String,
        orderId: Long,
    ) {
        signedRequest(
            "DELETE",
            "/fapi/v1/order",
            listOf("symbol" to symbol, "orderId" to orderId.toString()),
        ) { }
    }

    fun cancelAlgoOrder(algoId: Long) {
        signedRequest(
            "DELETE",
            "/fapi/v1/algoOrder",
            listOf("algoId" to algoId.toString()),
        ) { }
    }

    fun cancelOrderByClientOrderId(
        symbol: String,
        clientOrderId: String,
    ) {
        signedRequest(
            "DELETE",
            "/fapi/v1/order",
            listOf("symbol" to symbol, "origClientOrderId" to clientOrderId),
        ) { }
    }

    fun orderByClientOrderId(
        symbol: String,
        clientOrderId: String,
    ): Fill =
        signedGet(
            "/fapi/v1/order",
            listOf("symbol" to symbol, "origClientOrderId" to clientOrderId),
        ) { it.toFill() }

    fun closeMarket(
        symbol: String,
        side: Side,
        qty: Double,
        clientOrderId: String? = null,
    ): Fill =
        signedPost(
            "/fapi/v1/order",
            buildList {
                add("symbol" to symbol)
                add("side" to side.closeOrderSide())
                add("type" to "MARKET")
                add("quantity" to number(qty))
                add("reduceOnly" to "true")
                add("newOrderRespType" to "RESULT")
                clientOrderId?.let { add("newClientOrderId" to it) }
            },
        ) { it.toFill() }

    fun checkKey(baseUrl: String = this.baseUrl()): KeyCheck {
        if (baseUrl.contains("testnet", ignoreCase = true) || baseUrl.contains("demo-fapi", ignoreCase = true)) {
            return KeyCheck.SkippedOnTestnet
        }
        if (key() == null) return KeyCheck.Invalid
        return try {
            signedGet(
                "/sapi/v1/account/apiRestrictions",
                emptyList(),
                host = "https://api.binance.com",
            ) { body ->
                val root = json.parseToJsonElement(body).jsonObject
                when {
                    root.requiredBoolean("enableWithdrawals") -> KeyCheck.WithdrawEnabled
                    !root.requiredBoolean("enableFutures") -> KeyCheck.FuturesDisabled
                    else -> KeyCheck.Ok
                }
            }
        } catch (_: BinanceError.Rejected) {
            KeyCheck.Invalid
        }
    }

    /** [baseUrl]'s account balances with [credentials] (read only), for the wallet card. Only the active key reports to [KeyHealth]. */
    fun wallet(
        baseUrl: String,
        credentials: Pair<String, String>?,
    ): WalletRead {
        if (credentials == null || credentials.first.isBlank() || credentials.second.isBlank()) return WalletRead.NoKey
        val own = credentials == key()
        val scoped = BinanceFutures(http, { baseUrl }, { credentials }, clock, health = if (own) health else null, onKeyAlert = if (own) onKeyAlert else { _ -> })
        return try {
            WalletRead.Ok(scoped.account())
        } catch (rejected: BinanceError.Rejected) {
            if (rejected.code < 0 && rejected.code != -1) WalletRead.Refused(rejected.code) else WalletRead.Failed
        } catch (_: BinanceError) {
            WalletRead.Failed
        }
    }

    /**
     * Checks [credentials] against [baseUrl]'s account: on the real endpoint the key's restrictions (including the IP
     * lock), on the demo endpoint a signed read-only call. Only the active key reports to [KeyHealth].
     */
    fun keyStatus(
        baseUrl: String,
        credentials: Pair<String, String>?,
    ): KeyStatus {
        if (credentials == null || credentials.first.isBlank() || credentials.second.isBlank()) return KeyStatus(KeyCheck.Invalid)
        val own = credentials == key()
        val scoped = BinanceFutures(http, { baseUrl }, { credentials }, clock, health = if (own) health else null, onKeyAlert = if (own) onKeyAlert else { _ -> })
        return try {
            if (isTestnetUrl(baseUrl)) {
                scoped.signedGet("/fapi/v2/balance", emptyList()) { }
                KeyStatus(KeyCheck.Ok)
            } else {
                scoped.signedGet("/sapi/v1/account/apiRestrictions", emptyList(), host = "https://api.binance.com") { body ->
                    val root = json.parseToJsonElement(body).jsonObject
                    val check =
                        when {
                            root.requiredBoolean("enableWithdrawals") -> KeyCheck.WithdrawEnabled
                            !root.requiredBoolean("enableFutures") -> KeyCheck.FuturesDisabled
                            else -> KeyCheck.Ok
                        }
                    KeyStatus(check, (root["ipRestrict"] as? JsonPrimitive)?.contentOrNull == "true")
                }
            }
        } catch (rejected: BinanceError.Rejected) {
            KeyStatus(KeyCheck.Invalid, rejectCode = rejected.code.takeIf { it < 0 && it != -1 })
        }
    }

    /** The active key on the real endpoint, for the scan gate; null on the demo endpoint (no IP rule there). */
    fun activeKeyStatus(): KeyStatus? = baseUrl().takeUnless(::isTestnetUrl)?.let { keyStatus(it, key()) }

    private fun isTestnetUrl(url: String) = url.contains("testnet", ignoreCase = true) || url.contains("demo-fapi", ignoreCase = true)

    private fun <T> publicGet(
        path: String,
        params: List<Pair<String, String>>,
        parse: (String) -> T,
    ): T = request("GET", url(baseUrl(), path, params), parse = parse)

    private fun <T> signedGet(
        path: String,
        params: List<Pair<String, String>>,
        host: String = baseUrl(),
        parse: (String) -> T,
    ): T = signedRequest("GET", path, params, host, parse)

    private fun <T> signedPost(
        path: String,
        params: List<Pair<String, String>>,
        parse: (String) -> T,
    ): T = signedRequest("POST", path, params, baseUrl(), parse)

    private fun <T> signedRequest(
        method: String,
        path: String,
        params: List<Pair<String, String>>,
        host: String = baseUrl(),
        parse: (String) -> T,
    ): T {
        val credentials = key()
        if (credentials == null || credentials.first.isBlank() || credentials.second.isBlank()) {
            throw BinanceError.Rejected(-1, "API key is missing")
        }
        val (apiKey, secret) = credentials
        val signedParams = params + listOf("timestamp" to clock().toString(), "recvWindow" to "5000")
        val query = query(signedParams)
        val signature = sign(query, secret)
        val requestUrl = url(host, path)
        val accepted = { health?.succeeded() ?: Unit }
        return try {
            if (method == "POST") {
                request(method, requestUrl, mapOf("X-MBX-APIKEY" to apiKey), "$query&signature=$signature", accepted, parse)
            } else {
                request(method, "$requestUrl?$query&signature=$signature", mapOf("X-MBX-APIKEY" to apiKey), accepted = accepted, parse = parse)
            }
        } catch (rejected: BinanceError.Rejected) {
            if (rejected.code in KeyHealth.KEY_REJECTED_CODES) health?.rejected(rejected.msg)?.let(onKeyAlert)
            throw rejected
        }
    }

    private fun <T> request(
        method: String,
        requestUrl: String,
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        accepted: () -> Unit = {},
        parse: (String) -> T,
    ): T {
        val response =
            try {
                http.request(method, requestUrl, headers, body)
            } catch (_: IOException) {
                throw BinanceError.Network()
            }
        val errorObject =
            runCatching { json.parseToJsonElement(response.body) as? JsonObject }.getOrNull()
        val errorCode = errorObject?.optionalInt("code")
        if (errorCode == -1021) throw BinanceError.ClockSkew()
        if (response.code == 418 || response.code == 429) throw BinanceError.RateLimited()
        if (response.code !in 200..299 || (errorCode != null && errorCode < 0)) {
            val message = errorObject?.optionalString("msg") ?: "HTTP ${response.code}"
            throw BinanceError.Rejected(errorCode ?: response.code, redact(message))
        }
        accepted()
        return try {
            parse(response.body)
        } catch (error: BinanceError) {
            throw error
        } catch (_: Exception) {
            throw BinanceError.BadData()
        }
    }

    private fun redact(message: String): String {
        var safe = message.take(240)
        val credentials = runCatching { key() }.getOrNull()
        if (credentials != null) {
            if (credentials.first.isNotBlank()) safe = safe.replace(credentials.first, "[redacted]")
            if (credentials.second.isNotBlank()) safe = safe.replace(credentials.second, "[redacted]")
        }
        return safe
    }

    private fun url(
        host: String,
        path: String,
        params: List<Pair<String, String>> = emptyList(),
    ): String {
        val base = host.trimEnd('/') + path
        return if (params.isEmpty()) base else "$base?${query(params)}"
    }

    private fun query(params: List<Pair<String, String>>): String =
        params.joinToString("&") { (name, value) ->
            "${encode(name)}=${encode(value)}"
        }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    private fun number(value: Double): String = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

    private fun String.toObject(): JsonObject = json.parseToJsonElement(this).jsonObject

    private fun String.toFill(): Fill {
        val root = toObject()
        return Fill(
            orderId = root.requiredLong("orderId"),
            symbol = root.requiredString("symbol"),
            side = root.requiredString("side"),
            qty = root.requiredDouble("executedQty"),
            avgPrice = root.requiredDouble("avgPrice"),
            status = root.requiredString("status"),
            updatedAt = root.optionalLong("updateTime"),
        )
    }

    private fun JsonObject.requiredString(name: String): String = get(name)?.jsonPrimitive?.contentOrNull ?: throw BinanceError.BadData()

    private fun JsonObject.optionalString(name: String): String? = get(name)?.jsonPrimitive?.contentOrNull

    private fun JsonObject.requiredDouble(name: String): Double = requiredString(name).toDoubleOrNull() ?: throw BinanceError.BadData()

    private fun JsonObject.optionalDouble(name: String): Double? = optionalString(name)?.toDoubleOrNull()

    private fun JsonObject.requiredLong(name: String): Long = requiredString(name).toLongOrNull() ?: throw BinanceError.BadData()

    private fun JsonObject.optionalInt(name: String): Int? = optionalString(name)?.toIntOrNull()

    private fun JsonObject.optionalLong(name: String): Long? = optionalString(name)?.toLongOrNull()

    private fun JsonObject.requiredBoolean(name: String): Boolean =
        when (requiredString(name).lowercase()) {
            "true" -> true
            "false" -> false
            else -> throw BinanceError.BadData()
        }

    private fun JsonObject.optionalBoolean(name: String): Boolean? =
        when (optionalString(name)?.lowercase()) {
            "true" -> true
            "false" -> false
            null -> null
            else -> throw BinanceError.BadData()
        }

    private fun JsonObject.requiredArray(name: String): JsonArray = get(name) as? JsonArray ?: throw BinanceError.BadData()

    companion object {
        /** The exchange keeps about three months of income and refuses a look further back. */
        private const val INCOME_KEPT_MS = 80L * 24 * 3_600_000

        fun sign(
            query: String,
            secret: String,
        ): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(query.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }
    }
}

/** Funding rates are compared over eight hours, whatever a coin's own interval is. */
internal const val FUNDING_PERIOD_MS = 28_800_000L

internal val ExchangeOrder.isProtective: Boolean
    get() = reduceOnly || closePosition

internal fun ExchangeOrder.isStopFor(position: ExchangePosition): Boolean =
    isProtective && type in setOf("STOP_MARKET", "STOP", "TRAILING_STOP_MARKET") &&
        side.equals(position.side.closeOrderSide(), ignoreCase = true)

internal fun ExchangeOrder.isTakeProfitFor(position: ExchangePosition): Boolean =
    isProtective && type in setOf("TAKE_PROFIT_MARKET", "TAKE_PROFIT") &&
        side.equals(position.side.closeOrderSide(), ignoreCase = true)

internal fun ExchangeOrder.isProtectiveFor(position: ExchangePosition): Boolean = isProtective && side.equals(position.side.closeOrderSide(), ignoreCase = true)

private fun Side.entryOrderSide(): String = if (this == Side.LONG) "BUY" else "SELL"

private fun Side.closeOrderSide(): String = if (this == Side.LONG) "SELL" else "BUY"
