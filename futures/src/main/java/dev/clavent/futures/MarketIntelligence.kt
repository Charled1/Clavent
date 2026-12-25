package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

private const val HOUR_MS = 3_600_000L

@Serializable
data class Liquidations(val observedMs: Long, val snapshots: Int, val longUsdt: Double, val shortUsdt: Double)

/** Binance sends snapshots, not a complete tape. Reset coverage whenever the stream breaks. */
class LiquidationTape {
    private data class Event(val symbol: String, val time: Long, val long: Boolean, val usdt: Double)

    private val events = linkedSetOf<Event>()
    private var since: Long? = null

    @Synchronized fun reset(at: Long?) {
        since = at
        events.clear()
    }

    @Synchronized fun accept(
        message: String,
        now: Long,
    ) {
        val start = since ?: return
        val event =
            runCatching {
                val root = Json.parseToJsonElement(message).jsonObject
                if (root.text("e") != "forceOrder") return
                val row = root.getValue("o").jsonObject
                if ((row.text("st") ?: root.text("st")) !in listOf(null, "1")) return
                val symbol = row.text("s") ?: return
                val at = row.getValue("T").jsonPrimitive.longOrNull ?: return
                if (!symbol.endsWith("USDT") || at !in maxOf(start, now - WINDOW)..now) return
                val side = row.text("S")
                if (side != "SELL" && side != "BUY") return
                val amount = (row.number("ap") ?: return) * (row.number("z") ?: return)
                if (!amount.isFinite() || amount <= 0) return
                Event(symbol, at, side == "SELL", amount)
            }.getOrNull() ?: return
        events.add(event)
        while (events.size > 5000) {
            since = maxOf(since ?: start, events.first().time + 1)
            events.remove(events.first())
        }
    }

    @Synchronized fun read(
        symbol: String,
        now: Long,
    ): Liquidations? {
        val start = maxOf(since ?: return null, now - WINDOW)
        if (start >= now) return null
        val rows = events.filter { it.symbol == symbol && it.time in start..now }
        return Liquidations(now - start, rows.size, rows.filter { it.long }.sumOf { it.usdt }, rows.filterNot { it.long }.sumOf { it.usdt })
    }

    companion object {
        const val WINDOW = 15 * 60_000L
    }
}

private fun JsonObject.text(key: String) = get(key)?.jsonPrimitive?.contentOrNull

private fun JsonObject.number(key: String) = get(key)?.jsonPrimitive?.doubleOrNull?.takeIf(Double::isFinite)

@Serializable
data class GlobalMarket(val updatedAt: Long, val btcDominancePct: Double, val marketCapChange24hPct: Double)

class GlobalMarketFeed(private val http: Http) {
    private var checked: Long? = null
    private var cached: GlobalMarket? = null

    @Synchronized fun current(now: Long): GlobalMarket? {
        if (checked?.let { now - it in 0 until 300_000L } != true) {
            checked = now
            val market =
                runCatching {
                    val response = http.request("GET", "https://api.coinpaprika.com/v1/global", emptyMap(), null)
                    require(response.code == 200)
                    val data = Json.parseToJsonElement(response.body).jsonObject
                    val updated = data.getValue("last_updated").jsonPrimitive.longOrNull!! * 1000L
                    val share = data.number("bitcoin_dominance_percentage")!!
                    require(share in 0.0..100.0 && now - updated in 0..HOUR_MS)
                    GlobalMarket(updated, share, data.number("market_cap_change_24h")!!)
                }.getOrNull()
            if (market != null) cached = market
        }
        return cached?.takeIf { now - it.updatedAt in 0..HOUR_MS }
    }
}

@Serializable
data class MarketReading(
    val symbol: String,
    val timeframe: Timeframe,
    val at: Long,
    val openInterest: Double?,
    val interestAt: Long?,
    val interestChange1hPct: Double?,
    val fundingBps8h: Double?,
    val imbalance10: Double?,
    val cvd20: Double?,
    val liquidations15m: Liquidations?,
    val global: GlobalMarket?,
    val btc24hPct: Double?,
)

