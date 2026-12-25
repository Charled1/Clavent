package dev.clavent.mcp

import java.security.MessageDigest

/** Who presented a phone-mcp bearer token: chats (and Claude Code) or an unattended dsh task process. */
object McpAuth {
    enum class Caller { CHAT, TASK }

    /** Constant-time comparison so a token cannot be recovered byte by byte (S-3); an empty token never matches. */
    fun caller(
        presented: String?,
        token: String,
        taskToken: String,
    ): Caller? {
        val p = presented?.toByteArray() ?: return null

        fun matches(t: String) = t.isNotEmpty() && MessageDigest.isEqual("Bearer $t".toByteArray(), p)
        val chat = matches(token)
        val task = matches(taskToken)
        return when {
            chat -> Caller.CHAT
            task -> Caller.TASK
            else -> null
        }
    }
}
