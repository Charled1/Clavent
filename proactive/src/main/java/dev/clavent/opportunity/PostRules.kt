package dev.clavent.opportunity

import dev.clavent.assistant.SuggestionRules

/** What a text for others must keep to before the user sees it. The user shares it, so a miss here would be theirs to answer for. */
object PostRules {
    private const val LEAST = 20
    private const val SHORT = 500
    private const val LONG = 1_200
    private const val TAGS = 2
    private const val SAME = 0.5
    private const val WORD = 3

    private val LINK = Regex("(https?://|www\\.|\\bt\\.me/|\\b[a-z0-9-]+\\.(com|net|org|io|me|co|app|shop|tr)\\b)", RegexOption.IGNORE_CASE)
    private val PHONE = Regex("(\\+?\\d[\\s().-]?){10,}")
    private val IBAN = Regex("\\bTR\\s?\\d{2}(\\s?\\d){10,}", RegexOption.IGNORE_CASE)
    private val NAME = Regex("(^|\\s)@[\\p{L}0-9_.]+")
    private val TAG = Regex("(^|\\s)#[\\p{L}0-9_]+")
    private val PROMISE = Regex("(garanti|kesin kazan|risksiz|guarantee|risk-free|no risk)")

    fun most(way: Way): Int = if (way == Way.THREADS) SHORT else LONG

    /** What to change, in words the model can act on; empty when it may go to the user. */
    fun lacks(
        text: String,
        way: Way,
        earlier: List<String>,
    ): List<String> =
        buildList {
            val plain = SuggestionRules.fold(text)
            if (text.length !in LEAST..most(way)) add("$LEAST to ${most(way)} characters")
            if (LINK.containsMatchIn(text)) add("no link; the user adds their own")
            if (PHONE.containsMatchIn(text) || IBAN.containsMatchIn(text)) add("no phone or account number")
            if (NAME.containsMatchIn(text)) add("no @name of anyone")
            if (TAG.findAll(text).count() > TAGS) add("at most $TAGS hashtags")
            if (PROMISE.containsMatchIn(plain) || IdeaRules.dreams(text)) add("no promise of income or of a sure result")
            if (earlier.any { same(it, text) }) add("too close to an earlier text; begin from another side")
        }

    private fun same(
        a: String,
        b: String,
    ): Boolean {
        val x = words(a)
        val y = words(b)
        return x.isNotEmpty() && y.isNotEmpty() && x.intersect(y).size.toDouble() / minOf(x.size, y.size) > SAME
    }

    private fun words(t: String) = SuggestionRules.fold(t).split(Regex("[^a-z0-9]+")).filter { it.length > WORD }.toSet()
}