@Serializable
data class FactorResult(val positiveN: Int, val positiveAvgPct: Double?, val negativeN: Int, val negativeAvgPct: Double?)

object MarketIntelligence {
    fun reading(
        symbol: String,
        tf: Timeframe,
        candles: List<Candle>,
        now: Long,
        interest: List<Pair<Long, Double>>,
        funding: Double?,
        book: BookQuote?,
        liquidations: Liquidations?,
        global: GlobalMarket?,
        btc: Double?,
        barsAsOf: Long = now,
    ): MarketReading {
        val oi =
            interest.filter { now - it.first in 0..(2 * HOUR_MS) && it.second.isFinite() && it.second > 0 }
                .sortedBy { it.first }.distinctBy { it.first }
        val last = oi.lastOrNull()?.takeIf { now - it.first <= HOUR_MS }
        val change =
            last?.let { current ->
                oi.find { current.first - it.first == HOUR_MS }?.let { (current.second / it.second - 1) * 100 }
            }
        val closed = candles.filter { it.openTime + tf.millis <= minOf(now, barsAsOf) }.takeLast(20)
        val cvd =
            closed.takeIf {
                it.size == 20 && now - it.last().openTime < 2 * tf.millis && it.zipWithNext().all { (a, b) -> b.openTime - a.openTime == tf.millis }
            }?.mapNotNull { it.delta() }?.takeIf { it.size == 20 }?.sum()
        return MarketReading(
            symbol, tf, now, last?.second, last?.first, change?.takeIf(Double::isFinite), funding?.takeIf(Double::isFinite),
            book?.takeIf { it.symbol == symbol && now - it.snapshotAt in 0..60_000L }?.imbalance10,
            cvd?.takeIf(Double::isFinite), liquidations, global, btc?.takeIf(Double::isFinite),
        )
    }

    /** Always use the next full hour after capture. Never score the candle in progress at capture time. */
    fun evaluate(
        rows: List<MarketReading>,
        candles: List<Candle>,
        now: Long,
    ): Map<String, FactorResult> {
        val prices =
            candles.filter { it.openTime + HOUR_MS <= now && it.open > 0 && it.close > 0 }
                .associateBy { it.openTime }
        val pairs =
            rows.sortedBy { it.at }.distinctBy { it.at / HOUR_MS }.mapNotNull { row ->
                val bar = prices[(row.at / HOUR_MS + 1) * HOUR_MS] ?: return@mapNotNull null
                val move = (bar.close / bar.open - 1) * 100
                if (move.isFinite()) row to move else null
            }

        fun split(metric: (MarketReading) -> Double?): FactorResult {
            val positive = pairs.filter { (metric(it.first) ?: 0.0) > 0 }.map { it.second }
            val negative = pairs.filter { (metric(it.first) ?: 0.0) < 0 }.map { it.second }
            return FactorResult(positive.size, positive.average().takeIf(Double::isFinite), negative.size, negative.average().takeIf(Double::isFinite))
        }
        return mapOf(
            "interestChange1hPct" to split { it.interestChange1hPct },
            "fundingBps8h" to split { it.fundingBps8h },
            "imbalance10" to split { it.imbalance10 },
            "cvd20" to split { it.cvd20 },
            "longMinusShortLiquidations" to
                split { row ->
                    row.liquidations15m?.takeIf { it.observedMs == LiquidationTape.WINDOW }?.let { it.longUsdt - it.shortUsdt }
                },
            "marketCapChange24hPct" to split { it.global?.marketCapChange24hPct },
            "btcDominanceAbove50Pct" to split { row -> row.global?.let { it.btcDominancePct - 50 } },
            "btc24hPct" to split { it.btc24hPct },
        )
    }
}
