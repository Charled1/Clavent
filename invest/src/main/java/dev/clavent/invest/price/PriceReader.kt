package dev.clavent.invest.price

import dev.clavent.diag.DiagLog
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId

/** One price as a source reported it. [symbol] is the key the reader was asked for. */
data class Quote(
    val symbol: String,
    val price: BigDecimal,
    val currency: String,
    val at: LocalDateTime,
    val source: String,
    /** The asset's own title, where the source tells it. */
    val title: String? = null,
)

/**
 * A keyless price source (ADR-0036). A symbol that fails is simply missing from the answer; a reader never throws, so
 * one broken source only makes its own assets stale.
 */
interface PriceReader {
    val source: String

    suspend fun read(symbols: List<String>): Map<String, Quote>
}

internal val ISTANBUL: ZoneId = ZoneId.of("Europe/Istanbul")

/** Logs only that a source failed: never symbols, prices or amounts (CLAUDE.md rule 6). */
internal fun readFailed(source: String) = DiagLog.log("Invest", "$source read failed")
