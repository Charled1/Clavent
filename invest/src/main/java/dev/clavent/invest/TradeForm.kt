package dev.clavent.invest

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

data class ParsedTrade(
    val quantity: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val date: LocalDate,
)

/** Validates the manual trade form; numbers in Turkish or plain notation, dates as dd.MM.yyyy (empty = today). */
object TradeForm {
    private val DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)

    fun parse(
        qty: String,
        price: String,
        fee: String,
        date: String,
        today: LocalDate,
        tryPriced: Boolean = true,
    ): Result<ParsedTrade> =
        runCatching {
            val q = requireNotNull(parseAmount(qty)) { "quantity" }
            val p = requireNotNull(parseAmount(price, thousandsDot = tryPriced)) { "price" }
            val f = if (fee.isBlank()) BigDecimal.ZERO else requireNotNull(parseAmount(fee)) { "fee" }
            require(q.signum() > 0 && p.signum() > 0 && f.signum() >= 0) { "range" }
            val d = if (date.isBlank()) today else LocalDate.parse(date.trim(), DATE)
            ParsedTrade(q, p, f, d)
        }
}
