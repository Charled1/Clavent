/*
 * Portions derived from Mika (Apache-2.0), modified by the Clavent authors.
 * See third_party/mika/LICENSE and third_party/mika/NOTICE.
 */

package dev.clavent.selfadb

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** HKDF-SHA256 (RFC 5869); a null/empty salt means 32 zero bytes, as the RFC prescribes. */
object HkdfSha256 {
    private const val HASH_SIZE = 32
    private const val MAX_BLOCKS = 255
    private const val HMAC_ALGORITHM = "HmacSHA256"

    fun derive(
        ikm: ByteArray,
        salt: ByteArray?,
        info: ByteArray,
        length: Int,
    ): ByteArray {
        require(length in 1..MAX_BLOCKS * HASH_SIZE) { "hkdf length out of range" }
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        val effectiveSalt = if (salt == null || salt.isEmpty()) ByteArray(HASH_SIZE) else salt
        mac.init(SecretKeySpec(effectiveSalt, HMAC_ALGORITHM))
        val strongKey = mac.doFinal(ikm)
        mac.init(SecretKeySpec(strongKey, HMAC_ALGORITHM))
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var position = 0
        var counter = 1
        while (position < length) {
            mac.update(previous)
            mac.update(info)
            mac.update(counter.toByte())
            previous = mac.doFinal()
            val count = minOf(previous.size, length - position)
            System.arraycopy(previous, 0, out, position, count)
            position += count
            counter++
        }
        return out
    }
}

/**
 * AES-128-GCM on the pairing channel: key = HKDF(shared, no salt, "adb pairing_auth aes-128-gcm key", 16);
 * the 12-byte nonce is the per-direction sequence number (little-endian in the first 8 bytes, rest zero).
 */
class PairingCipher(keyMaterial: ByteArray) {
    private val key = SecretKeySpec(HkdfSha256.derive(keyMaterial, null, INFO, KEY_SIZE), "AES")
    private var encryptSequence = 0L
    private var decryptSequence = 0L

    fun encrypt(plain: ByteArray): ByteArray = runCipher(Cipher.ENCRYPT_MODE, encryptSequence++, plain)

    /**
     * Throws AEADBadTagException on a wrong code or tampered data; the decrypt sequence only
     * advances after a successful authentication (see below).
     */
    fun decrypt(sealed: ByteArray): ByteArray {
        val plain = runCipher(Cipher.DECRYPT_MODE, decryptSequence, sealed)
        decryptSequence++
        return plain
    }

    private fun runCipher(
        mode: Int,
        sequence: Long,
        data: ByteArray,
    ): ByteArray {
        val nonce = ByteArray(NONCE_SIZE)
        var remaining = sequence
        for (i in 0 until SEQUENCE_BYTES) {
            nonce[i] = (remaining and BYTE_MASK.toLong()).toByte()
            remaining = remaining ushr BYTE_SHIFT
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
        return cipher.doFinal(data)
    }

    companion object {
        private const val KEY_SIZE = 16
        private const val NONCE_SIZE = 12
        private const val SEQUENCE_BYTES = 8
        private const val TAG_BITS = 128
        private const val BYTE_MASK = 0xff
        private const val BYTE_SHIFT = 8
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)
    }
}

/** SPAKE2 exchange plus the derived channel cipher; names carry the trailing NUL adbd uses. */
class PairingAuth private constructor(
    role: Spake2.Role,
    password: ByteArray,
    seed: ByteArray?,
) {
    private val spake2 =
        if (role == Spake2.Role.ALICE) {
            Spake2(role, CLIENT_NAME, SERVER_NAME)
        } else {
            Spake2(role, SERVER_NAME, CLIENT_NAME)
        }
    val message: ByteArray =
        if (seed == null) spake2.generateMessage(password, SecureRandom()) else spake2.generateMessage(password, seed)
    private var cipher: PairingCipher? = null

    fun initCipher(theirMessage: ByteArray) {
        check(cipher == null) { "cipher already initialised" }
        cipher = PairingCipher(spake2.processMessage(theirMessage))
    }

    fun encrypt(data: ByteArray): ByteArray = checkNotNull(cipher) { "initCipher first" }.encrypt(data)

    fun decrypt(sealed: ByteArray): ByteArray = checkNotNull(cipher) { "initCipher first" }.decrypt(sealed)

    companion object {
        private const val CLIENT_NAME_TEXT = "adb pair client\u0000"
        private const val SERVER_NAME_TEXT = "adb pair server\u0000"

        val CLIENT_NAME: ByteArray = CLIENT_NAME_TEXT.toByteArray(Charsets.US_ASCII)
        val SERVER_NAME: ByteArray = SERVER_NAME_TEXT.toByteArray(Charsets.US_ASCII)

        fun client(password: ByteArray): PairingAuth = PairingAuth(Spake2.Role.ALICE, password, null)

        fun server(password: ByteArray): PairingAuth = PairingAuth(Spake2.Role.BOB, password, null)

        internal fun client(
            password: ByteArray,
            seed: ByteArray,
        ): PairingAuth = PairingAuth(Spake2.Role.ALICE, password, seed)

        internal fun server(
            password: ByteArray,
            seed: ByteArray,
        ): PairingAuth = PairingAuth(Spake2.Role.BOB, password, seed)
    }
}
