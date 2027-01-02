package dev.clavent.pc

import java.net.URI
import java.net.URLDecoder
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val KEY_BYTES = 32
private const val NONCE_BYTES = 12
private const val TAG_BYTES = 16
private const val BYTE = 0xff
private const val HEX = 16
private const val MAX_PORT = 65_535
private const val MAX_ADDRESSES = 4
private const val PRIVATE_B_FIRST = 16
private const val PRIVATE_B_LAST = 31
private const val TAILSCALE_FIRST = 64
private const val TAILSCALE_LAST = 127

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and BYTE) }

internal fun String.unhex(): ByteArray? = takeIf { length % 2 == 0 && all { c -> c in "0123456789abcdef" } }?.chunked(2)?.map { it.toInt(HEX).toByte() }?.toByteArray()

/** What the square on the computer says: a secret that is good once, and where the computer listens. */
data class PcLink(
    val secret: String,
    val at: List<String>,
    val port: Int,
    val name: String,
) {
    /** The secret stays out of every log. */
    override fun toString() = "PcLink($name)"

    companion object {
        /** Null for anything that is not our own link to a computer at home or on Tailscale. */
        fun parse(data: String?): PcLink? {
            val uri = data?.trim()?.let { runCatching { URI(it) }.getOrNull() } ?: return null
            if (!"clavent".equals(uri.scheme, ignoreCase = true) || !"pc".equals(uri.host, ignoreCase = true)) return null
            val said = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("") }
            val secret = said["k"].orEmpty().takeIf { it.unhex()?.size == KEY_BYTES }
            val port = said["p"]?.toIntOrNull()?.takeIf { it in 1..MAX_PORT }
            val at = said["a"].orEmpty().split(',').filter(::near).take(MAX_ADDRESSES)
            return if (secret == null || port == null || at.isEmpty()) null else PcLink(secret, at, port, said["n"].orEmpty().take(MAX_NAME))
        }

        private const val MAX_NAME = 40

        /** Only an address nobody reaches from the open internet. */
        private fun near(a: String): Boolean {
            val p = a.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..BYTE } ?: return false }
            return p.size == 4 &&
                when (p[0]) {
                    10 -> true
                    192 -> p[1] == 168
                    172 -> p[1] in PRIVATE_B_FIRST..PRIVATE_B_LAST
                    100 -> p[1] in TAILSCALE_FIRST..TAILSCALE_LAST
                    else -> false
                }
        }
    }
}

/** The seal of the line to the computer; the other side of it is `pc/guests/phone.blood`. Both tests hold the same numbers. */
internal object PcSeal {
    private const val MARK = "CLV1"

    fun key(
        secret: String,
        id: String,
    ): String {
        val first = hmac("clavent-link-1".toByteArray(), requireNotNull(secret.unhex()))
        return hmac(first, id.toByteArray() + 1).hex()
    }

    fun up(id: String) = "clavent-1|up|$id"

    fun down(
        id: String,
        nonce: ByteArray,
    ) = "clavent-1|down|$id|${nonce.hex()}"

    /** The sealed words, the nonce before them. */
    fun seal(
        key: String,
        nonce: ByteArray,
        about: String,
        words: String,
    ): ByteArray = nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, about).doFinal(words.toByteArray())

    /** Null when it was not sealed with this key for this purpose. */
    fun unseal(
        key: String,
        about: String,
        body: ByteArray,
    ): String? {
        if (body.size < NONCE_BYTES + TAG_BYTES) return null
        return try {
            val nonce = body.copyOf(NONCE_BYTES)
            String(cipher(Cipher.DECRYPT_MODE, key, nonce, about).doFinal(body, NONCE_BYTES, body.size - NONCE_BYTES))
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /** What goes over the wire, its length before it. */
    fun frame(
        id: String,
        body: ByteArray,
    ): ByteArray {
        val rest = MARK.toByteArray() + id.length.toByte() + id.toByteArray() + body
        return java.nio.ByteBuffer.allocate(Int.SIZE_BYTES + rest.size).putInt(rest.size).put(rest).array()
    }

    /** The sealed part of a frame that came without its length; null when it is not for [id]. */
    fun body(
        id: String,
        raw: ByteArray,
    ): ByteArray? {
        val head = MARK.toByteArray() + id.length.toByte() + id.toByteArray()
        return raw.takeIf { it.size > head.size && it.copyOf(head.size).contentEquals(head) }?.copyOfRange(head.size, raw.size)
    }

    private fun cipher(
        mode: Int,
        key: String,
        nonce: ByteArray,
        about: String,
    ) = Cipher.getInstance("ChaCha20-Poly1305").apply {
        init(mode, SecretKeySpec(requireNotNull(key.unhex()), "ChaCha20"), IvParameterSpec(nonce))
        updateAAD(about.toByteArray())
    }

    private fun hmac(
        key: ByteArray,
        data: ByteArray,
    ) = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(data)
    }
}
