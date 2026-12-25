package dev.clavent.tools.otp

import dev.clavent.policy.Hardline
import kotlin.math.abs

/** Turkish-insensitive lower case, one character for one character (positions stay aligned). */
private fun fold1(s: String): String =
    s.map {
        when (it) {
            'ı', 'İ', 'I' -> 'i'
            'ş', 'Ş' -> 's'
            'ğ', 'Ğ' -> 'g'
            'ü', 'Ü' -> 'u'
            'ö', 'Ö' -> 'o'
            'ç', 'Ç' -> 'c'
            else -> it.lowercaseChar()
        }
    }.joinToString("")

/** Finds a one-time code in an SMS or notification text (Mika-like auto fill). The code itself is never logged. */
object OtpExtractor {
    private val WORDS = Regex("kod|code|sifre|parola|dogrulama|verification|verify|otp|onay|password|passcode")
    private val CANDIDATE = Regex("""(?:G-)?\d{4,8}""")

    /** The code nearest a code word, or null when the text has no code word or no clean 4-8 digit group. */
    fun code(text: String): String? {
        val folded = fold1(text)
        val words = WORDS.findAll(folded).map { it.range.first }.toList()
        if (words.isEmpty()) return null
        return CANDIDATE.findAll(text)
            .filter { clean(text, it.range) }
            .minByOrNull { m -> words.minOf { abs(it - m.range.first) } }
            ?.value
    }

    /** Not part of a longer number: no digit, or a digit after one space / dot / comma / dash, on either side. */
    private fun clean(
        t: String,
        r: IntRange,
    ): Boolean {
        fun digitAt(i: Int) = i in t.indices && t[i].isDigit()

        fun joinerAt(i: Int) = i in t.indices && t[i] in " .,-/"
        val before = r.first - 1
        val after = r.last + 1
        if (digitAt(before) || digitAt(after)) return false
        if (joinerAt(before) && digitAt(before - 1)) return false
        if (joinerAt(after) && digitAt(after + 1)) return false
        // An amount: "345 TL", "120₺".
        val tail = t.substring(minOf(after, t.length)).trimStart().lowercase()
        return !(tail.startsWith("tl") || tail.startsWith("₺") || tail.startsWith("usd") || tail.startsWith("try"))
    }
}

object OtpField {
    private val HINT = Regex("kod|code|otp|dogrulama|verif|sms")
    private val NOT = Regex("ara|search|telefon|phone|e-?posta|email|kullanici|user")

    fun looksLike(
        hint: String?,
        viewId: String?,
        maxLength: Int,
        numeric: Boolean,
    ): Boolean {
        val text = fold1(listOfNotNull(hint, viewId?.substringAfter(":id/")).joinToString(" "))
        if (NOT.containsMatchIn(text) && !HINT.containsMatchIn(text)) return false
        if (HINT.containsMatchIn(text)) return true
        return numeric && maxLength in 1..8
    }

    /** What goes into [boxes] fields: the whole code into one, or one digit per box when the code is split. */
    fun split(
        code: String,
        boxes: Int,
    ): List<String>? {
        if (boxes <= 1) return listOf(code)
        val digits = code.filter(Char::isDigit)
        return if (digits.length == boxes) digits.map(Char::toString) else null
    }
}

object OtpPolicy {
    /** Never into banking, payment or crypto apps (user's condition, Hardline), never into Clavent itself. */
    fun mayFill(
        packageName: String?,
        label: String?,
    ): Boolean {
        // Fail-closed: without the injected own applicationId we cannot tell this app apart.
        val own = Hardline.ownPackage?.takeIf { it.isNotBlank() } ?: return false
        return packageName != null && !packageName.startsWith(own) &&
            !packageName.startsWith(Hardline.LEGACY_OWN_PACKAGE) && !Hardline.isFinancialApp(packageName, label)
    }
}
