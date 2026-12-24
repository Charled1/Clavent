package dev.clavent.futures

import java.time.Instant
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** Why a rule the agent wrote cannot be used; [message] goes back to the agent so it can correct itself. */
class StrategyRuleException(message: String) : IllegalArgumentException(message)

/**
 * The small language the agent writes its entry rules in: `close > ema(200) and rsi(14) crosses_above 35`.
 *
 * It is an expression, not a program: no assignments, loops or calls outside [StrategyLanguage.HELP], and limits on length,
 * depth and look-back keep one rule cheap on a phone. Every value at a bar is made from that bar and earlier ones, so a
 * rule cannot see the future, neither in a test nor live.
 */
internal sealed interface Expr {
    val condition: Boolean get() = false

    data class Number(val value: Double) : Expr

    /** An input series; [btc] reads it from Bitcoin's candles of the same time instead of the coin's own. */
    data class Series(val name: String, val period: Int, val source: String, val btc: Boolean) : Expr

    data class Past(val of: Expr, val bars: Int) : Expr {
        override val condition get() = of.condition
    }

    data class Math(val op: Char, val a: Expr, val b: Expr) : Expr

    data class Compare(val op: String, val a: Expr, val b: Expr) : Expr {
        override val condition get() = true
    }

    data class Logic(val op: String, val a: Expr, val b: Expr?) : Expr {
        override val condition get() = true
    }
}

/** Candles as arrays, the form the language works on. Only closed candles go in. */
class Bars(
    val symbol: String,
    val candles: List<Candle>,
    val timeframe: Timeframe,
    rates: (() -> FundingRates?)? = null,
) {
    /** What holding the coin really cost over these candles; null when unknown. Read only when a trade needs it. */
    val funding: FundingRates? by lazy { rates?.invoke() }
    val size: Int get() = candles.size
    val time = LongArray(size) { candles[it].openTime }
    val open = DoubleArray(size) { candles[it].open }
    val high = DoubleArray(size) { candles[it].high }
    val low = DoubleArray(size) { candles[it].low }
    val close = DoubleArray(size) { candles[it].close }
    val volume = DoubleArray(size) { candles[it].volume }
    val atr: DoubleArray by lazy { Indicators.atr(candles, ATR_PERIOD).toArray() }

    companion object {
        const val ATR_PERIOD = 14
    }
}

private fun List<Double?>.toArray() = DoubleArray(size) { this[it] ?: Double.NaN }

/** A parsed entry condition, ready to run over any coin's candles. */
class StrategyRule internal constructor(
    val text: String,
    internal val expr: Expr,
) {
    val readsBitcoin: Boolean by lazy { expr.anySeries { it.btc } }

    /** Bars needed before the rule can speak, with room for the averages to settle. */
    val warmUp: Int by lazy { expr.lookBack() }

    /** For each bar, true when the condition holds there. Unknown (not enough history) counts as false. */
    fun signals(
        bars: Bars,
        bitcoin: Bars?,
    ): BooleanArray {
        val values = Evaluation(bars, bitcoin).values(expr)
        return BooleanArray(bars.size) { values[it] == 1.0 }
    }

    override fun equals(other: Any?) = other is StrategyRule && other.expr == expr

    override fun hashCode() = expr.hashCode()

    override fun toString() = text
}

private fun Expr.anySeries(test: (Expr.Series) -> Boolean): Boolean =
    when (this) {
        is Expr.Number -> false
        is Expr.Series -> test(this)
        is Expr.Past -> of.anySeries(test)
        is Expr.Math -> a.anySeries(test) || b.anySeries(test)
        is Expr.Compare -> a.anySeries(test) || b.anySeries(test)
        is Expr.Logic -> a.anySeries(test) || b?.anySeries(test) == true
    }

private fun Expr.lookBack(): Int =
    when (this) {
        is Expr.Number -> 0
        is Expr.Series ->
            when {
                name.startsWith("macd") -> 35
                name == "adx" -> period * 2
                else -> period
            }
        is Expr.Past -> of.lookBack() + bars
        is Expr.Math -> max(a.lookBack(), b.lookBack())
        is Expr.Compare -> max(a.lookBack(), b.lookBack()) + if (op.startsWith("cross")) 1 else 0
        is Expr.Logic -> max(a.lookBack(), b?.lookBack() ?: 0)
    }

