/*
 * Portions derived from Mika (Apache-2.0), modified by the Clavent authors.
 * See third_party/mika/LICENSE and third_party/mika/NOTICE.
 */

package dev.clavent.selfadb

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The SPAKE2 variant adbd speaks for wireless pairing (edwards25519 + SHA-512): the private key is the
 * 64-byte seed mod L, shifted left by the cofactor; the password scalar is SHA-512(password) mod L with
 * its low bits lifted by multiples of L so it becomes a multiple of 8; the message is priv*B + scalar*M
 * (Alice) or priv*B + scalar*N (Bob); the shared key is SHA-512 over the length-prefixed transcript.
 * M and N are the nothing-up-my-sleeve points derived from [SEED_M]/[SEED_N]. Pinned by Spake2Test vectors.
 */
class Spake2(
    private val role: Role,
    private val myName: ByteArray,
    private val theirName: ByteArray,
) {
    enum class Role { ALICE, BOB }

    private var privateKey: BigInteger? = null
    private var passwordScalar: BigInteger? = null
    private var passwordHash: ByteArray? = null
    private var myMessage: ByteArray? = null
    private var finished = false

    fun generateMessage(
        password: ByteArray,
        random: SecureRandom = SecureRandom(),
    ): ByteArray {
        val seed = ByteArray(SEED_SIZE)
        random.nextBytes(seed)
        return generateMessage(password, seed)
    }

    /** Deterministic form for tests: [seed] is the 64 random bytes. */
    internal fun generateMessage(
        password: ByteArray,
        seed: ByteArray,
    ): ByteArray {
        check(myMessage == null) { "message already generated" }
        require(seed.size == SEED_SIZE) { "seed must be $SEED_SIZE bytes" }
        val private = Ed25519Point.fromLe(seed).mod(Ed25519Point.L).shiftLeft(COFACTOR_SHIFT)
        val hash = MessageDigest.getInstance(HASH_ALGORITHM).digest(password)
        val scalar = liftToCofactorMultiple(Ed25519Point.fromLe(hash).mod(Ed25519Point.L))
        val maskPoint = (if (role == Role.ALICE) POINT_M else POINT_N).times(scalar)
        val message = (Ed25519Point.BASE.times(private) + maskPoint).encode()
        privateKey = private
        passwordScalar = scalar
        passwordHash = hash
        myMessage = message
        return message.copyOf()
    }

    /** The 64-byte shared key; throws IllegalArgumentException when the peer point is off-curve. */
    fun processMessage(theirMessage: ByteArray): ByteArray {
        val mine = checkNotNull(myMessage) { "generateMessage first" }
        check(!finished) { "already processed" }
        require(theirMessage.size == Ed25519Point.ENCODED_SIZE) {
            "peer message must be ${Ed25519Point.ENCODED_SIZE} bytes"
        }
        val peerPoint = requireNotNull(Ed25519Point.decode(theirMessage)) { "peer point not on curve" }
        val peerMask = (if (role == Role.ALICE) POINT_N else POINT_M).times(checkNotNull(passwordScalar))
        val sharedPoint = (peerPoint - peerMask).times(checkNotNull(privateKey)).encode()
        val digest = MessageDigest.getInstance(HASH_ALGORITHM)

        fun put(bytes: ByteArray) {
            val length = ByteArray(LENGTH_PREFIX_SIZE)
            var remaining = bytes.size.toLong()
            for (i in length.indices) {
                length[i] = (remaining and BYTE_MASK.toLong()).toByte()
                remaining = remaining ushr BYTE_SHIFT
            }
            digest.update(length)
            digest.update(bytes)
        }
        if (role == Role.ALICE) {
            put(myName)
            put(theirName)
            put(mine)
            put(theirMessage)
        } else {
            put(theirName)
            put(myName)
            put(theirMessage)
            put(mine)
        }
        put(sharedPoint)
        put(checkNotNull(passwordHash))
        finished = true
        return digest.digest()
    }

    companion object {
        private const val SEED_SIZE = 64
        private const val COFACTOR_SHIFT = 3
        private const val LENGTH_PREFIX_SIZE = 8
        private const val HASH_ALGORITHM = "SHA-512"
        private const val HASH_ALGORITHM_256 = "SHA-256"
        private const val BYTE_MASK = 0xff
        private const val BYTE_SHIFT = 8
        private const val BIT_0 = 0
        private const val BIT_1 = 1
        private const val BIT_2 = 2

        const val SEED_M = "edwards25519 point generation seed (M)"
        const val SEED_N = "edwards25519 point generation seed (N)"

        val POINT_M: Ed25519Point = derivePoint(SEED_M)
        val POINT_N: Ed25519Point = derivePoint(SEED_N)

        fun derivePoint(seed: String): Ed25519Point {
            var candidate = MessageDigest.getInstance(HASH_ALGORITHM_256).digest(seed.toByteArray(Charsets.US_ASCII))
            var point = Ed25519Point.decode(candidate)
            while (point == null) {
                candidate = MessageDigest.getInstance(HASH_ALGORITHM_256).digest(candidate)
                point = Ed25519Point.decode(candidate)
            }
            return point
        }

        private fun liftToCofactorMultiple(scalar: BigInteger): BigInteger {
            var lifted = scalar
            if (lifted.testBit(BIT_0)) lifted += Ed25519Point.L
            if (lifted.testBit(BIT_1)) lifted += Ed25519Point.L.shiftLeft(BIT_1)
            if (lifted.testBit(BIT_2)) lifted += Ed25519Point.L.shiftLeft(BIT_2)
            return lifted
        }
    }
}
