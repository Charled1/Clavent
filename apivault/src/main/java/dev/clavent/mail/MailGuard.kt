package dev.clavent.mail

import dev.clavent.siteapi.SiteRanking

/**
 * A mailbox opens other accounts: whoever reads a reset link or a sign-in code can take them over. Such a mail reaches
 * the model without its links and codes, so a text that tells the agent to fetch one gets nothing (ADR-0116).
 */
internal object MailGuard {
    const val CODE = "[code hidden]"
    const val LINK = "[link hidden]"

    /** Said over text without capitals and Turkish letters. */
    private val SIGN_IN =
        listOf(
            "(sifre|parola)\\S*\\s+(\\S+\\s+)?(sifirla|yenile|belirle|degistir|olustur)",
            "(dogrulama|onay|giris|guvenlik|aktivasyon) (kod|sifre|baglanti|link)",
            "tek kullanimlik|sihirli baglanti",
            "(hesab|e-?posta|kimlig)\\S* (adres\\S* )?(dogrula|onayla|etkinlestir)",
            "(reset|change|recover|set|forgot)\\S* (\\S+ )?password|password (reset|change)",
            "(verification|security|sign-?in|log-?in|login|access|confirmation|authentication|activation) (code|link|pin)",
            "one-?time (code|password|passcode|pin|link)|passcode|magic link|\\botp\\b",
            "(verify|confirm|activate) (your|this) (\\S+ )?(e-?mail|account|identity|address)",
            "2-?step|two-?(step|factor)|\\b2fa\\b|iki (adimli|asamali|faktorlu)",
            "\\b(kod|code|pin)\\w*\\W+(\\w+\\W+){0,4}\\d{4,8}\\b",
            "\\b\\d{4,8}\\W+(\\w+\\W+){0,6}(kod|code|pin)",
        ).joinToString("|").toRegex()
    private val LINKS = Regex("(https?://|www\\.)\\S+", RegexOption.IGNORE_CASE)

    /** Six or eight characters, maybe in two halves, or a bare number of four to eight digits; an amount has a decimal and stays. */
    private val CODES =
        Regex(
            "(?<![\\w,.:/-])(?=[A-Z0-9 -]{0,8}\\d)[A-Z0-9]{3,4}[- ]?[A-Z0-9]{3,4}(?![\\w:/-]|[.,]\\d)|(?<![\\w,.:/-])\\d{4,8}(?![\\w:/-]|[.,]\\d)",
        )

    fun signIn(text: String): Boolean = SIGN_IN.containsMatchIn(SiteRanking.fold(text.replace('İ', 'i')))

    fun hide(text: String): String = CODES.replace(LINKS.replace(text, LINK), CODE)
}