/** Runs one rule over one coin. Numbers are doubles; a condition is 1, 0, or NaN while there is not enough history. */
private class Evaluation(
    private val bars: Bars,
    private val bitcoin: Bars?,
) {
    private val known = HashMap<Expr, DoubleArray>()

    fun values(e: Expr): DoubleArray = known[e] ?: compute(e).also { known[e] = it }

    private fun compute(e: Expr): DoubleArray =
        when (e) {
            is Expr.Number -> DoubleArray(bars.size) { e.value }
            is Expr.Series -> if (e.btc) fromBitcoin(e) else series(bars, e)
            is Expr.Past -> values(e.of).let { v -> DoubleArray(v.size) { if (it < e.bars) Double.NaN else v[it - e.bars] } }
            is Expr.Math -> zip(e.a, e.b) { a, b -> arithmetic(e.op, a, b) }
            is Expr.Compare -> if (e.op.startsWith("cross")) cross(e) else zip(e.a, e.b) { a, b -> compare(e.op, a, b) }
            is Expr.Logic -> logic(e)
        }

    private inline fun zip(
        a: Expr,
        b: Expr,
        f: (Double, Double) -> Double,
    ): DoubleArray {
        val x = values(a)
        val y = values(b)
        return DoubleArray(x.size) { f(x[it], y[it]) }
    }

    private fun arithmetic(
        op: Char,
        a: Double,
        b: Double,
    ): Double {
        val v =
            when (op) {
                '+' -> a + b
                '-' -> a - b
                '*' -> a * b
                else -> a / b
            }
        return if (v.isFinite()) v else Double.NaN
    }

    private fun compare(
        op: String,
        a: Double,
        b: Double,
    ): Double {
        if (a.isNaN() || b.isNaN()) return Double.NaN
        val holds =
            when (op) {
                ">" -> a > b
                ">=" -> a >= b
                "<" -> a < b
                "<=" -> a <= b
                "==" -> a == b
                else -> a != b
            }
        return if (holds) 1.0 else 0.0
    }

    private fun cross(e: Expr.Compare): DoubleArray {
        val a = values(e.a)
        val b = values(e.b)
        val up = e.op == "crosses_above"
        return DoubleArray(a.size) { i ->
            when {
                i == 0 || a[i].isNaN() || b[i].isNaN() || a[i - 1].isNaN() || b[i - 1].isNaN() -> Double.NaN
                up -> if (a[i - 1] <= b[i - 1] && a[i] > b[i]) 1.0 else 0.0
                else -> if (a[i - 1] >= b[i - 1] && a[i] < b[i]) 1.0 else 0.0
            }
        }
    }

    /** Three-valued: `false and unknown` is false, `not unknown` stays unknown, so a warm-up never fires a signal. */
    private fun logic(e: Expr.Logic): DoubleArray {
        val b = e.b ?: return values(e.a).let { v -> DoubleArray(v.size) { 1.0 - v[it] } }
        val decisive = if (e.op == "and") 0.0 else 1.0
        return zip(e.a, b) { x, y ->
            when {
                x == decisive || y == decisive -> decisive
                x.isNaN() || y.isNaN() -> Double.NaN
                else -> 1.0 - decisive
            }
        }
    }

    /** Bitcoin's value at the same candle time; a missing candle is unknown. */
    private fun fromBitcoin(e: Expr.Series): DoubleArray {
        val btc = bitcoin ?: return DoubleArray(bars.size) { Double.NaN }
        val values = if (btc.symbol == bars.symbol) series(bars, e) else series(btc, e)
        val at = if (btc.symbol == bars.symbol) bars.time else btc.time
        var j = 0
        return DoubleArray(bars.size) { i ->
            while (j < at.size && at[j] < bars.time[i]) j++
            if (j < at.size && at[j] == bars.time[i]) values[j] else Double.NaN
        }
    }
}

private fun source(
    bars: Bars,
    name: String,
): DoubleArray =
    when (name) {
        "open" -> bars.open
        "high" -> bars.high
        "low" -> bars.low
        "volume" -> bars.volume
        else -> bars.close
    }

