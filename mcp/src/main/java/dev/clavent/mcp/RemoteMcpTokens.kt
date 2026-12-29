package dev.clavent.mcp

import dev.clavent.github.GithubTokens
import dev.clavent.settings.ProviderSecrets

/**
 * Engine env name for a remote MCP server's key. [a-z0-9] stays (upper-cased); every other UTF-8 byte becomes
 * "_" + two hex digits + "_", so distinct ids never share a name ("a-b" → A_2D_B, "a_b" → A_5F_B,
 * "ş" → _C5__9F_). Encoding bytes, not chars, keeps non-ASCII and astral ids lossless (G0/S4):
 * truncating a char code to one byte made "ş" (U+015F) collide with a literal "_".
 */
fun mcpTokenEnvName(id: String): String {
    val out = StringBuilder("DSH_MCP_")
    for (byte in id.lowercase().encodeToByteArray()) {
        val value = byte.toInt() and 0xFF
        val c = value.toChar()
        if (c in 'a'..'z' || c in '0'..'9') {
            out.append(c.uppercaseChar())
        } else {
            out.append("_%02X_".format(value))
        }
    }
    return out.append("_AUTHORIZATION").toString()
}

/** Optional keys for remote MCP servers (İş 5): kept in SecretStore, handed to the engine only through its env. */
class RemoteMcpTokens(private val secrets: ProviderSecrets) {
    fun has(id: String): Boolean = !secrets.get(keyName(id)).isNullOrBlank()

    /** null or blank removes the key. */
    fun put(
        id: String,
        token: String?,
    ) = secrets.put(keyName(id), token?.trim()?.takeIf(String::isNotEmpty))

    /** Enabled servers that have a key: id → key. */
    fun forServers(servers: List<RemoteMcpServer>): Map<String, String> =
        servers.filter { it.enabled }.mapNotNull { s -> of(s)?.let { s.id to it } }.toMap()

    /** What goes to [server]: the sign-in its record names (ADR-0129), else its own key. */
    fun of(server: RemoteMcpServer): String? = if (server.auth == null) get(server.id) else GithubTokens(secrets).get()?.access?.takeIf { VaultRef.fits(server.auth, server.url) }

    /** One server's saved key, enabled or not (the settings status check probes before any switch flips). */
    fun get(id: String): String? = secrets.get(keyName(id))?.trim()?.takeIf(String::isNotEmpty)

    companion object {
        fun keyName(id: String) = "mcp_token_$id"
    }
}
