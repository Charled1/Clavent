package dev.clavent.runtime

import java.net.InetAddress

/**
 * The /mcp-ekle dialog runs whatever URL it is given inside proot; validate it first (PLAN §14 Y11, G0/S5):
 * only http(s), no userinfo, and the host must not be — or resolve to — a non-public address
 * (loopback, link-local including cloud metadata, site-local/private, unspecified, multicast).
 *
 * Exception for user-typed LAN servers: with [validate]'s `allowLiteralPrivate`, a private address
 * (RFC1918 IPv4, IPv6 unique-local fc00::/7) is accepted only when the user typed it as a literal IP
 * in the URL. Hostnames are still resolved and refused when any answer is private/loopback/link-local,
 * which keeps the DNS-rebinding protection the hardening is for. Loopback (incl. `localhost`, ::1),
 * link-local (incl. 169.254.169.254, fe80::/10), unspecified and multicast literals stay refused even
 * with the flag. Callers pass the flag only for URLs the user configured themselves (the remote MCP
 * store and the /mcp-ekle dialog); every other caller keeps the default strict behaviour.
 *
 * Numeric spellings are parsed as literals without DNS (decimal / hex / octal single-int and
 * short dotted IPv4 forms, expanded and IPv4-mapped IPv6), so `2130706433`, `0x7f000001` or
 * `[::ffff:127.0.0.1]` cannot slip past string prefix checks. Hostnames are resolved through the
 * injectable [HostResolver] and rejected when any answer is non-public; an unresolvable hostname
 * is not rejected for that alone (an offline device must still store public server URLs, and the
 * RemoteMcpStore decode path must not drop servers on a transient DNS failure).
 *
 * Residual risk, documented: this is an admission-time check. The engine fetches the URL again
 * later and re-resolves, so a DNS-rebinding attacker who answers public now and loopback at fetch
 * time is not stopped here; closing that needs connection-time pinning in the fetch layer. The one
 * re-check this code controls is admission/connect-time validation in RemoteMcpStore, which applies
 * this same function (flag on, hostnames re-resolved) whenever a store is (re)loaded for a connect.
 */
object McpUrls {
    /** Resolves a hostname to its addresses; production uses [SYSTEM_RESOLVER], tests inject fakes. */
    fun interface HostResolver {
        fun resolve(host: String): List<InetAddress>
    }

    val SYSTEM_RESOLVER: HostResolver = HostResolver { host -> InetAddress.getAllByName(host).toList() }

    /**
     * null = the URL is acceptable; otherwise the reason, shown as the command's output.
     * [allowLiteralPrivate] accepts a site-local/unique-local address only when it is spelled as a
     * literal IP in [url]; hostname resolution results are checked strictly either way.
     */
    fun validate(
        url: String,
        resolver: HostResolver = SYSTEM_RESOLVER,
        allowLiteralPrivate: Boolean = false,
    ): String? {
        val u = runCatching { java.net.URI(url) }.getOrNull()
        return rejection(u, resolver, allowLiteralPrivate)
    }

    private fun rejection(
        u: java.net.URI?,
        resolver: HostResolver,
        allowLiteralPrivate: Boolean,
    ): String? {
        val scheme = u?.scheme?.lowercase()
        val host = u?.host?.lowercase()?.removePrefix("[")?.removeSuffix("]")
        return when {
            u == null -> "invalid MCP URL: cannot parse"
            scheme !in listOf("http", "https") ->
                "invalid MCP URL: scheme must be http or https (got ${u.scheme ?: "none"})"
            host == null -> "invalid MCP URL: no host"
            u.userInfo != null -> "invalid MCP URL: userinfo is not allowed"
            host == "localhost" -> "invalid MCP URL: loopback addresses are not allowed"
            else -> literalOrResolvedReason(host, resolver, allowLiteralPrivate)
        }
    }

