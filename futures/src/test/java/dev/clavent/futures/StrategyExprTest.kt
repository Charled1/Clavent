package dev.clavent.futures

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin
import kotlin.random.Random

class StrategyExprTest {
    private val hour = Timeframe.H1.millis

    private fun bars(
        vararg closes: Double,
        symbol: String = "ETHUSDT",
        from: Long = 0,
    ) = Bars(
        symbol,
        closes.mapIndexed { i, c ->
            val open = if (i == 0) c else closes[i - 1]
            Candle(from + i * hour, open, maxOf(open, c) + 1, minOf(open, c) - 1, c, 10.0 * (i + 1))
        },
        Timeframe.H1,
    )

    private fun walk(
        count: Int,
        seed: Int = 3,
    ): Bars {
        val random = Random(seed)
        var level = 100.0
        return bars(*DoubleArray(count) { level.also { level *= 1 + (random.nextDouble() - 0.5) * 0.02 } })
    }

    private fun fired(
        rule: String,
        bars: Bars,
        bitcoin: Bars? = null,
    ) = StrategyLanguage.parse(rule).signals(bars, bitcoin).withIndex().filter { it.value }.map { it.index }

    private fun refused(rule: String): String = assertThrows(rule, StrategyRuleException::class.java) { StrategyLanguage.parse(rule) }.message.orEmpty()

    @Test fun `conditions read prices, offsets and arithmetic with the usual precedence`() {
        val b = bars(10.0, 12.0, 11.0, 15.0, 14.0)
        assertEquals(listOf(1, 3), fired("close > close[1]", b))
        assertEquals(listOf(3), fired("close - close[1] >= 2 * 2", b))
        assertEquals(listOf(0, 1, 2, 4), fired("not close > 14.5", b))
        assertEquals(listOf(1, 3, 4), fired("close == 12 or close > 11 and volume > 30", b))
        assertEquals(listOf(3, 4), fired("(close == 12 or close > 11) and volume > 30", b))
        assertEquals(listOf(2, 4), fired("-close > -close[1]", b))
        assertEquals(fired("close > 11 and volume > 30", b), fired("CLOSE > 11 && Volume > 30", b))
    }

    @Test fun `a crossing fires once, on the candle that crosses`() {
        val b = bars(10.0, 12.0, 13.0, 9.0, 11.5)
        assertEquals(listOf(1, 4), fired("close crosses_above 11", b))
        assertEquals(listOf(3), fired("crosses_below(close, 11)", b))
    }

    @Test fun `a breakout compares with the candles before it, not with itself`() {
        val b = bars(10.0, 10.0, 10.0, 14.0, 14.0)
        assertEquals(listOf(3), fired("close > highest(3)", b))
        assertTrue(fired("close > highest(3, close)", b).contains(3))
        assertTrue(fired("high > highest(400, high)".replace("400", "300"), b).isEmpty())
    }

