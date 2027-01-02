package dev.clavent.country

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.WeekFields
import java.util.Currency
import java.util.Locale

/** One value the agent read somewhere. The agent only reads; [settle] decides whether it counts. */
@Serializable
data class Reading(
    /** Plain decimal text, so nothing is lost on the way. */
    val value: String,
    val site: String,
    val official: Boolean = false,
    /** ISO day the value is for. */
    val period: String,
)

sealed interface Known {
    data class Yes(
        val value: BigDecimal,
        val sites: List<String>,
        val period: LocalDate,
    ) : Known

    /** No guess: the screen says "I don't know" and why. */
    data class No(
        val why: Why,
    ) : Known

    enum class Why { NO_SOURCE, DISAGREE, ONE_UNOFFICIAL }
}

/** A value without a source, too old, out of [range] or contradicted is not kept. One official source is enough; of others it takes two sites. */
fun settle(
    all: List<Reading>,
    today: LocalDate,
    maxAgeDays: Long,
    range: ClosedRange<BigDecimal>,
): Known {
    val ok =
        all.mapNotNull { r ->
            val v = r.value.trim().toBigDecimalOrNull() ?: return@mapNotNull null
            val day = runCatching { LocalDate.parse(r.period) }.getOrNull() ?: return@mapNotNull null
            Triple(r, v, day).takeIf { r.site.isNotBlank() && v in range && !day.isAfter(today) && !day.isBefore(today.minusDays(maxAgeDays)) }
        }
    if (ok.isEmpty()) return Known.No(Known.Why.NO_SOURCE)
    val official = ok.filter { it.first.official }
    val use = official.ifEmpty { ok }
    if (use.map { it.second.stripTrailingZeros() }.distinct().size > 1) return Known.No(Known.Why.DISAGREE)
    val sites = use.map { it.first.site.trim().lowercase(Locale.ROOT) }.distinct()
    if (official.isEmpty() && sites.size < 2) return Known.No(Known.Why.ONE_UNOFFICIAL)
    return Known.Yes(use.first().second, sites, use.maxOf { it.third })
}

/** Everything that depends on where the user lives. No country is built into the code; the phone names it, the user may change it. */
data class Country(
    val code: String,
    val locale: Locale,
    val currency: Currency,
    val zone: ZoneId,
    val weekend: Set<DayOfWeek>,
) {
    /** Decimal places of the smallest unit: 2 for the lira, 0 for the yen, 3 for the Kuwaiti dinar. */
    val digits: Int get() = currency.defaultFractionDigits.coerceIn(0, 3)

    val symbols: DecimalFormatSymbols get() = DecimalFormatSymbols.getInstance(locale)

    /** "₺", "€", "¥"; the code where the country has no sign of its own. */
    val sign: String get() = currency.getSymbol(locale)

    /** What people write after an amount in plain text. */
    val unit: String get() = if (currency.currencyCode == "TRY") "TL" else currency.currencyCode

    val language: String get() = locale.getDisplayLanguage(Locale.ENGLISH).ifBlank { "English" }

    fun name(inLocale: Locale): String = Locale("", code).getDisplayCountry(inLocale)

    companion object {
        /** Where the phone's own calendar data has nothing better, Saturday and Sunday. */
        private val FRIDAY_SATURDAY = setOf("BH", "DZ", "EG", "IQ", "JO", "KW", "LY", "OM", "QA", "SA", "SD", "SY", "YE")

        /** [phone] is the phone's language and region, [region] the user's own choice, null when the phone names no country with a currency. */
        fun of(
            phone: Locale,
            zone: ZoneId,
            region: String = phone.country,
        ): Country? {
            val code = region.uppercase(Locale.ROOT)
            val currency = runCatching { Currency.getInstance(Locale("", code)) }.getOrNull() ?: return null
            // The number style of the place, in the phone's language when it is spoken there, else in the place's own.
            val locale =
                when {
                    phone.country == code -> phone
                    else -> Locale.getAvailableLocales().firstOrNull { it.country == code && it.language == phone.language } ?: Locale(phone.language, code)
                }
            val weekend =
                when (code) {
                    in FRIDAY_SATURDAY -> setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
                    "IR", "AF" -> setOf(DayOfWeek.FRIDAY)
                    "NP" -> setOf(DayOfWeek.SATURDAY)
                    else -> setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
                }
            return Country(code, locale, currency, zone, weekend)
        }

        private val SUFFIX =
            mapOf(
                "TR" to ".IS", "DE" to ".DE", "GB" to ".L", "FR" to ".PA", "NL" to ".AS", "BE" to ".BR", "PT" to ".LS", "IE" to ".IR", "IT" to ".MI",
                "ES" to ".MC", "CH" to ".SW", "AT" to ".VI", "SE" to ".ST", "NO" to ".OL", "DK" to ".CO", "FI" to ".HE", "PL" to ".WA", "GR" to ".AT",
                "JP" to ".T", "IN" to ".NS", "HK" to ".HK", "KR" to ".KS", "TW" to ".TW", "SG" to ".SI", "MY" to ".KL", "ID" to ".JK", "TH" to ".BK",
                "AU" to ".AX", "NZ" to ".NZ", "CA" to ".TO", "BR" to ".SA", "MX" to ".MX", "AR" to ".BA", "CL" to ".SN", "SA" to ".SR", "IL" to ".TA",
                "ZA" to ".JO", "KW" to ".KW", "QA" to ".QA", "EG" to ".CA",
            )

        val TURKEY =
            Country(
                "TR",
                Locale.forLanguageTag("tr-TR"),
                Currency.getInstance("TRY"),
                ZoneId.of("Europe/Istanbul"),
                setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
            )
    }

    /** What Yahoo puts after a share of this country's exchange ("THYAO.IS", "SAP.DE"); empty in the US, null where it is not known here. */
    val shareSuffix: String? get() =
        when (code) {
            "US" -> ""
            else -> SUFFIX[code]
        }

    /**
     * A small everyday amount in whole units (₺50, €5, ¥500): only where a slider or a cap has to start somewhere. It says
     * nothing about prices and the user moves it as they like.
     */
    val pocket: Int get() =
        when (currency.currencyCode) {
            "TRY" -> 50
            "IDR", "VND", "IRR", "LAK", "UZS", "GNF", "LBP" -> 50_000
            "KRW", "COP", "CLP", "PYG", "TZS", "UGX", "MMK", "KHR", "MNT", "IQD", "NGN", "ARS" -> 5_000
            "JPY", "HUF", "INR", "PKR", "LKR", "KZT", "RSD", "RUB", "PHP", "ISK", "AMD", "CRC", "KES" -> 500
            "CZK", "SEK", "NOK", "DKK", "TWD", "THB", "ZAR", "MXN", "UAH", "EGP", "BDT", "MDL", "MKD" -> 50
            else -> 5
        }

    fun firstDay(): DayOfWeek = WeekFields.of(locale).firstDayOfWeek
}

/** The country the whole app counts in. Set once at the start and when the user changes it; tests set their own. */
object Home {
    @Volatile var now: Country = Country.TURKEY
}
