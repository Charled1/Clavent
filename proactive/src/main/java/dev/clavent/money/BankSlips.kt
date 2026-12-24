package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/** What a bank notification says, or why it is left alone. */
sealed interface SlipRead {
    data class Got(val slip: Slip) : SlipRead

    /** A credit card purchase: the bill is what the budget records, so it would count twice. */
    data object Card : SlipRead

    data object Other : SlipRead
}

/**
 * Reads the amount, the place and the direction of a bank notification on the phone; the text is never kept. A code, a
 * campaign, a limit or a refused payment is not a payment. Nothing read here is written to the budget without a yes.
 */
object BankSlips {
    private const val NUMBER = """\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d+(?:[.,]\d{1,2})?"""
    private val AMOUNT = Regex("""(?:₺\s*($NUMBER)|($NUMBER)\s*(?:TL|TRY|₺)(?![A-Za-z]))""", RegexOption.IGNORE_CASE)
    private val SECRET = Regex("""sifre|\bkod(u|unuz)?\b|dogrula|parola""")
    private val NOISE = Regex("""kampanya|firsat|kazan|indirim|basvur|teklif|son odeme|ekstre|asgari|hatirlat|cekilis|puan""")
    private val FAILED = Regex("""yetersiz|gerceklesmedi|reddedil|onaylanmadi|basarisiz|iptal|iade""")
    private val SPEND = Regex("""harca|alisveris|odeme|islem|cekil|cekim|provizyon|gonder|cikis|satin al""")
    private val COMES = Regex("""yatti|yatirildi|gelen|geldi|alindi|hesabiniza|aktarildi|alacak""")
    private val PAY = Regex("""\bmaas""")
    private val CREDIT = Regex("""kredi ?kart""")
    private val NOT_THIS = Regex("""(bakiye\w*|limit\w*|kalan|kullanilabilir|borc\w*|toplam)[^.;]{0,24}$""")
    private val PLACE =
        listOf(
            Regex("""(?:işyeri|isyeri|üye işyeri|açıklama)\s*[:\-]\s*([^,.;]{2,40})""", RegexOption.IGNORE_CASE),
            Regex("""([A-ZÇĞİÖŞÜ0-9][A-ZÇĞİÖŞÜ0-9&*./ \-]{1,38}?)\s*(?:['’](?:de|da|te|ta|den|dan|ten|tan)\b|\s(?:işyerinde|isyerinde|isimli|adlı|firmasında))"""),
            Regex("""\b((?:[A-ZÇĞİÖŞÜ][A-ZÇĞİÖŞÜ0-9&*./\-]{2,})(?:\s+[A-ZÇĞİÖŞÜ0-9&*./\-]{2,}){0,3})"""),
        )
    private val NOT_PLACE = Regex("""^(TL|TRY|TRL|FAST|EFT|HAVALE|POS|ATM|IBAN|SMS|BANKA|KART|SAYIN)$""")
    private val TAIL = Regex("""\s+(A\.?[ŞS]\.?|LTD\.?|ŞTİ\.?|TİC\.?|SAN\.?|TR|ISTANBUL|İSTANBUL|ANKARA|IZMIR|İZMİR|\d{3,}).*$""")

    fun read(
        app: String,
        bank: String,
        title: String,
        text: String,
        at: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): SlipRead {
        val whole = "$title. $text"
        val folded = SuggestionRules.fold(whole)
        if (SECRET.containsMatchIn(folded) || NOISE.containsMatchIn(folded) || FAILED.containsMatchIn(folded)) return SlipRead.Other
        val comes = COMES.containsMatchIn(folded)
        val spend = SPEND.containsMatchIn(folded)
        if (!comes && !spend) return SlipRead.Other
        val found =
            AMOUNT.findAll(whole).firstOrNull { m -> !NOT_THIS.containsMatchIn(SuggestionRules.fold(whole.substring(0, m.range.first))) } ?: return SlipRead.Other
        val amount = Money.parse(found.groupValues[1].ifEmpty { found.groupValues[2] })?.takeIf { it > 0 } ?: return SlipRead.Other
        val sort =
            when {
                PAY.containsMatchIn(folded) && comes -> SlipSort.PAY
                comes && !spend || comes && Regex("""gelen|yatti|yatirildi""").containsMatchIn(folded) -> SlipSort.INCOME
                else -> SlipSort.SPEND
            }
        if (sort == SlipSort.SPEND && CREDIT.containsMatchIn(folded)) return SlipRead.Card
        val place = place(text).orEmpty()
        val time = Instant.ofEpochMilli(at).atZone(zone)
        val id = hash("$app|$amount|$place|${time.toLocalDate()}|$sort|${time.hour}")
        return SlipRead.Got(
            Slip(id, time.toLocalDate(), "%02d:%02d".format(Locale.ROOT, time.hour, time.minute), amount, sort, place, category(place), bank, app),
        )
    }

