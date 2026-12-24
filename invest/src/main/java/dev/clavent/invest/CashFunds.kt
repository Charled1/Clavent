package dev.clavent.invest

import dev.clavent.invest.db.AssetRow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Locale

/**
 * Money market funds are money waiting to be spent, not an investment (ADR-0101): they stay out of the portfolio's list,
 * totals and history. [pocket] is the fund the budget counts; [places] is what the user said about a fund, and it beats
 * the rest: true shows it as an investment, false keeps it out whatever its name.
 */
data class CashFunds(
    val pocket: String? = null,
    val places: Map<String, Boolean> = emptyMap(),
) {
    fun hides(asset: AssetRow): Boolean = asset.cls == AssetClass.FUND && !(places[asset.symbol] ?: !(asset.symbol == pocket || isMarket(asset.name)))

    companion object {
        private val TR = Locale.forLanguageTag("tr")
        private val MARKET = Regex("""para piyasa|\bppf\b""")

        /** Read off the fund's title, "… PARA PİYASASI (TL) FONU". */
        fun isMarket(name: String): Boolean = MARKET.containsMatchIn(name.lowercase(TR).replace('ı', 'i'))

        /** TEFAS writes titles in capitals; what is in brackets stays as it is. */
        fun title(raw: String): String =
            raw.trim().split(Regex("""\s+""")).joinToString(" ") { w ->
                if (w.startsWith("(")) w else w.lowercase(TR).replaceFirstChar { it.titlecase(TR) }
            }
    }
}

/** What the user said about where a fund belongs; the agent writes it. */
interface FundPlaces {
    val state: StateFlow<Map<String, Boolean>>

    /** [invested] null forgets it: the fund's kind decides again. */
    fun put(
        symbol: String,
        invested: Boolean?,
    )
}

class MemoryFundPlaces(
    initial: Map<String, Boolean> = emptyMap(),
) : FundPlaces {
    override val state = MutableStateFlow(initial)

    override fun put(
        symbol: String,
        invested: Boolean?,
    ) {
        state.value = if (invested == null) state.value - symbol else state.value + (symbol to invested)
    }
}
