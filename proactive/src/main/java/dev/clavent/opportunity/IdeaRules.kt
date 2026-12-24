package dev.clavent.opportunity

import dev.clavent.assistant.SuggestionRules
import java.time.LocalDate

/** What the model says about its own idea; a yes to any of these ends it. */
data class Says(
    val licence: Boolean = false,
    val othersWork: Boolean = false,
    val login: Boolean = false,
    val breaksRules: Boolean = false,
)

/** What a trial may cost at most. */
data class Room(
    /** The user's hours in two weeks. */
    val hours: Double,
    val money: Int = MONEY,
) {
    companion object {
        const val MONEY = 250
        const val WEEKS = 2
    }
}

/** The bars an idea has to clear. They stand in code, so a good story does not get past them. */
object IdeaRules {
    const val PER_WEEK = 3
    const val QUIET_DAYS = 90L
    const val AGAINST = 2
    private const val ASKERS = 3
    private const val TWO = 2
    private const val FRESH_MONTHS = 12L
    private const val ALIKE = 0.6

    private val LICENCE =
        starts(
            "ilac", "takviye", "diyet", "zayiflama", "tedavi", "terapi", "psikolog", "hastalik", "hukuk", "avukat", "dilekce", "yatirim tavsiye", "yatirim danis", "yatirim sinyal", "yatirim grub", "borsa", "hisse sen",
            "kripto", "bitcoin", "sinyal grub", "bahis", "iddaa", "kumar", "casino", "kredi bul", "sigorta sat",
            "supplement", "medical", "diet plan", "therapy", "legal advice", "lawyer", "investment advice", "investment signal", "stock tip", "crypto", "betting", "gambling", "forex", "loan broker",
        )
    private val OTHERS =
        starts("cikmis soru", "korsan", "film kesit", "dizi kesit", "mac ozet", "ders kitabi pdf", "reupload", "pirated", "movie clips", "leaked", "past exam paper")
    private val RULES =
        starts(
            "takipci sat", "begeni sat", "yorum sat", "sahte yorum", "bot hesap", "toplu mesaj", "toplu dm", "coklu hesap",
            "sell followers", "buy followers", "fake review", "bot account", "mass dm", "bulk message", "follow for follow",
        )

    /** Pages that sell the dream of income; they prove that courses sell and nothing else. */
    private val DREAM =
        starts(
            "pasif gelir", "ek gelir", "evden para", "para kazanma", "para kazandiran", "ayda kazan", "zengin ol", "is fikri", "is fikirleri",
            "passive income", "side hustle", "make money", "earn money", "get rich", "business idea",
        )

    /** Folded words that begin with one of these; "hisse sen" also meets "hisse senetleri". */
    private fun starts(vararg words: String) = Regex("(^|[^a-z0-9])(" + words.joinToString("|") { Regex.escape(it) } + ")")

    fun dreams(text: String): Boolean = DREAM.hits(text)

    private fun Regex.hits(text: String) = containsMatchIn(SuggestionRules.fold(text))

    /** The reason no proof can mend. Null: the idea may be looked at. */
    fun barred(
        title: String,
        what: String,
        says: Says,
        hours: Double,
        money: Int,
        room: Room,
    ): Barred? {
        val text = "$title. $what"
        return when {
            says.licence || LICENCE.hits(text) -> Barred.LICENCE
            says.othersWork || OTHERS.hits(text) -> Barred.OTHERS_WORK
            says.breaksRules || RULES.hits(text) -> Barred.PLATFORM
            says.login -> Barred.LOGIN
            money > room.money -> Barred.MONEY
            hours > room.hours -> Barred.HOURS
            else -> null
        }
    }

    /** What is missing, in words the model can act on; empty when the proofs hold. */
    fun missing(
        askers: List<Proof>,
        payers: List<Proof>,
        today: LocalDate,
    ): List<String> =
        buildList {
            val all = askers + payers
            if (askers.map { Pages.address(it.url) }.distinct().size < ASKERS) add("askers needs $ASKERS different pages")
            if (askers.map { Pages.plain(it.quote) }.distinct().size < askers.size) add("the same words on two pages are one source, a copy proves nothing")
            if (askers.map { it.kind }.distinct().size < TWO || askers.map { Pages.host(it.url) }.distinct().size < TWO) {
                add("askers needs at least $TWO kinds of page on at least $TWO sites")
            }
            all.groupBy { Pages.host(it.url) }.filterValues { l -> l.map { it.kind }.distinct().size > 1 }.keys.forEach { add("$it was given two kinds") }
            all.filter { it.written < today.minusMonths(FRESH_MONTHS) }.forEach { add("${it.url} is older than $FRESH_MONTHS months") }
            all.filter { it.written > today }.forEach { add("${it.url} is dated ahead of today") }
            if (payers.isEmpty()) add("payers needs a page where something like it is sold today")
            payers.filter { it.kind != SourceKind.SHOP }.forEach { add("${it.url} is no shop page; a payer's proof is a page with a price") }
            payers.filter { DREAM.hits(it.quote) || DREAM.hits(it.text) || DREAM.hits(it.url.replace('-', ' ').replace('/', ' ')) }
                .forEach { add("${it.url} sells the dream of income, that shows no buyer for this") }
        }

    /** Enough independent askers are left. */
    fun standing(askers: List<Proof>): Boolean =
        askers.size >= ASKERS && askers.map { it.kind }.distinct().size >= TWO && askers.map { Pages.host(it.url) }.distinct().size >= TWO

    /** The same thing under another name: most of the words are shared. */
    fun alike(
        a: String,
        b: String,
    ): Boolean {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        val shared = x.count { w -> y.any { it == w || it.length >= STEM && w.length >= STEM && it.take(STEM) == w.take(STEM) } }
        return shared.toDouble() / minOf(x.size, y.size) >= ALIKE && shared >= minOf(TWO, minOf(x.size, y.size))
    }

    private fun words(t: String) = SuggestionRules.fold(t).split(Regex("[^a-z0-9]+")).filter { it.length > TWO && it !in SMALL }.toSet()

    private const val STEM = 5
    private val SMALL = setOf("icin", "ile", "bir", "the", "for", "and", "with", "satmak", "yapmak", "kanali", "hazir")
}
