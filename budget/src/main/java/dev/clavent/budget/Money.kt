package dev.clavent.budget

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Amounts in kuruş (spec 2026-12-06 "Net tutar"): typed as a Turkish user does, `1.250,50`, `1250.5`, `12.500`, `450 TL`,
 * stored ×100 so nothing is rounded to a whole lira.
 */
object Money {
    private val NOISE = Regex("""(?i)\s|tl|try|₺""")

    fun parse(s: String): Long? {
        var t = s.replace(NOISE, "").replace('−', '-')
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
                dots + commas > 1 && (dots == 0 || commas == 0) &&
                    t.split('.', ',').let { groups -> groups.first().length in 1..3 && groups.drop(1).all { it.length == 3 } } ->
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

    /** Text fields show lira without grouping so edits keep the decimal separator unambiguous. */
    fun input(kurus: Long): String = BigDecimal.valueOf(kurus, 2).stripTrailingZeros().toPlainString().replace('.', ',')

    /** Quick-entry field filter (G1/D8): keep digits and both separators so `12,50` parses as typed. */
    fun quickInputFilter(v: String): String = v.filter { it.isDigit() || it == '.' || it == ',' }.take(12)

    /** `48.947,50`; the kuruş part only when there is one (`12.000`). */
    fun format(v: Long): String {
        val parts = BigDecimal.valueOf(v, 2).abs().toPlainString().split('.')
        val digits = parts[0].reversed().chunked(3).joinToString(".").reversed()
        val text = if (parts[1] == "00") digits else "$digits,${parts[1]}"
        return if (v < 0) "−$text" else text
    }

    /** A JSON number (already a number: no thousands guess, 12.5 stays 12,50) as kuruş. */
    fun number(s: String): Long? {
        val value = s.trim().toBigDecimalOrNull() ?: return null
        val integerDigits = value.precision().toLong() - value.scale()
        if (integerDigits > 17) return null
        if (integerDigits < -2) return 0L
        return try {
            value.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    }

    /** Whole lira as kuruş. */
    fun lira(l: Long): Long = l * 100
}
