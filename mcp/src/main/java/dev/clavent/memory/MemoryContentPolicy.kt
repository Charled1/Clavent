package dev.clavent.memory

import java.util.regex.Pattern

/**
 * Explicit memories are short facts/preferences, never a credential store. Detection is deliberately conservative: a
 * matching value rejects the whole memory instead of saving a partially redacted fact that could change its meaning.
 */
object MemoryContentPolicy {
    private const val CODE_REACH = 200
    private const val UNIT_ROOM = 12

    enum class SecretKind { PASSWORD, VERIFICATION_CODE, CARD_NUMBER, API_TOKEN }

    data class Match(val kind: SecretKind, val range: IntRange)

    private val PASSWORD_ASSIGNMENT =
        unicodeRegex(
            """(?:^|[^A-Za-z0-9_])(?:password|passwd|passcode|passphrase|pwd|parola|şifre|sifre|pin)\b""" +
                """\s*(?::|=|\bis\b|\bolan\b)\s*([^\r\n,;]+)""",
        )
    private val PASSWORD_POSSESSIVE =
        unicodeRegex("""(?:^|[^A-Za-z0-9_])(?:parolam|şifrem|sifrem|pinim)(?:\s*[:=]\s*|\s+)([^\r\n,;]+)""")
    private val PASSWORD_BARE_NUMBER =
        unicodeRegex("""(?:^|[^A-Za-z0-9_])(?:password|passwd|pwd|parola|şifre|sifre|pin)\b\s+(\d{3,12})(?!\d)""")
    private val VERIFICATION_CONTEXT =
        unicodeRegex(
            """\b(?:verification|verify|one[\s-]?time|security|auth(?:entication)?|""" +
                """doğrulama|dogrulama|güvenlik|tek\s+kullanımlık)\b""",
        )
    private val OTP_CONTEXT = unicodeRegex("""\b(?:otp|2fa|mfa)\b""")
    private val DIGIT_CODE = Regex("""(?<!\d)\d{4,10}(?!\d)""")

    /** What stands right behind a measured number or an amount; a code has none of it. */
    private val UNIT_AFTER =
        unicodeRegex("""^\s?(?:ms|sn|saniye|seconds?|dk|dakika|minutes?|kb|mb|gb|km|px|dp|kcal|kg|gr|ml|tl|try|usdt?|eur|₺|\$|€|%)(?![\p{L}\d])""")
    private val JOINED_BEFORE = Regex("""\d[./,]""")
    private val JOINED_AFTER = Regex("""^[./,]\d""")
    private val AMOUNT_BEFORE = Regex("""[₺$€]\s?$""")
    private val CODE_LABEL = unicodeRegex("""\b(?:code|kod)\s*[:=#]?\s*(\d{4,10})(?!\d)""")
    private val CARD_CANDIDATE = Regex("""(?<!\d)(?:\d[ -]?){12,18}\d(?!\d)""")
    private val CARD_CONTEXT = unicodeRegex("""\b(?:card|kart|credit|debit|kredi|banka)\b""")
    private val API_TOKEN =
        unicodeRegex(
            """(?<![\w-])(?:sk-(?:proj-|svcacct-)?[A-Za-z0-9_-]{12,}|gh[pousr]_[A-Za-z0-9]{12,}|""" +
                """github_pat_[A-Za-z0-9_]{12,}|xox[baprs]-[A-Za-z0-9-]{10,}|""" +
                """AIza[0-9A-Za-z_-]{16,}|[sr]k_(?:live|test)_[A-Za-z0-9]{12,}|""" +
                """eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,})(?![\w-])""",
        )
    private val API_ASSIGNMENT =
        unicodeRegex(
            """\b(?:api[\s_-]*key|access[\s_-]*token|auth[\s_-]*token|refresh[\s_-]*token|""" +
                """secret[\s_-]*key|token|api[\s_-]*anahtarı?)\b\s*(?::|=|\bis\b|\bolan\b)\s*""" +
                """['"“”]?([A-Za-z0-9_./+~=-]{8,})['"“”]?""",
        )
    private val BEARER_TOKEN = unicodeRegex("""\bBearer\s+([A-Za-z0-9._~+/-]{8,}=*)""")

