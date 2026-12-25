package dev.clavent.runtime

import java.net.URI

/**
 * Admission rules for a user-configured LOCAL ([dev.clavent.mcp.RemoteMcpKind.LOCAL]) MCP server:
 * canonical loopback hosts only, an explicit port, a path, no userinfo/query/fragment. Plain http is
 * acceptable because the host is loopback — the traffic cannot leave this phone. Every non-loopback
 * host keeps the strict [McpUrls.validate] rule instead; a local URL never becomes a remote one.
 */
object LocalMcpUrls {
    private const val MAX_TCP_PORT = 65535

    private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")

    /** The only hosts a local (Termux) MCP server may use: canonical loopback spellings, never DNS. */
    fun isLoopbackHost(host: String): Boolean {
        return host.lowercase().removePrefix("[").removeSuffix("]") in LOOPBACK_HOSTS
    }

    /** Null = acceptable as a loopback MCP URL; otherwise the reason. */
    fun validateLocal(url: String): String? {
        val u = runCatching { URI(url) }.getOrNull()
        val host = u?.host
        return when {
            u == null -> "invalid local MCP URL: cannot parse"
            u.scheme?.lowercase() !in listOf("http", "https") -> "invalid local MCP URL: scheme must be http or https"
            host == null -> "invalid local MCP URL: no host"
            u.userInfo != null -> "invalid local MCP URL: userinfo is not allowed"
            u.rawQuery != null -> "invalid local MCP URL: query parameters are not allowed"
            u.rawFragment != null -> "invalid local MCP URL: fragments are not allowed"
            !isLoopbackHost(host) -> "invalid local MCP URL: host must be 127.0.0.1, localhost or ::1"
            u.port !in 1..MAX_TCP_PORT -> "invalid local MCP URL: an explicit port (1-$MAX_TCP_PORT) is required"
            u.rawPath.isNullOrBlank() -> "invalid local MCP URL: a path is required"
            else -> null
        }
    }

    /** The loopback URL for a user-entered local port and path, or null when either is unusable. */
    fun localUrl(
        port: Int,
        path: String,
    ): String? {
        val clean = path.trim()
        return when {
            port !in 1..MAX_TCP_PORT -> null
            clean.isEmpty() || clean.any { it.isWhitespace() || it == '?' || it == '#' || it == '\\' } -> null
            else -> "http://127.0.0.1:$port/${clean.trimStart('/')}"
        }
    }
}
