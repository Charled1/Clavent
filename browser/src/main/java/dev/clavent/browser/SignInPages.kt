package dev.clavent.browser

import java.net.URI
import java.util.Locale

/** Sign-in pages of accounts that refuse an app's own browser (ADR-0127), judged on the host. */
object SignInPages {
    private val HOSTS =
        listOf(
            "accounts.google.com",
            "myaccount.google.com",
            "accounts.youtube.com",
            "login.live.com",
            "login.microsoftonline.com",
            "appleid.apple.com",
            "account.apple.com",
            "idmsa.apple.com",
        )

    fun has(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        return HOSTS.any { host == it || host.endsWith(".$it") }
    }
}
