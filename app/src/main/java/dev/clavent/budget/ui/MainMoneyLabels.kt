package dev.clavent.budget.ui

import androidx.compose.runtime.Composable
import dev.clavent.budget.Money
import dev.clavent.country.Home
import dev.clavent.invest.InvestFormat
import java.math.BigDecimal
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Text pieces of the main balance and goals (user decisions 2026-12-06): hidden amounts, expected month, due month. */
object MainMoneyLabels {
    /** What "Tutarları gizle" shows in place of a number. Not translated: it is a mask, not a word. */
    const val MASK = "••••"

    fun amount(
        v: Long,
        hidden: Boolean,
    ): String = if (hidden) MASK else Money.format(v)

    /** The amount with its unit, for a sentence. */
    fun withUnit(
        v: Long,
        hidden: Boolean,
    ): String = amount(v, hidden) + "\u00A0" + Money.unit

    /** The widget and the "Bugün" strip: null while nothing is known. */
    fun strip(
        v: Long?,
        hidden: Boolean,
    ): String? = v?.let { amount(it, hidden) }

    /** The pool card's big number: whole lira and ",kk" drawn smaller (spec 2026-12-06: kuruş always shown, no rounding). */
    fun parts(
        v: Long,
        hidden: Boolean,
    ): Pair<String, String> {
        if (hidden) return MASK to ""
        val abs = Math.abs(v)
        val whole = Money.format(abs - abs % Money.one)
        val digits = Home.now.digits
        val small = if (digits == 0) "" else Home.now.symbols.decimalSeparator + (abs % Money.one).toString().padStart(digits, '0')
        return (if (v < 0) "−$whole" else whole) to small
    }

    fun signed(v: Long): String = if (v > 0) "+" + Money.format(v) else Money.format(v)

    /** Within a year: the month's name ("Şubat"); later: the year ("2031"). */
    fun eta(
        eta: YearMonth,
        now: YearMonth,
        locale: Locale = Locale.getDefault(),
    ): String =
        if (ChronoUnit.MONTHS.between(now, eta) < 12) {
            eta.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
        } else {
            eta.year.toString()
        }

    fun due(
        ym: YearMonth,
        locale: Locale = Locale.getDefault(),
    ): String = ym.format(DateTimeFormatter.ofPattern("LLL yyyy", locale)).replace(".", "").replaceFirstChar { it.titlecase(locale) }
}

/** "Tutarları gizle" for the screens below the budget screen; the budget screen provides it. */
val LocalHideAmounts = androidx.compose.runtime.compositionLocalOf { false }

/** An investment amount, or the mask when amounts are hidden (prices and percentages stay visible). */
@Composable
fun shownTl(v: BigDecimal): String = if (LocalHideAmounts.current) MainMoneyLabels.MASK + " " + Money.sign else InvestFormat.tl(v)

/** A holding's quantity reveals its value next to the price, so it is hidden with the amounts. */
@Composable
fun shownQty(v: BigDecimal): String = if (LocalHideAmounts.current) MainMoneyLabels.MASK else InvestFormat.qty(v)