    @Test fun `the indicators match the ones the rest of the app uses`() {
        val b = walk(300)
        val ema = Indicators.ema(b.close.asList(), 50)
        val rsi = Indicators.rsi(b.close.asList())
        val expected = b.candles.indices.filter { i -> ema[i] != null && b.close[i] > ema[i]!! && rsi[i]!! < 55 }
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, fired("close > ema(50) and rsi(14) < 55", b))
        val macd = Indicators.macd(b.close.asList())
        assertEquals(b.candles.indices.filter { (macd[it]?.hist ?: 0.0) > 0 }, fired("macd_hist > 0", b))
    }

    @Test fun `a strong trend reads a higher adx than a range`() {
        val trend = bars(*DoubleArray(120) { 100.0 + 3 * it })
        val range = bars(*DoubleArray(120) { 100.0 + 4 * sin(it * 1.1) })
        assertTrue(fired("adx(14) > 60", trend).contains(119))
        assertFalse(fired("adx(14) > 25", range).contains(119))
        assertEquals(27, fired("adx(14) >= 0", trend).first())
    }

    @Test fun `missing history never fires, whichever way the rule is turned`() {
        val b = walk(60)
        assertEquals(49, fired("close > ema(50) or close <= ema(50)", b).first())
        assertEquals(49, fired("not (close > ema(50)) or close > ema(50)", b).first())
        assertTrue(fired("close > ema(200) or not close > ema(200)", b).isEmpty())
        // Known to be true whatever the missing part says.
        assertEquals(60, fired("close > 0 or close > ema(200)", b).size)
        assertTrue(fired("close / (close - close) > 0", b).isEmpty())
    }

    @Test fun `later candles never change an earlier signal`() {
        val rules =
            listOf(
                "close > ema(20) and rsi(14) < 60",
                "close > highest(20) and volume > sma(20, volume)",
                "macd crosses_above macd_signal and adx(10) > 15",
                "close < sma(30) - 2 * stdev(30) or change(5) < -3",
                "btc.close > btc.ema(20) and lowest(10)[3] < low",
            )
        val full = walk(400)
        val btc = walk(400, seed = 9)
        for (rule in rules) {
            val parsed = StrategyLanguage.parse(rule)
            val all = parsed.signals(full, btc)
            for (cut in listOf(120, 250, 399)) {
                val part = parsed.signals(Bars("ETHUSDT", full.candles.take(cut), Timeframe.H1), btc)
                assertArrayEquals("$rule at $cut", all.copyOf(cut), part)
            }
        }
    }

    @Test fun `bitcoin is read at the same time, and a hole in it is unknown`() {
        val eth = bars(1.0, 1.0, 1.0, 1.0, from = 5 * hour)
        val btc = bars(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 9.0, 1.0, 9.0, symbol = "BTCUSDT")
        assertEquals(listOf(1, 3), fired("btc.close > 5", eth, btc))
        val holed = Bars("BTCUSDT", btc.candles.filter { it.openTime != 6 * hour }, Timeframe.H1)
        assertEquals(listOf(3), fired("btc.close > 5", eth, holed))
        assertTrue(fired("btc.close > 0", eth, null).isEmpty())
        assertTrue(StrategyLanguage.parse("btc.close > 5").readsBitcoin)
        assertFalse(StrategyLanguage.parse("close > 5").readsBitcoin)
    }

    @Test fun `hours and days are Istanbul's`() {
        // 1970-01-01 was a Thursday; Istanbul was two hours ahead of UTC.
        val b = bars(*DoubleArray(30) { 10.0 })
        assertEquals(listOf(1, 25), fired("hour == 3 and close > 0", b))
        assertEquals((22..29).toList(), fired("weekday == 5 and close > 0", b))
    }

    @Test fun `what cannot be used is refused with a reason the agent can act on`() {
        assertTrue(refused("").contains("empty"))
        assertTrue(refused("rsi(14)").contains("compare it"))
        assertTrue(refused("rsi(14) < 30 < 40").contains("unexpected '<'"))
        assertTrue(refused("close > ema").contains("ema needs a period"))
        assertTrue(refused("close > ema(1)").contains("from 2 to 300"))
        assertTrue(refused("close > ema(14.5)").contains("whole number"))
        assertTrue(refused("close > bollinger(20)").contains("unknown value 'bollinger'"))
        assertTrue(refused("close > rsi(14, volume)").contains("only a period"))
        assertTrue(refused("close and rsi(14) < 30").contains("joins conditions"))
        assertTrue(refused("(close > 1) + 2 > 1").contains("needs numbers"))
        assertTrue(refused("close > 1 rsi(14) < 30").contains("and / or"))
        assertTrue(refused("(close > 1").contains("expected ')'"))
        assertTrue(refused("close >").contains("ends too early"))
        assertTrue(refused("close = 1").contains("unexpected '='"))
        assertTrue(refused("close > 1; drop").contains("unexpected ';'"))
        assertTrue(refused("close[-1] > 1").contains("look-back"))
        assertTrue(refused("hour > 3").contains("never looks at the price"))
        assertTrue(refused("close > 1 and ".repeat(40) + "close > 1").contains("longer than"))
        assertTrue(refused("not ".repeat(60) + "close > 1").contains("nested"))
        assertTrue(refused(List(40) { "low>1" }.joinToString(" or ")).contains("too many parts"))
    }

    @Test fun `two ways of writing one rule are the same rule`() {
        assertEquals(StrategyLanguage.parse("close>ema(20) && rsi(14)<30"), StrategyLanguage.parse("Close > EMA(20) and RSI(14) < 30.0"))
        assertNotEquals(StrategyLanguage.parse("close > ema(20)"), StrategyLanguage.parse("close > ema(21)"))
    }
}
