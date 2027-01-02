package dev.clavent.invest

import dev.clavent.budget.Money
import dev.clavent.country.Home
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import kotlin.math.abs

/** Display numbers the way the country writes them, whole units of its money, a real minus sign. */
object InvestFormat {
    private const val MINUS = "−"

    private fun pattern(p: String) = DecimalFormat(p, Home.now.symbols.apply { zeroDigit = '0' }).apply { roundingMode = RoundingMode.HALF_UP }

    fun tl(v: BigDecimal): String {
        val whole = v.setScale(0, RoundingMode.HALF_UP)
        val text = pattern("#,##0").format(whole.abs())
        return (if (whole.signum() < 0) MINUS else "") + "$text ${Money.sign}"
    }

    fun pct(d: Double): String {
        val rounded = Math.round(d * 10) / 10.0
        val sign =
            when {
                rounded > 0 -> "+"
                rounded < 0 -> MINUS
                else -> ""
            }
        val number = pattern("0.0").format(abs(rounded))
        // The sign stands before the number in Turkish, after it nearly everywhere else.
        return sign + if (Home.now.locale.language == "tr") "%$number" else "$number%"
    }

    fun qty(v: BigDecimal): String = pattern("#,##0.##########").format(v.stripTrailingZeros())

    /** A price shown with up to 4 decimals (fund prices are below 1 TL). */
    fun price(v: BigDecimal): String = pattern("#,##0.00##").format(v)

    fun deviationFlag(dev: Double?): Boolean = dev != null && abs(dev) >= InvestRules.DEVIATION_POINTS
}