    // Android ICU rejects inline Unicode flags; Pattern.UNICODE_CASE is supported on our min API 29.
    private fun unicodeRegex(pattern: String): Regex = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE).toRegex()

    fun findSecret(text: String): Match? = findAll(text).firstOrNull()

    fun findAll(text: String): List<Match> {
        val out = ArrayList<Match>()

        fun add(
            kind: SecretKind,
            range: IntRange,
        ) {
            if (range.first >= 0 && range.last >= range.first) out += Match(kind, range)
        }

        listOf(PASSWORD_ASSIGNMENT, PASSWORD_POSSESSIVE, PASSWORD_BARE_NUMBER).forEach { pattern ->
            pattern.findAll(text).forEach { match -> add(SecretKind.PASSWORD, match.groups[1]!!.range) }
        }

        val verification = VERIFICATION_CONTEXT.findAll(text).toList() + OTP_CONTEXT.findAll(text).toList()
        if (verification.isNotEmpty()) {
            DIGIT_CODE.findAll(text).map { it.range }
                .filter { at -> verification.any { near(it.range, at) } && !isMeasured(text, at) }
                .forEach { add(SecretKind.VERIFICATION_CODE, it) }
        }
        CODE_LABEL.findAll(text).forEach { match -> add(SecretKind.VERIFICATION_CODE, match.groups[1]!!.range) }

        val hasCardContext = CARD_CONTEXT.containsMatchIn(text)
        CARD_CANDIDATE.findAll(text).forEach { match ->
            val digits = match.value.filter(Char::isDigit)
            if (luhn(digits) || (hasCardContext && digits.length in 12..19)) {
                add(SecretKind.CARD_NUMBER, match.range)
            }
        }

        API_TOKEN.findAll(text).forEach { add(SecretKind.API_TOKEN, it.range) }
        API_ASSIGNMENT.findAll(text).forEach { add(SecretKind.API_TOKEN, it.groups[1]!!.range) }
        BEARER_TOKEN.findAll(text).forEach { add(SecretKind.API_TOKEN, it.groups[1]!!.range) }
        return out
    }

    /**
     * Masks detected values for approval cards/audit text. This is not a way to make a secret safe to store: save paths
     * reject the original text whenever [findSecret] returns a match.
     */
    fun redact(text: String): String {
        val ranges =
            findAll(text).sortedWith(compareBy<Match> { it.range.first }.thenByDescending { it.range.last })
                .fold(mutableListOf<Match>()) { merged, match ->
                    val previous = merged.lastOrNull()
                    if (previous != null && match.range.first <= previous.range.last + 1) {
                        merged[merged.lastIndex] = previous.copy(range = previous.range.first..maxOf(previous.range.last, match.range.last))
                    } else {
                        merged += match
                    }
                    merged
                }
        if (ranges.isEmpty()) return text
        return buildString(text.length) {
            var cursor = 0
            ranges.forEach { match ->
                append(text, cursor, match.range.first)
                append("[redacted:").append(match.kind.name.lowercase()).append(']')
                cursor = match.range.last + 1
            }
            append(text, cursor, text.length)
        }
    }

    /** A code stands near the words that call it one; the same words a page away say nothing about a number. */
    private fun near(
        word: IntRange,
        number: IntRange,
    ): Boolean = number.first - word.last <= CODE_REACH && word.first - number.last <= CODE_REACH

    /** Part of a date or a decimal, or a number with a unit or a currency. A dash proves nothing: "G-123456" is a code. */
    private fun isMeasured(
        text: String,
        at: IntRange,
    ): Boolean {
        val before = text.substring((at.first - 2).coerceAtLeast(0), at.first)
        val after = text.substring(at.last + 1, minOf(text.length, at.last + 1 + UNIT_ROOM))
        val inNumber = JOINED_BEFORE.matches(before) || JOINED_AFTER.containsMatchIn(after)
        return inNumber || AMOUNT_BEFORE.containsMatchIn(before) || UNIT_AFTER.containsMatchIn(after)
    }

    private fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        var sum = 0
        val parity = digits.length % 2
        digits.forEachIndexed { index, char ->
            var value = char - '0'
            if (index % 2 == parity) {
                value *= 2
                if (value > 9) value -= 9
            }
            sum += value
        }
        return sum % 10 == 0
    }
}