private fun series(
    bars: Bars,
    e: Expr.Series,
): DoubleArray {
    val n = e.period
    val src = source(bars, e.source)
    return when (e.name) {
        "open", "high", "low", "close", "volume" -> source(bars, e.name)
        "hour" -> DoubleArray(bars.size) { local(bars.time[it]).hour.toDouble() }
        "weekday" -> DoubleArray(bars.size) { local(bars.time[it]).dayOfWeek.value.toDouble() }
        "ema" -> Indicators.ema(src.asList(), n).toArray()
        "sma" -> rolling(src, n) { from, to -> mean(src, from, to) }
        "stdev" ->
            rolling(src, n) { from, to ->
                val m = mean(src, from, to)
                var sum = 0.0
                for (i in from..to) sum += (src[i] - m) * (src[i] - m)
                sqrt(sum / n)
            }
        "rsi" -> Indicators.rsi(bars.close.asList(), n).toArray()
        "atr" -> if (n == Bars.ATR_PERIOD) bars.atr else Indicators.atr(bars.candles, n).toArray()
        "adx" -> adx(bars, n)
        // The bars before this one: "close > highest(20)" is a breakout, which the bar's own high would make impossible.
        "highest" -> before(src, n) { from, to -> (from..to).maxOf { src[it] } }
        "lowest" -> before(src, n) { from, to -> (from..to).minOf { src[it] } }
        "change" -> DoubleArray(bars.size) { if (it < n) Double.NaN else (bars.close[it] / bars.close[it - n] - 1) * 100 }
        "cvd" -> {
            val deltas = DoubleArray(bars.size) { bars.candles[it].delta() ?: Double.NaN }
            rolling(deltas, n) { from, to -> (from..to).sumOf { deltas[it] } }
        }
        else -> {
            val macd = Indicators.macd(bars.close.asList())
            DoubleArray(bars.size) { i ->
                val m = macd[i]
                when {
                    m == null -> Double.NaN
                    e.name == "macd" -> m.macd
                    e.name == "macd_signal" -> m.signal
                    else -> m.hist
                }
            }
        }
    }
}

private fun local(openTime: Long) = Instant.ofEpochMilli(openTime).atZone(TradingDay.ZONE)

private fun mean(
    src: DoubleArray,
    from: Int,
    to: Int,
): Double {
    var sum = 0.0
    for (i in from..to) sum += src[i]
    return sum / (to - from + 1)
}

private inline fun rolling(
    src: DoubleArray,
    n: Int,
    f: (Int, Int) -> Double,
) = DoubleArray(src.size) { if (it < n - 1) Double.NaN else f(it - n + 1, it) }

private inline fun before(
    src: DoubleArray,
    n: Int,
    f: (Int, Int) -> Double,
) = DoubleArray(src.size) { if (it < n) Double.NaN else f(it - n, it - 1) }

/** Wilder's ADX: how strong a trend is, whichever way it goes. */
private fun adx(
    bars: Bars,
    n: Int,
): DoubleArray {
    val out = DoubleArray(bars.size) { Double.NaN }
    if (bars.size <= 2 * n) return out
    var range = 0.0
    var up = 0.0
    var down = 0.0
    var sum = 0.0
    var adx = 0.0
    for (i in 1 until bars.size) {
        val rise = bars.high[i] - bars.high[i - 1]
        val fall = bars.low[i - 1] - bars.low[i]
        val tr =
            maxOf(
                bars.high[i] - bars.low[i],
                abs(bars.high[i] - bars.close[i - 1]),
                abs(bars.low[i] - bars.close[i - 1]),
            )
        val keep = if (i <= n) 1.0 else 1.0 - 1.0 / n
        range = range * keep + tr
        up = up * keep + if (rise > fall && rise > 0) rise else 0.0
        down = down * keep + if (fall > rise && fall > 0) fall else 0.0
        if (i < n) continue
        val dx = if (up + down == 0.0) 0.0 else abs(up - down) / (up + down) * 100
        if (i < 2 * n) {
            sum += dx
            if (i == 2 * n - 1) adx = sum / n
        } else {
            adx = (adx * (n - 1) + dx) / n
        }
        if (i >= 2 * n - 1 && range > 0) out[i] = adx
    }
    return out
}

object StrategyLanguage {
    private const val MAX_TEXT = 400
    private const val MAX_PARTS = 64
    private const val MAX_DEPTH = 24
    private const val MIN_PERIOD = 2
    const val MAX_PERIOD = 300
    private const val MAX_PAST = 200