    private fun literalOrResolvedReason(
        host: String,
        resolver: HostResolver,
        allowLiteralPrivate: Boolean,
    ): String? {
        // Literal hosts (dotted, single-int decimal/hex/octal IPv4, any IPv6 spelling) never hit DNS.
        val literal = literalAddress(host)
        return when {
            literal != null -> forbiddenReason(literal, allowLiteralPrivate)?.let { "invalid MCP URL: $it" }
            looksNumeric(host) -> "invalid MCP URL: invalid numeric host"
            else ->
                runCatching { resolver.resolve(host) }.getOrDefault(emptyList())
                    .firstNotNullOfOrNull { address ->
                        forbiddenReason(address)?.let { reason ->
                            "invalid MCP URL: host resolves to a non-public address ($reason)"
                        }
                    }
        }
    }

    /**
     * Parses [host] as an IP literal when it spells one: IPv6 forms (containing ':') go through
     * [InetAddress.getByName] (expanded and IPv4-mapped forms included); numeric IPv4 forms are
     * parsed with inet_aton part rules (1–4 parts, decimal/octal/hex) and combined locally.
     * Returns null for hostnames.
     */
    private fun literalAddress(host: String): InetAddress? {
        if (':' in host) {
            return runCatching { InetAddress.getByName(host) }.getOrNull()
        }
        if (!looksNumeric(host)) return null
        val parts = host.split('.')
        if (parts.size !in 1..4) return null
        val values = parts.map { parseNumericPart(it) ?: return null }
        // inet_aton: with fewer than 4 parts the last part fills the remaining bytes.
        val bytes = ByteArray(4)
        for (i in 0 until parts.size - 1) {
            if (values[i] > 255) return null
            bytes[i] = values[i].toByte()
        }
        val lastBits = (4 - (parts.size - 1)) * 8
        val lastMax = if (lastBits >= 32) 0xFFFFFFFFL else (1L shl lastBits) - 1
        if (values.last() > lastMax) return null
        var rest = values.last()
        for (i in 3 downTo parts.size - 1) {
            bytes[i] = (rest and 0xFF).toByte()
            rest = rest shr 8
        }
        return InetAddress.getByAddress(bytes)
    }

    /** True for hosts made only of numeric-part characters starting with a digit (or 0x…). */
    private fun looksNumeric(host: String): Boolean =
        host.isNotEmpty() && host[0].isDigit() && host.all { it.isDigit() || it in 'a'..'f' || it == 'x' || it == '.' }

    private fun parseNumericPart(part: String): Long? {
        if (part.isEmpty()) return null
        val (radix, digits) =
            when {
                part.startsWith("0x", ignoreCase = true) -> 16 to part.substring(2)
                part.length > 1 && part[0] == '0' -> 8 to part.substring(1)
                else -> 10 to part
            }
        if (digits.isEmpty()) return 0L // "0", "0x0" tails and a lone octal zero
        if (digits.any { it.digitToIntOrNull(radix) == null }) return null
        return digits.toLongOrNull(radix)
    }

    private fun forbiddenReason(
        address: InetAddress,
        allowLiteralPrivate: Boolean = false,
    ): String? =
        when {
            address.isAnyLocalAddress -> "unspecified addresses are not allowed"
            address.isLoopbackAddress -> "loopback addresses are not allowed"
            address.isLinkLocalAddress -> "link-local addresses are not allowed"
            address.isMulticastAddress -> "multicast addresses are not allowed"
            // Only the literal-host path passes allowLiteralPrivate; resolved hostnames never do.
            (address.isSiteLocalAddress || isUniqueLocal(address)) && !allowLiteralPrivate ->
                "site-local (private) addresses are not allowed"
            else -> null
        }

    /** IPv6 unique-local fc00::/7 — not covered by every platform's isSiteLocalAddress. */
    private fun isUniqueLocal(address: InetAddress): Boolean {
        val bytes = address.address
        return bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
    }
}
