package dev.clavent.browser

import java.net.URI
import java.util.Locale

data class PageSignal(
    val url: String,
    val title: String = "",
    val text: String = "",
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
)

enum class NavigationVerdict { ALLOW, BLOCK, THROTTLE, TAKEOVER }

/** Navigation allowlist, per-host pacing and block-page takeover classification for the embedded browser. */
class BrowserNavigationPolicy(
    private val now: () -> Long = System::currentTimeMillis,
    val minIntervalMs: Long = 750L,
) {
    private val lastAllowed = HashMap<String, Long>()

    @Synchronized
    fun decide(signal: PageSignal): NavigationVerdict {
        val canonical = canonicalHttpUrl(signal.url) ?: return NavigationVerdict.BLOCK
        if (isBlockPage(signal.title, signal.text, signal.httpStatus)) return NavigationVerdict.TAKEOVER
        val host = hostOf(canonical) ?: return NavigationVerdict.BLOCK
        val last = lastAllowed[host]
        if (last != null && now() - last < minIntervalMs.coerceAtLeast(0)) return NavigationVerdict.THROTTLE
        return NavigationVerdict.ALLOW
    }

    @Synchronized
    fun noteAllowed(signal: PageSignal) {
        if (decide(signal) != NavigationVerdict.ALLOW) return
        canonicalHttpUrl(signal.url)?.let { hostOf(it) }?.let { lastAllowed[it] = now() }
    }

    companion object {
        private val BLOCK_TEXT =
            listOf(
                "captcha",
                "cloudflare",
                "attention required",
                "access denied",
                "erişim reddedildi",
                "erisim reddedildi",
                "verify you are human",
                "verify that you are human",
                "insan doğrulaması",
                "insan dogrulamasi",
                "insan olduğunuzu",
                "insan oldugunuzu",
                "robot olmadığınızı",
                "robot olmadiginizi",
                "just a moment",
            )

        fun canonicalHttpUrl(raw: String): String? =
            runCatching {
                val value = raw.trim()
                if (value.startsWith("//")) return null
                val uri = URI(value)
                val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
                if (scheme !in setOf("http", "https")) return null
                if (uri.userInfo != null || uri.host.isNullOrBlank()) return null
                val host = uri.host.lowercase(Locale.ROOT)
                val hostPart =
                    if (host.startsWith('[') && host.endsWith(']')) {
                        host
                    } else if (host.contains(':')) {
                        "[$host]"
                    } else {
                        host
                    }
                val defaultPort = if (scheme == "https") 443 else 80
                val port = if (uri.port == -1 || uri.port == defaultPort) "" else ":${uri.port}"
                val path = uri.rawPath.orEmpty()
                val query = uri.rawQuery?.let { "?$it" }.orEmpty()
                "$scheme://$hostPart$port$path$query"
            }.getOrNull()

        fun isBlockPage(
            title: String,
            text: String,
            httpStatus: Int?,
        ): Boolean {
            if (httpStatus == 403 || httpStatus == 429) return true
            val haystack = "$title\n$text".lowercase(Locale.ROOT).replace("\u0307", "")
            return BLOCK_TEXT.any(haystack::contains)
        }

        private fun hostOf(url: String): String? = runCatching { URI(url).host?.lowercase(Locale.ROOT) }.getOrNull()
    }
}
