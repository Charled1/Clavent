package dev.clavent.mcp

import java.net.URI

/**
 * What a server's record says in place of a key (ADR-0129): the name of a sign-in, never its token. A name counts only
 * at the address it belongs to, so a record whose address was changed gets nothing.
 */
object VaultRef {
    const val GITHUB = "vault:github"

    /** GitHub's own MCP server. */
    const val GITHUB_MCP = "https://api.githubcopilot.com/mcp/"

    fun fits(
        ref: String?,
        url: String,
    ): Boolean = ref == GITHUB && isGithub(url)

    fun isGithub(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val home = URI(GITHUB_MCP)
        return uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(home.host, ignoreCase = true) && uri.port in setOf(-1, 443) && uri.rawUserInfo == null
    }
}
