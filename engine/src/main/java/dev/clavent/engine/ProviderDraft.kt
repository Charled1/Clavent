package dev.clavent.engine

import java.net.URI

/** Fills the add-provider page from the address, so the user types the URL and key and picks models. */
object ProviderDraft {
    private val ENDPOINTS = listOf("chat/completions", "responses", "messages", "models")
    private val TURKISH = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u')

    /** Trimmed, without a trailing slash or a pasted endpoint path (".../v1/chat/completions" → ".../v1"). */
    fun cleanUrl(url: String): String {
        var out = url.trim().trimEnd('/')
        ENDPOINTS.firstOrNull { out.endsWith("/$it") }?.let { out = out.removeSuffix("/$it") }
        return out
    }

    /** "https://api.deepinfra.com/v1" → "Deepinfra"; an IP address stays as it is; not a URL → null. */
    fun suggestName(url: String): String? {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        if (host.all { it.isDigit() || it == '.' }) return host
        val labels = host.split('.').filter { it.isNotBlank() && it != "www" && it != "api" }
        val main = (if (labels.size > 1) labels.dropLast(1).last() else labels.firstOrNull()) ?: return null
        return main.replaceFirstChar { it.titlecase() }
    }

    /** A valid [ProviderSpec.ID] from the name, numbered when [taken] already has it. */
    fun suggestId(
        name: String,
        taken: Set<String>,
    ): String {
        val slug =
            name.lowercase().map { TURKISH[it] ?: it }.joinToString("")
                .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trimEnd('-')
                .ifBlank { "provider" }
        if (slug !in taken) return slug
        return generateSequence(2) { it + 1 }.map { "$slug-$it" }.first { it !in taken }
    }

    fun suggestApi(url: String): String =
        if (runCatching { URI(url.trim()).host }.getOrNull()?.contains("anthropic") == true) ProviderSpec.API_ANTHROPIC else ProviderSpec.API_CHAT

    /**
     * Whether the endpoint at [url] is expected to need an API key (G1/D4): local and LAN
     * endpoints (loopback, RFC1918, mDNS `.local`) usually run keyless; anything public or
     * unparseable is treated as requiring one. The user can override in Advanced.
     */
    fun suggestRequiresKey(url: String): Boolean {
        val host =
            runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.trim('[', ']')?.takeIf { it.isNotBlank() }
                ?: return true
        if (host == "localhost" || host == "::1" || host.endsWith(".local")) return false
        val octets = host.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() != null }) {
            val a = octets[0].toInt()
            val b = octets[1].toInt()
            val local = a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
            return !local
        }
        return true
    }
}
