package dev.clavent.invest.price

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

/**
 * TEFAS fund prices (daily, TRY). The site's own JSON endpoint `fonFiyatBilgiGetir` (the older `BindHistoryInfo` was
 * retired in 2026); one call per fund returns the last months of daily prices, and the newest row wins.
 */
class TefasReader(
    private val http: HttpGet,
) : PriceReader {
    override val source = "tefas"

    override suspend fun read(symbols: List<String>): Map<String, Quote> {
        val out = mutableMapOf<String, Quote>()
        var failed = false
        for (code in symbols) {
            val quote = prices(code)?.maxByOrNull { it.day }?.let { Quote(code, it.price, "TRY", it.day.atTime(CLOSE), source, it.title) }
            if (quote == null) failed = true else out[code] = quote
        }
        if (failed) readFailed(source)
        return out
    }

    /** The last [months] (one of [PERIODS]) of daily prices, oldest first; the yield of a money market fund is read off them. */
    suspend fun history(
        code: String,
        months: Int = 1,
    ): List<Pair<LocalDate, BigDecimal>> = prices(code, months)?.map { it.day to it.price }?.sortedBy { it.first } ?: emptyList<Pair<LocalDate, BigDecimal>>().also { readFailed(source) }

    private class Row(
        val day: LocalDate,
        val price: BigDecimal,
        val title: String?,
    )

    private suspend fun prices(
        code: String,
        months: Int = 1,
    ): List<Row>? {
        val body = """{"fonKodu":"$code","dil":"TR","periyod":$months}"""
        return http.get(HttpRequest(URL, body, HEADERS)).getOrNull()?.let { parse(code, it) }?.takeIf { it.isNotEmpty() }
    }

    private fun parse(
        code: String,
        body: String,
    ): List<Row>? =
        runCatching {
            (Json.parseToJsonElement(body) as JsonObject)["resultList"]!!.jsonArray
                .map { it.jsonObject }
                .filter { it["fonKodu"]?.jsonPrimitive?.content.equals(code, ignoreCase = true) }
                .mapNotNull { row ->
                    val date = LocalDate.parse(row["tarih"]!!.jsonPrimitive.content.take(10))
                    val price = BigDecimal(row["fiyat"]!!.jsonPrimitive.content)
                    if (price.signum() > 0) Row(date, price, row["fonUnvan"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }) else null
                }
        }.getOrNull()

    companion object {
        /** The periods the site itself offers, in months. */
        val PERIODS = listOf(1, 3, 6, 12, 36, 60)
        private const val URL = "https://www.tefas.gov.tr/api/funds/fonFiyatBilgiGetir"
        private val CLOSE: LocalTime = LocalTime.of(18, 0)
        private val HEADERS =
            mapOf(
                "Content-Type" to "application/json",
                "X-Requested-With" to "XMLHttpRequest",
                "Accept" to "application/json",
                "Origin" to "https://www.tefas.gov.tr",
                "Referer" to "https://www.tefas.gov.tr/tr/fon-verileri",
            )
    }
}
