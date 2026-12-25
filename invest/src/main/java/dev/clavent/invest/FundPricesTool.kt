package dev.clavent.invest

import dev.clavent.invest.price.TefasReader
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ErrorCode
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.failed
import dev.clavent.mcp.untrusted
import java.io.IOException
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.IsoFields
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private typealias DayPrice = Pair<LocalDate, BigDecimal>

/**
 * A TEFAS fund's past prices (ADR-0107). The app already read them for its own sums; without a tool the agent had to look
 * for the address itself. [read] gives the days of the last months, oldest first, or nothing when it could not.
 */
fun fundPricesTool(
    read: suspend (code: String, months: Int) -> List<DayPrice>,
    now: () -> LocalDateTime = LocalDateTime::now,
): PhoneTool = FundPricesTool(read, now)

private class FundPricesTool(
    private val read: suspend (String, Int) -> List<DayPrice>,
    private val now: () -> LocalDateTime,
) : SimpleTool(
        "fund_prices",
        "budget",
        Risk.READ,
        "Past prices (TRY) of a Turkish fund from TEFAS, by its code: how it did over the last 1, 3, 6, 12, 36 or 60 months, " +
            "with the change over the period and the same pace over a year. Use it instead of searching the web or writing a " +
            "script. TEFAS writes a day's price the next morning. Nothing is recorded.\nPolicy: runs directly.",
        {
            string("code", "The fund code, e.g. TTE", required = true)
            integer("months", "1, 3, 6, 12, 36 or 60 (default 1)")
            string("every", "day | week | month; by default days up to 3 months, weeks up to 12, then months")
        },
    ) {
    private class Known(
        val at: LocalDateTime,
        val prices: List<DayPrice>,
    )

    private val known = ConcurrentHashMap<Pair<String, Int>, Known>()

    override suspend fun run(args: Args): ToolResult {
        val code = args.reqStr("code").trim().uppercase(Locale.ROOT)
        if (!CODE.matches(code)) throw ToolArgumentException("code must be a fund code of 2-6 letters or digits")
        val months = args.int("months") ?: 1
        if (months !in TefasReader.PERIODS) throw ToolArgumentException("months must be one of ${TefasReader.PERIODS.joinToString()}")
        val every =
            args.str("every")?.trim()?.lowercase(Locale.ROOT) ?: if (months <= QUARTER) {
                DAY
            } else if (months <= YEAR) {
                WEEK
            } else {
                MONTH
            }
        val prices = prices(code, months)
        if (prices.isEmpty()) return failed(ErrorCode.UNAVAILABLE, "TEFAS gave no price for $code: the code may be wrong or the site is not answering")
        val shown =
            when (every) {
                DAY -> prices
                WEEK -> thin(prices) { it.get(IsoFields.WEEK_BASED_YEAR) to it.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) }
                MONTH -> thin(prices) { it.year to it.monthValue }
                else -> throw ToolArgumentException("every must be day | week | month")
            }
        if (shown.size > MAX_ROWS) return failed(ErrorCode.INVALID_ARGUMENT, "${shown.size} rows are too many; ask with every=week or every=month")
        val rows = shown.joinToString("\n") { (day, price) -> "$day,${price.toPlainString()}" }
        return ToolResult("${summary(code, prices)}\n${untrusted("tefas", "date,price\n$rows")}", Effect.NO_CHANGE)
    }

    private suspend fun prices(
        code: String,
        months: Int,
    ): List<DayPrice> {
        val key = code to months
        known[key]?.takeIf { it.at.plusMinutes(FRESH_MINUTES) > now() }?.let { return it.prices }
        val fresh =
            try {
                read(code, months)
            } catch (e: IOException) {
                emptyList()
            }
        if (fresh.isNotEmpty()) known[key] = Known(now(), fresh)
        return fresh
    }

    /** The first price, then the last one of every group, so both ends of the period are always there. */
    private fun thin(
        prices: List<DayPrice>,
        group: (LocalDate) -> Any,
    ): List<DayPrice> = (listOf(prices.first()) + prices.groupBy { group(it.first) }.values.map { it.last() }).distinctBy { it.first }

    private fun summary(
        code: String,
        prices: List<DayPrice>,
    ): String {
        val (from, first) = prices.first()
        val (to, last) = prices.last()
        val days = ChronoUnit.DAYS.between(from, to)
        val change = last.divide(first, MathContext.DECIMAL64).subtract(BigDecimal.ONE)
        val pace = if (days < MIN_PACE_DAYS) "" else ", ${percent(change.multiply(BigDecimal(DAYS_A_YEAR)).divide(BigDecimal(days), MathContext.DECIMAL64))} a year (simple)"
        return "$code, $from to $to: change ${percent(change)}$pace; ${prices.size} daily prices."
    }

    private fun percent(share: BigDecimal) = share.multiply(BigDecimal(HUNDRED)).setScale(2, RoundingMode.HALF_UP).toPlainString() + " %"

    private companion object {
        val CODE = Regex("[A-Z0-9]{2,6}")
        const val DAY = "day"
        const val WEEK = "week"
        const val MONTH = "month"
        const val QUARTER = 3
        const val YEAR = 12
        const val MAX_ROWS = 300
        const val FRESH_MINUTES = 30L
        const val MIN_PACE_DAYS = 7L
        const val DAYS_A_YEAR = 365
        const val HUNDRED = 100
    }
}