    private fun place(text: String): String? =
        PLACE.firstNotNullOfOrNull { r ->
            r.findAll(text).map { it.groupValues[1].trim().replace(TAIL, "").trim(' ', '-', '*', '/', '.') }
                .firstOrNull { p -> p.length >= 2 && p.any(Char::isLetter) && !NOT_PLACE.matches(p) && !AMOUNT.containsMatchIn(p) }
        }?.let(::tidy)

    /** "MIGROS TICARET" reads better as "Migros Ticaret". */
    private fun tidy(p: String): String {
        // Banks often write without Turkish letters: there I is the capital of i.
        val tr = if (p.any { it in "ÇĞİÖŞÜ" }) Locale.forLanguageTag("tr") else Locale.ROOT
        return p.split(Regex("""\s+""")).joinToString(" ") { w -> if (w.length <= 3) w else w.lowercase(tr).replaceFirstChar { it.titlecase(tr) } }.take(PLACE_LENGTH)
    }

    private val KNOWN =
        listOf(
            "Market" to "migros|bim |bim$|a101|sok market|carrefour|macrocenter|market|manav|kasap|firin|file ",
            "Ulaşım" to "shell|opet|petrol|aytemiz|akaryakit|istanbulkart|taksi|uber|bitaksi|metro|otopark|hgs|ogs",
            "Yemek" to "yemeksepeti|getir|trendyol yemek|restoran|restaurant|lokanta|kebap|burger|pizza|doner|kafe|cafe|kahve|coffee|starbucks|pastane|borek",
            "Sağlık" to "eczane|hastane|klinik|saglik",
            "Abonelik" to "netflix|spotify|youtube|disney|exxen|blutv|icloud|google",
            "Alışveriş" to "trendyol|hepsiburada|amazon|n11|zara|lc waikiki|defacto|koton|boyner|decathlon|teknosa|mediamarkt|ikea",
        ).map { (name, words) -> name to Regex(words) }

    private fun category(place: String): String {
        val f = SuggestionRules.fold(place)
        return KNOWN.firstOrNull { (_, words) -> words.containsMatchIn(f) }?.first.orEmpty()
    }

    /** The user's own habit wins over the word list: what this place was filed under before. */
    fun learned(
        slip: Slip,
        entries: List<Entry>,
    ): String {
        val first = SuggestionRules.fold(slip.place).split(' ').firstOrNull { it.length >= PLACE_WORD } ?: return slip.category
        return entries.filter { it.kind == Kind.VARIABLE && SuggestionRules.fold(it.note).contains(first) }
            .groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key ?: slip.category
    }

    /** The user told the assistant already: same amount, within a day. */
    fun twin(
        slip: Slip,
        entries: List<Entry>,
    ): Entry? =
        entries.firstOrNull {
            it.amount == slip.amount && (it.kind == Kind.INCOME) == (slip.sort != SlipSort.SPEND) && it.kind != Kind.TRANSFER &&
                Math.abs(ChronoUnit.DAYS.between(it.date, slip.day)) <= 1
        }

    private fun hash(s: String) =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(ID_BYTES).joinToString("") { "%02x".format(Locale.ROOT, it) }

    private const val PLACE_LENGTH = 32
    private const val PLACE_WORD = 4
    private const val ID_BYTES = 6
}

/** The three facts the app works out by itself and asks about before using. */
sealed interface MoneyQuestion {
    val id: String

    data class Payday(val day: Int, val amount: Long, val months: Int) : MoneyQuestion {
        override val id get() = "payday:$day"
    }

    data class FundCode(val code: String, val name: String) : MoneyQuestion {
        override val id get() = "fund:$code"
    }

    data class Bank(val app: String, val name: String, val count: Int) : MoneyQuestion {
        override val id get() = "bank:$app"
    }

    /** Payday has come and no pay is written. */
    data class PayCame(val day: LocalDate) : MoneyQuestion {
        override val id get() = "pay:$day"
    }
}
