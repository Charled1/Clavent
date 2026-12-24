package dev.clavent.futures

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The automatic watchlist: the most traded USDT-M perpetuals, from Binance's public 24h ticker and exchange info. */
object TopSymbols {
    const val COUNT = 20

    /** Bases whose price is pegged to the dollar; trend analysis on them is meaningless. */
    val STABLE_BASES: Set<String> = setOf("USDC", "FDUSD", "TUSD", "DAI", "BUSD", "USDP")

    private val json = Json { ignoreUnknownKeys = true }

    /** Tradable USDT perpetuals ranked by 24h quote volume, highest first. Rows with unreadable data are skipped. */
    fun rank(
        tickersJson: String,
        exchangeInfoJson: String,
        n: Int = COUNT,
    ): List<String> {
        val eligible =
            (json.parseToJsonElement(exchangeInfoJson).jsonObject["symbols"] as? JsonArray).orEmpty()
                .mapNotNull { it as? JsonObject }
                .filter {
                    it.str("quoteAsset") == "USDT" &&
                        it.str("contractType") == "PERPETUAL" &&
                        it.str("status") == "TRADING" &&
                        it.str("baseAsset") !in STABLE_BASES
                }
                .mapNotNull { it.str("symbol") }
                .toSet()
        return json.parseToJsonElement(tickersJson).jsonArray
            .mapNotNull { it as? JsonObject }
            .mapNotNull { row ->
                val symbol = row.str("symbol") ?: return@mapNotNull null
                val volume = row.str("quoteVolume")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return@mapNotNull null
                if (symbol in eligible) symbol to volume else null
            }
            .sortedByDescending { it.second }
            .take(n)
            .map { it.first }
    }

    private fun JsonObject.str(name: String): String? = (get(name) as? JsonPrimitive)?.contentOrNull
}
