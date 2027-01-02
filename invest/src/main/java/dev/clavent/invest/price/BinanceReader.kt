package dev.clavent.invest.price

import dev.clavent.country.Home
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.math.BigDecimal
import java.net.URLEncoder
import java.time.LocalDateTime

/** Binance public spot ticker: crypto priced in USDT, treated as USD (ADR-0036). All symbols in one call. */
class BinanceReader(
    private val http: HttpGet,
    private val now: () -> LocalDateTime = { LocalDateTime.now(Home.now.zone) },
) : PriceReader {
    override val source = "binance"

    override suspend fun read(symbols: List<String>): Map<String, Quote> {
        if (symbols.isEmpty()) return emptyMap()
        val list = symbols.joinToString(",", "[", "]") { "\"${it}USDT\"" }
        val url = "https://api.binance.com/api/v3/ticker/price?symbols=" + URLEncoder.encode(list, "UTF-8")
        val body = http.get(HttpRequest(url)).getOrNull()
        val out =
            body?.let {
                runCatching {
                    val at = now()
                    (Json.parseToJsonElement(it) as JsonArray).mapNotNull { e ->
                        val o = e.jsonObject
                        val pair = o["symbol"]!!.jsonPrimitive.content
                        val sym = pair.removeSuffix("USDT").takeIf { s -> s in symbols } ?: return@mapNotNull null
                        sym to Quote(sym, BigDecimal(o["price"]!!.jsonPrimitive.content), "USD", at, source)
                    }.toMap()
                }.getOrNull()
            } ?: emptyMap()
        if (out.size < symbols.size) readFailed(source)
        return out
    }
}
