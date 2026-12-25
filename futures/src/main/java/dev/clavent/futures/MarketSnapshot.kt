package dev.clavent.futures

import kotlinx.coroutines.CancellationException

/** Local execution safety window, independent of the longer proposal lifetime. */
data class ExecutionMark(val symbol: String, val price: Double, val at: Long) {
    fun validFor(
        expected: String,
        now: Long,
    ): Boolean =
        symbol.equals(expected, ignoreCase = true) && price.isFinite() && price > 0 &&
            at > 0 && at in (now - 15_000L)..(now + 2_000L)
}

internal fun validSeries(
    rows: List<Candle>,
    timeframe: Timeframe,
    now: Long,
): Boolean {
    val last = rows.lastOrNull() ?: return false
    val step = timeframe.millis
    if (last.openTime !in (now - step - 15_000L)..(now + 2_000L)) return false
    return rows.indices.all { index ->
        val row = rows[index]
        row.openTime >= 0L && row.openTime % step == 0L &&
            (index == 0 || row.openTime - rows[index - 1].openTime == step) &&
            row.low > 0.0 && row.high.isFinite() && row.open in row.low..row.high &&
            row.close in row.low..row.high && row.volume.isFinite() && row.volume >= 0
    }
}

data class GateInputData(
    val entry: Double,
    val atr1h: Double?,
    val atr3d: Double?,
    val wick: Double?,
    val trend4h: Trend?,
    val btc24hPct: Double?,
    val qtyStep: Double,
    val wickLong: Double? = null,
    val wickShort: Double? = null,
    val indicators: Map<Pair<Ind, Timeframe>, Double> = emptyMap(),
    val symbolInfo: SymbolInfo? = null,
    val executionMark: ExecutionMark? = null,
    val regime: MarketRegime = MarketRegime.UNKNOWN,
) {
    fun wickFor(side: Side): Double? = if (side == Side.LONG) wickLong ?: wick else wickShort ?: wick
}

data class MarketSnapshot(
    val symbol: String,
    val lastPrice: Double,
    val close1h: Double,
    val ema20_4h: Double,
    val atr1h: Double?,
    val atr3d: Double? = null,
    val wick: Double?,
    val trend4h: Trend?,
    val btc24hPct: Double?,
    val qtyStep: Double,
    val priorTurnover: Double = 0.0,
)

suspend fun loadMarketSnapshot(
    client: BinanceFutures,
    symbol: String,
): MarketSnapshot? {
    val h1 = client.klines(symbol, Timeframe.H1, 168)
    val h4 = client.klines(symbol, Timeframe.H4, 100)
    if (h1.isEmpty() || h4.isEmpty()) return null
    val info = client.symbolInfo(symbol)
    if (!info.trading) return null
    val ema4 = Indicators.ema(h4.map { it.close }, 20).lastOrNull() ?: return null
    return MarketSnapshot(
        symbol = symbol,
        lastPrice = h1.last().close,
        close1h = h1.last().close,
        ema20_4h = ema4,
        atr1h = Indicators.atr(h1).lastOrNull(),
        atr3d =
            try {
                Indicators.atr(client.klines(symbol, Timeframe.D1, 60)).lastOrNull()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            },
        wick = null,
        trend4h = Indicators.trend4h(h4),
        btc24hPct = client.ticker24hPct("BTCUSDT"),
        qtyStep = info.qtyStep,
        priorTurnover = h1.getOrNull(h1.lastIndex - 1)?.let { it.close * it.volume } ?: 0.0,
    )
}

suspend fun loadGateInputData(
    client: BinanceFutures,
    symbol: String,
    side: Side,
    entry: Double? = null,
): GateInputData {
    val h1 = client.klines(symbol, Timeframe.H1, 168)
    val h4 = client.klines(symbol, Timeframe.H4, 100)
    if (h4.isEmpty()) throw BinanceError.BadData()
    val d1 = client.klines(symbol, Timeframe.D1, 60)
    val m15 = client.klines(symbol, Timeframe.M15, 168)
    val info = client.symbolInfo(symbol)
    if (h4.size < 20) throw BinanceError.BadData()
    if (entry == null && listOf(h1, h4, d1, m15).any { it.isEmpty() }) throw BinanceError.BadData()
    val indicators = mutableMapOf<Pair<Ind, Timeframe>, Double>()
    for ((tf, candles) in mapOf(Timeframe.M15 to m15, Timeframe.H1 to h1, Timeframe.H4 to h4, Timeframe.D1 to d1)) {
        val closes = candles.map { it.close }
        val last = candles.lastOrNull() ?: continue
        Indicators.rsi(closes).lastOrNull()?.let { indicators[Ind.RSI to tf] = it }
        Indicators.macd(closes).lastOrNull()?.let { indicators[Ind.MACD_HIST to tf] = it.hist }
        Indicators.atr(candles).lastOrNull()?.takeIf { last.close != 0.0 }?.let { indicators[Ind.ATR_PCT to tf] = it / last.close * 100.0 }
        Indicators.ema(closes, 20).lastOrNull()?.takeIf {
            it != 0.0
        }?.let { indicators[Ind.PRICE_VS_EMA20_PCT to tf] = (last.close - it) / it * 100.0 }
    }
    val wickLong = if (h1.isEmpty()) null else Indicators.extremeWick(h1, Side.LONG)
    val wickShort = if (h1.isEmpty()) null else Indicators.extremeWick(h1, Side.SHORT)
    val btc = client.ticker24hPct("BTCUSDT")
    val mark = if (entry == null) client.executionMark(symbol) else null
    if (mark != null && (
            !validSeries(h1, Timeframe.H1, mark.at) || !validSeries(h4, Timeframe.H4, mark.at) ||
                !validSeries(d1, Timeframe.D1, mark.at) || !validSeries(m15, Timeframe.M15, mark.at)
        )
    ) {
        throw BinanceError.BadData()
    }
    return GateInputData(
        entry = entry ?: requireNotNull(mark).price,
        executionMark = mark,
        regime = if (h1.size > 21 && entry != null) MarketRegime.at(Bars(symbol, h1, Timeframe.H1), h1.lastIndex - 1) else MarketRegime.UNKNOWN,
        atr1h = Indicators.atr(h1).lastOrNull(),
        atr3d = Indicators.atr(d1).lastOrNull(),
        wick = if (side == Side.LONG) wickLong else wickShort,
        trend4h = Indicators.trend4h(h4),
        btc24hPct = btc,
        qtyStep = info.qtyStep,
        wickLong = wickLong,
        wickShort = wickShort,
        indicators = indicators,
        symbolInfo = info,
    )
}
