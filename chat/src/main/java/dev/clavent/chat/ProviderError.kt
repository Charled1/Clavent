package dev.clavent.chat

/** Why a provider call failed, as far as the raw error text says (UX bulgusu 1).
 *  The chat maps each kind to a localized sentence plus one action; [UNKNOWN]
 *  keeps the raw text under the generic error line. */
enum class ProviderErrorKind { RATE_LIMIT, AUTH, SERVER, TIMEOUT, EMPTY, NETWORK, UNKNOWN }

/**
 * Classifies a provider failure from its message/code/status text. Pure and
 * total: odd input is [ProviderErrorKind.UNKNOWN].
 */
object ProviderError {
    private val RATE_LIMIT_NEEDLES =
        listOf("too many requests", "rate_limit", "rate limit", "resource_exhausted", "too many concurrent")
    private val QUOTA_NEEDLES =
        listOf("usage limit", "quota", "credit balance is too low", "insufficient balance", "billing_hard_limit")

    /** The provider's own sentence, as it can also arrive as ordinary text; a question about it does not match. */
    private val LIMIT_SENTENCE =
        Regex(
            """^[^?\n]{0,60}\b(?:usage|weekly|monthly|daily|hourly) limit (?:has been |was )?(?:reached|exceeded)""" +
                """(?=\s*(?:$|[.,;:(–—-])|\s+(?:for|until|try|resets?)\b)""",
            RegexOption.IGNORE_CASE,
        )
    private val AUTH_NEEDLES =
        listOf(
            "invalid_api_key",
            "incorrect api key",
            "invalid api key",
            "invalid x-api-key",
            "api key not valid",
            "unauthorized",
            "unauthorised",
            "authentication failed",
            "auth failed",
        )
    private val EMPTY_NEEDLES =
        listOf("empty_response", "empty response", "response was empty", "empty reply", "no content", "no choices")
    private val TIMEOUT_NEEDLES =
        listOf("timeout", "timed out", "timedout", "deadline exceeded", "etimedout")
    private val SERVER_NEEDLES =
        listOf("internal server error", "bad gateway", "service unavailable", "server error", "upstream", "high demand", "overloaded", "over capacity", "at capacity")
    private val NETWORK_NEEDLES =
        listOf(
            "network",
            "connection",
            "dns",
            "enotfound",
            "econnrefused",
            "econnreset",
            "getaddrinfo",
            "failed to fetch",
            "fetch failed",
            "unreachable",
            "socket",
            "offline",
        )

    private fun code(
        text: String,
        vararg codes: String,
    ): Boolean = codes.any { Regex("\\b$it\\b").containsMatchIn(text) }

    private fun has(
        text: String,
        needles: List<String>,
    ): Boolean = needles.any { it in text }

    /** [text] says that the plan of the model provider is used up. */
    fun saysLimitReached(text: String): Boolean = LIMIT_SENTENCE.containsMatchIn(text.trimStart())

    /** A [ProviderErrorKind.RATE_LIMIT] that says the plan is used up: waiting does not help, another model does. */
    fun usedUp(raw: String?): Boolean {
        val text = raw?.lowercase().orEmpty()
        return code(text, "402") || (has(text, QUOTA_NEEDLES) && "per minute" !in text)
    }

    fun classify(raw: String?): ProviderErrorKind {
        val text = raw?.lowercase().orEmpty()
        return when {
            text.isBlank() -> ProviderErrorKind.UNKNOWN
            usedUp(raw) || code(text, "429") || has(text, RATE_LIMIT_NEEDLES) -> ProviderErrorKind.RATE_LIMIT
            code(text, "401", "403") || has(text, AUTH_NEEDLES) -> ProviderErrorKind.AUTH
            has(text, EMPTY_NEEDLES) -> ProviderErrorKind.EMPTY
            code(text, "408") || has(text, TIMEOUT_NEEDLES) -> ProviderErrorKind.TIMEOUT
            Regex("\\b5\\d\\d\\b").containsMatchIn(text) || has(text, SERVER_NEEDLES) -> ProviderErrorKind.SERVER
            has(text, NETWORK_NEEDLES) -> ProviderErrorKind.NETWORK
            else -> ProviderErrorKind.UNKNOWN
        }
    }
}