    private val PRICES = setOf("open", "high", "low", "close", "volume")
    private val PLAIN = PRICES + setOf("hour", "weekday", "macd", "macd_signal", "macd_hist")
    private val WITH_SOURCE = mapOf("ema" to "close", "sma" to "close", "stdev" to "close", "highest" to "high", "lowest" to "low")
    private val PERIOD_ONLY = setOf("rsi", "atr", "adx", "change", "cvd")

    /** What the agent may write; part of the tool description. */
    val HELP =
        """
        A rule is one condition over candles, checked when a candle closes; the trade opens at the next open.
        Values: open high low close volume, ema(n) sma(n) stdev(n) highest(n) lowest(n) (each takes a second argument such
        as volume or close), rsi(n) atr(n) adx(n), change(n) = percent move over n candles, macd macd_signal macd_hist,
        hour 0-23 and weekday 1-7 in Istanbul. highest(n) and lowest(n) look at the n candles before the current one.
        cvd(n) = sum of aggressive buy minus sell base volume over the last n closed candles, unknown if incomplete.
        Prefix btc. reads Bitcoin: btc.close > btc.ema(50). [k] looks k candles back: close[1], ema(50)[5].
        Operators: + - * / < <= > >= == != crosses_above crosses_below and or not, with parentheses.
        n is 2-$MAX_PERIOD. Example: close > ema(200) and rsi(14) crosses_above 35 and volume > 1.5 * sma(20, volume)
        """.trimIndent()

    /** Parses an entry condition, or throws [StrategyRuleException] naming what to fix. */
    fun parse(text: String): StrategyRule {
        val clean = text.trim()
        if (clean.isEmpty()) throw StrategyRuleException("the rule is empty")
        if (clean.length > MAX_TEXT) throw StrategyRuleException("the rule is longer than $MAX_TEXT characters; keep it simple")
        val expr = Parser(tokens(clean)).rule()
        if (!expr.condition) {
            throw StrategyRuleException("the rule is a number, not a condition; compare it with something, e.g. rsi(14) < 30")
        }
        if (!expr.anySeries { it.name !in setOf("hour", "weekday") }) {
            throw StrategyRuleException("the rule never looks at the price")
        }
        return StrategyRule(clean, expr)
    }

    private data class Token(val text: String, val at: Int) {
        val isNumber get() = text.first().isDigit() || text.first() == '.'
        val isName get() = text.first().isLetter() || text.first() == '_'
    }

    private val TOKEN = Regex("""\s*(?:([0-9]*\.?[0-9]+)|([A-Za-z_][A-Za-z_0-9]*)|(<=|>=|==|!=|&&|\|\||[-+*/<>()\[\],.!]))""")

    private fun tokens(text: String): List<Token> {
        val out = mutableListOf<Token>()
        var at = 0
        while (at < text.length) {
            if (text.substring(at).isBlank()) break
            val match =
                TOKEN.matchAt(text, at)
                    ?: throw StrategyRuleException("unexpected '${text.substring(at).trim().first()}' at position ${at + 1}")
            val raw = match.value.trim()
            val word =
                when (raw) {
                    "&&" -> "and"
                    "||" -> "or"
                    "!" -> "not"
                    else -> raw.lowercase(Locale.ROOT)
                }
            out += Token(word, match.range.last + 2 - raw.length)
            at = match.range.last + 1
        }
        return out
    }

