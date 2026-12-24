package dev.clavent.policy

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Nonces for notification actions (D.14, research P0.2 "approval expiry/nonce"). Every posted action carries one; the
 * receiver acts only when it still matches. In memory only: after a process restart no old notification can act.
 * Approvals [consume] (single use); the working notification [check]s, since it is re-issued on every post.
 * Nonces are never logged.
 */
class ActionNonce {
    private val random = SecureRandom()
    private val live = HashMap<String, String>()

    /** A new nonce for [key]; the previous one for that key stops working. */
    @Synchronized
    fun issue(key: String): String {
        val bytes = ByteArray(16).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).also { live[key] = it }
    }

    /** True once when [nonce] is [key]'s live nonce; the nonce is gone afterwards. */
    @Synchronized
    fun consume(
        key: String,
        nonce: String?,
    ): Boolean = matches(key, nonce).also { if (it) live.remove(key) }

    /** True while [nonce] is [key]'s live nonce; it stays live. */
    @Synchronized
    fun check(
        key: String,
        nonce: String?,
    ): Boolean = matches(key, nonce)

    @Synchronized
    fun revoke(key: String) {
        live.remove(key)
    }

    private fun matches(
        key: String,
        nonce: String?,
    ): Boolean {
        val want = live[key] ?: return false
        if (nonce == null) return false
        return MessageDigest.isEqual(want.toByteArray(), nonce.toByteArray())
    }

    companion object {
        val shared = ActionNonce()
    }
}
