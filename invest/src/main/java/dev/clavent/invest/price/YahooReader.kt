package dev.clavent.invest.price

import dev.clavent.country.Home
import dev.clavent.invest.AssetClass
import dev.clavent.invest.PortfolioView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.math.BigDecimal
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDateTime

/** Yahoo Finance chart endpoint: shares, ounce gold/silver and other commodities, the dollar's rate. One call per ticker. */
class YahooReader(
    private val http: HttpGet,
) : PriceReader {
    override val source = "yahoo"

    override suspend fun read(symbols: List<String>): Map<String, Quote> {
        val out = mutableMapOf<String, Quote>()
        var failed = false
        for (sym in symbols) {
            val url = "https://query1.finance.yahoo.com/v8/finance/chart/${URLEncoder.encode(sym, "UTF-8")}?range=1d&interval=1d"
            val quote = http.get(HttpRequest(url)).getOrNull()?.let { parse(sym, it) }
            if (quote == null) failed = true else out[sym] = quote
        }
        if (failed) readFailed(source)
        return out
    }

    private fun parse(
        sym: String,
        body: String,
    ): Quote? =
        runCatching {
            val meta = (Json.parseToJsonElement(body) as JsonObject)["chart"]!!.jsonObject["result"]!!.jsonArray[0].jsonObject["meta"]!!.jsonObject
            val told = meta["currency"]!!.jsonPrimitive.content
            // London, Johannesburg and Tel Aviv quote in hundredths of their money.
            val currency = SMALL[told] ?: told
            val price = BigDecimal(meta["regularMarketPrice"]!!.jsonPrimitive.content).let { if (told in SMALL) it.movePointLeft(2) else it }
            val at = LocalDateTime.ofInstant(Instant.ofEpochSecond(meta["regularMarketTime"]!!.jsonPrimitive.long), Home.now.zone)
            Quote(sym, price, currency, at, source)
        }.getOrNull()

    companion object {
        private val SMALL = mapOf("GBp" to "GBP", "GBX" to "GBP", "ZAc" to "ZAR", "ILA" to "ILS")

        /** The Yahoo ticker for one of our assets (gram and çeyrek gold are derived from `GC=F` by the updater). */
        fun ticker(
            cls: AssetClass,
            symbol: String,
        ): String =
            when {
                // A symbol with a dot names its exchange itself.
                cls == AssetClass.BIST -> if ('.' in symbol) symbol else symbol + Home.now.shareSuffix.orEmpty()
                symbol == "XAU" -> "GC=F"
                symbol == "XAG" -> "SI=F"
                symbol == PortfolioView.USDTRY -> "$symbol=X"
                else -> symbol
            }
    }
}
