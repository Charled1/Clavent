package dev.clavent.budget

import dev.clavent.country.Home
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.NumberFormat
import java.util.Locale

/**
 * Amounts in the smallest unit of the country's money ([Home]): kuruş, cent, fils, or the yen itself. Typed as people write
 * there: in Turkey `1.250,50`, `1250.5`, `12.500`, `450 TL`; in the US `1,250.50`. Nothing is rounded to a whole lira.
 */
object Money {
    private val AROUND = Regex("""^[\p{L}\p{Sc}\s]+|[\p{L}\p{Sc}\s.]*[\p{L}\p{Sc}\s]$""")

    private val home get() = Home.now

    /** One whole unit: 100 kuruş, 1000 fils, 1 yen. */
    val one: Long get() = ONES[home.digits]
    private val ONES = longArrayOf(1, 10, 100, 1000)

    val sign: String get() = home.sign
    val unit: String get() = home.unit
    val code: String get() = home.currency.currencyCode

    /** An amount with its unit, for plain text: `1.250 TL`, `1,250 USD`. */
    fun full(v: Long): String = format(v) + " " + unit

    fun parse(s: String): Long? {
        // The money's name or sign may stand on either side ("₺450", "450 TL", "Rs. 450"), never inside.
        var t = s.trim().replace('−', '-')
        val minus = t.startsWith("-")
        t = t.removePrefix("-").trim()
        val foreign = t.filter { it.isLetter() || Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() }
        if (foreign.isNotEmpty() && !ours(foreign)) return null
        t = t.replace(AROUND, "").replace(Regex("""[\s'’]"""), "")
        if (minus) t = "-$t"
        // One rule for both ways of writing: where the point is the decimal mark, the two marks change places first.
        if (home.symbols.decimalSeparator == '.') {
            t =
                t.map {
                    if (it == '.') {
                        ','
                    } else if (it == ',') {
                        '.'
                    } else {
                        it
                    }
                }.joinToString("")
        }
        if (t.isEmpty()) return null
        val neg = t.startsWith("-")
        if (neg) t = t.substring(1)
        if (t.isEmpty() || !t.all { it.isDigit() || it == '.' || it == ',' }) return null
        val dots = t.count { it == '.' }
        val commas = t.count { it == ',' }
        val plain =
            when {
                // G1/D8: with several separators the last one is the decimal separator and
                // every earlier one is a thousands separator ("1,250.50" and "1.250,50" are
                // both 1250.50; stripping all separators made them 1000x wrong).
                // Groups are not all of three everywhere (12,34,567 in India), but the last one is.
                dots + commas > 1 && (dots == 0 || commas == 0) &&
                    t.split('.', ',').let { groups -> groups.first().length in 1..3 && groups.last().length == 3 && groups.drop(1).all { it.length in 2..3 } } ->
                    t.filter { it.isDigit() }
                dots + commas > 1 -> {
                    val lastSep = maxOf(t.lastIndexOf('.'), t.lastIndexOf(','))
                    t.substring(0, lastSep).filter { it.isDigit() } + "." + t.substring(lastSep + 1)
                }
                commas == 1 -> t.replace(',', '.')
                dots == 1 && t.substringAfter('.').length == 3 -> t.replace(".", "")
                else -> t
            }
        return number(if (neg) "-$plain" else plain)
    }

    /** The user's own money by any of its names; another country's money is never taken for it. */
    private fun ours(word: String): Boolean {
        val w = word.lowercase(Locale.ROOT)
        val names = setOf(home.sign, home.unit, home.currency.currencyCode, home.currency.getDisplayName(home.locale), home.currency.getDisplayName(Locale.ENGLISH))
        return names.any { it.filter { c -> !c.isWhitespace() && c != '.' }.lowercase(Locale.ROOT) == w } || (home.currency.currencyCode == "TRY" && w in LIRA_WORDS)
    }

    private val LIRA_WORDS = setOf("tl", "try", "₺", "lira")

    /** Text fields show amounts without grouping so edits keep the decimal separator unambiguous. */
    fun input(kurus: Long): String = BigDecimal.valueOf(kurus, home.digits).stripTrailingZeros().toPlainString().replace('.', home.symbols.decimalSeparator)

    /** Quick-entry field filter (G1/D8): keep digits and both separators so `12,50` parses as typed. */
    fun quickInputFilter(v: String): String = v.filter { it.isDigit() || it == '.' || it == ',' }.take(12)

    /** `48.947,50`, in the US `48,947.50`; the small part only when there is one (`12.000`). */
    fun format(v: Long): String {
        val parts = BigDecimal.valueOf(v, home.digits).abs().toPlainString().split('.')
        val digits = whole(parts[0])
        val small = parts.getOrElse(1) { "" }
        val text = if (small.all { it == '0' }) digits else "$digits${home.symbols.decimalSeparator}$small"
        return if (v < 0) "−$text" else text
    }

    /** The digits grouped as the place does it, also where groups are not all of three (`12,34,567` in India). */
    private fun whole(digits: String): String {
        val f = NumberFormat.getIntegerInstance(home.locale) as? DecimalFormat ?: return digits
        // Digits stay 0-9 everywhere: that is what the text fields and the agent read back.
        f.decimalFormatSymbols = f.decimalFormatSymbols.apply { zeroDigit = '0' }
        return f.format(BigDecimal(digits))
    }

    /** A JSON number (already a number: no thousands guess, 12.5 stays 12,50) in the smallest unit. */
    fun number(s: String): Long? {
        val value = s.trim().toBigDecimalOrNull() ?: return null
        val integerDigits = value.precision().toLong() - value.scale()
        if (integerDigits > 17) return null
        if (integerDigits < -home.digits) return 0L
        return try {
            value.setScale(home.digits, RoundingMode.HALF_UP).movePointRight(home.digits).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** Whole units in the smallest one. */
    fun lira(l: Long): Long = l * one
}
