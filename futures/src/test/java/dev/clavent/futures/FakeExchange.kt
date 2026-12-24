package dev.clavent.futures

import java.math.BigDecimal
import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.sign

/**
 * A small Binance for one symbol: a position, its protective orders, its hourly candles and its income. It refuses what
 * the real one refuses, so the tests see the same answers without sending an order anywhere.
 */
class FakeExchange(
    private val now: () -> Long,
) : Http {
    data class Order(
        val id: Long,
        val type: String,
        val side: String,
        val trigger: Double,
        /** Null for an order that closes the whole position. */
        val qty: Double?,
    )

    data class Call(
        val method: String,
        val path: String,
        val params: Map<String, String>,
    )

    /** An order in the exchange's history, found by the id the app gave it. */
    data class Past(
        val qty: Double,
        val price: Double,
        val status: String,
        /** When it last changed; null leaves the time out of the answer. */
        val at: Long? = null,
    )

    private data class Income(
        val type: String,
        val amount: Double,
        val at: Long,
        val id: Long,
    )

    val symbol = "LINKUSDT"

    /** Signed size: above zero long, below zero short. */
    var amount = 0.0
    var entry = 100.0
    var price = 100.0

    /** Closed hourly candles as closing prices, the newest last. */
    var closes: List<Double> = List(40) { 100.0 }
    val orders = mutableListOf<Order>()
    val calls = mutableListOf<Call>()
    val history = mutableMapOf<String, Past>()
    var step = "0.01"
    var tick = "0.01"
    var fundingRate = "0.0001"

    /** Looks at a request before it is answered: an answer replaces the normal one, an exception is a lost connection. */
    var before: (Call) -> HttpResponse? = { null }

    /** Runs once the request took effect; an exception here is an answer that never arrived. */
    var after: (Call) -> Unit = {}

    /** The position was once protected and then stood without a stop, if only between two requests. */
    var unprotected = false
        private set
    private var wasProtected = false
    private val income = mutableListOf<Income>()
    private var nextId = 1_000L

    val stops get() = orders.filter { it.type == "STOP_MARKET" }
    val targets get() = orders.filter { it.type == "TAKE_PROFIT_MARKET" }
    val sent get() = calls.filter { it.method != "GET" }

    fun open(
        side: Side,
        qty: Double,
        stop: Double,
        target: Double,
    ) {
        amount = if (side == Side.LONG) qty else -qty
        orders += Order(nextId++, "STOP_MARKET", closing(), stop, null)
        orders += Order(nextId++, "TAKE_PROFIT_MARKET", closing(), target, null)
    }

    /** The exchange closes what is left at [at], the way a triggered order does. */
    fun trigger(at: Double) {
        reduce(abs(amount), at)
    }

    /** The waiting entry [id] fills [qty] more at [entry]. */
    fun fillEntry(
        id: String,
        side: Side,
        qty: Double,
        status: String,
    ) {
        val before = history[id]?.qty ?: 0.0
        history[id] = Past(before + qty, entry, status, now())
        amount += if (side == Side.LONG) qty else -qty
    }

    private fun closing() = if (amount > 0) "SELL" else "BUY"

    private fun reduce(
        qty: Double,
        at: Double,
    ): Double {
        val filled = minOf(qty, abs(amount))
        income += Income("REALIZED_PNL", (at - entry) * filled * amount.sign, now(), nextId++)
        income += Income("COMMISSION", -at * filled * 0.0005, now(), nextId++)
        amount = BigDecimal.valueOf(amount).subtract(BigDecimal.valueOf(filled * amount.sign)).toDouble()
        if (amount == 0.0) orders.clear()
        return filled
    }

    override fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): HttpResponse {
        val query = listOfNotNull(url.substringAfter('?', "").ifEmpty { null }, body).joinToString("&")
        val params =
            query.split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val call = Call(method, url.substringBefore('?').substringAfter(".com"), params)
        calls += call
        val answer = before(call) ?: answer(call)
        if (stops.isNotEmpty()) wasProtected = true
        if (wasProtected && amount != 0.0 && stops.isEmpty()) unprotected = true
        after(call)
        return answer
    }

    private fun answer(call: Call): HttpResponse =
        when (call.method to call.path) {
            "GET" to "/fapi/v1/positionSide/dual" -> ok("""{"dualSidePosition":false}""")
            "GET" to "/fapi/v2/account" ->
                ok(
                    """{"totalMarginBalance":"1000","totalWalletBalance":"1000","availableBalance":"900","totalUnrealizedProfit":"0"}""",
                )
            "GET" to "/fapi/v3/positionRisk" ->
                ok(
                    if (amount == 0.0) {
                        "[]"
                    } else {
                        """[{"symbol":"$symbol","positionAmt":"$amount","entryPrice":"$entry",""" +
                            """"unRealizedProfit":"${(price - entry) * amount}","positionSide":"BOTH"}]"""
                    },
                )
            "GET" to "/fapi/v1/openOrders" -> ok("[]")
            "GET" to "/fapi/v1/openAlgoOrders" ->
                ok(
                    orders.joinToString(",", "[", "]") {
                        """{"algoId":${it.id},"orderType":"${it.type}","symbol":"$symbol","side":"${it.side}",""" +
                            """"triggerPrice":"${it.trigger}","closePosition":${it.qty == null},""" +
                            """"reduceOnly":${it.qty != null},"algoStatus":"NEW"}"""
                    },
                )
            "GET" to "/fapi/v1/income" ->
                ok(
                    income.filter { it.type == call.params["incomeType"] && it.at >= call.params.getValue("startTime").toLong() }
                        .joinToString(",", "[", "]") {
                            """{"symbol":"$symbol","income":"${it.amount}","time":${it.at},"incomeType":"${it.type}","tranId":${it.id}}"""
                        },
                )
            "GET" to "/fapi/v1/klines" -> ok(candles(call.params.getValue("limit").toInt()))
            "GET" to "/fapi/v1/premiumIndex" ->
                ok("""{"symbol":"$symbol","markPrice":"$price","time":${now()}}""")
            "GET" to "/fapi/v1/fundingRate" ->
                ok(
                    (2 downTo 0).joinToString(",", "[", "]") {
                        """{"symbol":"$symbol","fundingRate":"$fundingRate","fundingTime":${now() - it * 28_800_000L}}"""
                    },
                )
            "GET" to "/fapi/v1/exchangeInfo" ->
                ok(
                    """{"symbols":[{"symbol":"$symbol","status":"TRADING","filters":[""" +
                        """{"filterType":"LOT_SIZE","stepSize":"$step"},""" +
                        """{"filterType":"PRICE_FILTER","tickSize":"$tick"},""" +
                        """{"filterType":"MIN_NOTIONAL","notional":"5"}]}]}""",
                )
            "POST" to "/fapi/v1/algoOrder" -> place(call)
            "DELETE" to "/fapi/v1/algoOrder" -> {
                val id = call.params.getValue("algoId").toLong()
                if (orders.removeAll { it.id == id }) ok("""{"algoId":$id}""") else refused(-2011, "Unknown order sent.")
            }
            "POST" to "/fapi/v1/order" -> market(call)
            "GET" to "/fapi/v1/order" ->
                history[call.params["origClientOrderId"]]?.let { ok(order(it, call)) } ?: refused(-2013, "Order does not exist.")
            "DELETE" to "/fapi/v1/order" -> withdraw(call)
            else -> error("unexpected request ${call.method} ${call.path}")
        }

    private fun place(call: Call): HttpResponse {
        val type = call.params.getValue("type")
        val side = call.params.getValue("side")
        val trigger = call.params.getValue("triggerPrice").toDouble()
        val whole = call.params["closePosition"] == "true"
        val above = (type == "STOP_MARKET") == (side == "BUY")
        return when {
            whole && call.params.keys.any { it == "quantity" || it == "reduceOnly" } -> refused(-1106, "Parameter sent when not required.")
            whole && orders.any { it.qty == null && it.type == type && it.side == side } ->
                refused(-4130, "An open stop or take profit order with GTE and closePosition in the direction is existing.")
            if (above) trigger <= price else trigger >= price -> refused(-2021, "Order would immediately trigger.")
            else -> {
                val order = Order(nextId++, type, side, trigger, call.params["quantity"]?.toDouble())
                orders += order
                ok("""{"algoId":${order.id},"algoStatus":"NEW"}""")
            }
        }
    }

    private fun market(call: Call): HttpResponse {
        check(call.params["type"] == "MARKET" && call.params["reduceOnly"] == "true") { "only reducing market orders are expected" }
        if (amount == 0.0) return refused(-2022, "ReduceOnly Order is rejected.")
        val past = Past(reduce(call.params.getValue("quantity").toDouble(), price), price, "FILLED")
        call.params["newClientOrderId"]?.let { history[it] = past }
        return ok(order(past, call))
    }

    private fun withdraw(call: Call): HttpResponse {
        val id = call.params.getValue("origClientOrderId")
        val open = history[id]?.takeIf { it.status == "NEW" || it.status == "PARTIALLY_FILLED" } ?: return refused(-2011, "Unknown order sent.")
        return ok(order(open.copy(status = "CANCELED").also { history[id] = it }, call))
    }

    private fun order(
        past: Past,
        call: Call,
    ) = """{"orderId":${nextId++},"symbol":"$symbol","side":"${call.params["side"] ?: "BUY"}",""" +
        """"executedQty":"${past.qty}","avgPrice":"${past.price}","status":"${past.status}"""" +
        past.at?.let { ""","updateTime":$it""" }.orEmpty() + "}"

    private fun candles(limit: Int): String {
        val hour = Timeframe.H1.millis
        val current = now() / hour * hour
        val rows = closes.mapIndexed { i, close -> current - (closes.size - i) * hour to close } + (current to price)
        return rows.takeLast(limit).joinToString(",", "[", "]") { (at, close) ->
            """[$at,"$close","${close + 1}","${close - 1}","$close","10"]"""
        }
    }

    private fun ok(body: String) = HttpResponse(200, body)

    companion object {
        fun refused(
            code: Int,
            message: String,
        ) = HttpResponse(400, """{"code":$code,"msg":"$message"}""")
    }
}
