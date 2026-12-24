package dev.clavent.invest

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/** Display numbers the Turkish way: dot thousands, comma decimals, whole lira, a real minus sign. */
object InvestFormat {
    private const val MINUS = "−"
    private val TR = DecimalFormatSymbols(Locale.forLanguageTag("tr"))

    private fun pattern(p: String) = DecimalFormat(p, TR).apply { roundingMode = RoundingMode.HALF_UP }

    fun tl(v: BigDecimal): String {
        val whole = v.setScale(0, RoundingMode.HALF_UP)
        val text = pattern("#,##0").format(whole.abs())
        return (if (whole.signum() < 0) MINUS else "") + "$text ₺"
    }

    fun pct(d: Double): String {
        val rounded = Math.round(d * 10) / 10.0
        val sign =
            when {
                rounded > 0 -> "+"
                rounded < 0 -> MINUS
                else -> ""
            }
        return sign + "%" + pattern("0.0").format(abs(rounded))
    }

    fun qty(v: BigDecimal): String = pattern("#,##0.##########").format(v.stripTrailingZeros())

    /** A price shown with up to 4 decimals (fund prices are below 1 TL). */
    fun price(v: BigDecimal): String = pattern("#,##0.00##").format(v)

    fun deviationFlag(dev: Double?): Boolean = dev != null && abs(dev) >= InvestRules.DEVIATION_POINTS
}