    private class Parser(
        private val tokens: List<Token>,
    ) {
        private var next = 0
        private var parts = 0
        private var depth = 0

        fun rule(): Expr {
            val e = either()
            peek()?.let { fail("unexpected '${it.text}'; join conditions with and / or", it) }
            return e
        }

        private fun peek(): Token? = tokens.getOrNull(next)

        private fun take(text: String): Boolean = (peek()?.text == text).also { if (it) next++ }

        private fun expect(text: String) {
            if (!take(text)) fail("expected '$text'" + peek()?.let { " before '${it.text}'" }.orEmpty())
        }

        private fun fail(
            why: String,
            at: Token? = peek(),
        ): Nothing = throw StrategyRuleException(why + (at?.let { " at position ${it.at}" } ?: " at the end"))

        private fun <T : Expr> made(e: T): T {
            if (++parts > MAX_PARTS) throw StrategyRuleException("the rule has too many parts; keep it simple")
            return e
        }

        private fun condition(
            e: Expr,
            what: String,
        ): Expr = if (e.condition) e else fail("'$what' joins conditions, but one side is a number")

        private fun number(
            e: Expr,
            what: String,
        ): Expr = if (e.condition) fail("'$what' needs numbers on both sides; compare two values at a time and join with and") else e

        private inline fun nested(block: () -> Expr): Expr {
            if (++depth > MAX_DEPTH) throw StrategyRuleException("the rule is nested too deeply")
            return block().also { depth-- }
        }

        private fun either(): Expr =
            nested {
                var a = both()
                while (take("or")) a = made(Expr.Logic("or", condition(a, "or"), condition(both(), "or")))
                a
            }

        private fun both(): Expr {
            var a = negated()
            while (take("and")) a = made(Expr.Logic("and", condition(a, "and"), condition(negated(), "and")))
            return a
        }

        private fun negated(): Expr =
            if (take("not")) nested { made(Expr.Logic("not", condition(negated(), "not"), null)) } else comparison()

        private fun comparison(): Expr {
            val a = sum()
            val op = peek()?.text?.takeIf { it in COMPARE } ?: return a
            next++
            return made(Expr.Compare(op, number(a, op), number(sum(), op)))
        }

        private fun sum(): Expr {
            var a = product()
            while (true) {
                val op = peek()?.text?.takeIf { it == "+" || it == "-" } ?: return a
                next++
                a = made(Expr.Math(op[0], number(a, op), number(product(), op)))
            }
        }

        private fun product(): Expr {
            var a = signed()
            while (true) {
                val op = peek()?.text?.takeIf { it == "*" || it == "/" } ?: return a
                next++
                a = made(Expr.Math(op[0], number(a, op), number(signed(), op)))
            }
        }

        private fun signed(): Expr =
            if (take("-")) nested { made(Expr.Math('-', Expr.Number(0.0), number(signed(), "-"))) } else past()

        private fun past(): Expr {
            val e = value()
            if (!take("[")) return e
            val bars = whole(0, MAX_PAST, "a look-back")
            expect("]")
            return if (bars == 0) e else made(Expr.Past(e, bars))
        }

        private fun value(): Expr {
            val token = peek() ?: fail("the rule ends too early")
            next++
            return when {
                token.text == "(" -> either().also { expect(")") }
                token.isNumber -> made(Expr.Number(token.text.toDouble()))
                token.text == "btc" -> {
                    expect(".")
                    val name = peek()?.takeIf { it.isName } ?: fail("btc. needs a value after it, e.g. btc.close")
                    next++
                    named(name, btc = true)
                }
                token.isName -> if (token.text in CROSS && peek()?.text == "(") crossCall(token) else named(token, btc = false)
                else -> fail("unexpected '${token.text}'", token)
            }
        }

        private fun crossCall(token: Token): Expr {
            expect("(")
            val a = number(sum(), token.text)
            expect(",")
            val b = number(sum(), token.text)
            expect(")")
            return made(Expr.Compare(token.text, a, b))
        }

        private fun named(
            token: Token,
            btc: Boolean,
        ): Expr {
            val name = token.text
            if (name in PLAIN) return made(Expr.Series(name, 0, "", btc && name !in setOf("hour", "weekday")))
            if (name !in PERIOD_ONLY && name !in WITH_SOURCE) {
                fail("unknown value '$name'; use " + (PLAIN + WITH_SOURCE.keys + PERIOD_ONLY).joinToString(" "), token)
            }
            if (!take("(")) fail("$name needs a period, e.g. $name(14)")
            val period = whole(MIN_PERIOD, MAX_PERIOD, "$name's period")
            var source = WITH_SOURCE[name].orEmpty()
            if (take(",")) {
                val given = peek()
                if (name !in WITH_SOURCE || given?.text !in PRICES) fail("$name takes ${if (name in WITH_SOURCE) "open high low close or volume" else "only a period"}")
                source = given!!.text
                next++
            }
            expect(")")
            return made(Expr.Series(name, period, source, btc))
        }

        private fun whole(
            min: Int,
            max: Int,
            what: String,
        ): Int {
            val token = peek()
            val value = token?.text?.toIntOrNull()
            if (value == null || value !in min..max) fail("$what must be a whole number from $min to $max")
            next++
            return value
        }

        private companion object {
            val CROSS = setOf("crosses_above", "crosses_below")
            val COMPARE = setOf("<", "<=", ">", ">=", "==", "!=") + CROSS
        }
    }
}
