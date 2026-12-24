/*
 * Portions derived from Mika (Apache-2.0), modified by the Clavent authors.
 * See third_party/mika/LICENSE and third_party/mika/NOTICE.
 */

package dev.clavent.selfadb

import java.math.BigInteger

/**
 * Points on edwards25519 in extended coordinates (RFC 8032 section 5.1), enough for the one-shot SPAKE2
 * pairing exchange. Not constant-time on purpose: the ephemeral key is single-use and the pairing code is
 * shown on screen anyway (ADR-0063). Protocol constants follow the Apache-2.0 Mika adb client; see NOTICE.
 */
class Ed25519Point internal constructor(
    private val x: BigInteger,
    private val y: BigInteger,
    private val z: BigInteger,
    private val t: BigInteger,
) {
    init {
        // A point with Z == 0 (mod p) has no affine form: encode() would invert zero. Refuse it up front,
        // so no arithmetic path (addition, decode of a crafted peer point) can smuggle one through.
        require(z.mod(P).signum() != 0) { "degenerate Ed25519 point: Z == 0 (mod p)" }
    }

    operator fun plus(other: Ed25519Point): Ed25519Point {
        val a = (y - x) * (other.y - other.x) % P
        val b = (y + x) * (other.y + other.x) % P
        val c = t * D2 % P * other.t % P
        val d = z * TWO * other.z % P
        val e = b - a
        val f = d - c
        val g = d + c
        val h = b + a
        return Ed25519Point(e * f % P, g * h % P, f * g % P, e * h % P)
    }

    operator fun unaryMinus(): Ed25519Point = Ed25519Point(P - x.mod(P), y, z, P - t.mod(P))

    operator fun minus(other: Ed25519Point): Ed25519Point = this + (-other)

    /** Scalar multiplication by repeated doubling; [k] must be non-negative. */
    fun times(k: BigInteger): Ed25519Point {
        require(k.signum() >= 0) { "scalar must be non-negative" }
        var result = IDENTITY
        for (bit in k.bitLength() - 1 downTo 0) {
            result += result
            if (k.testBit(bit)) result += this
        }
        return result
    }

    /** 32-byte encoding: y little-endian, top bit of the last byte holds the parity of x. */
    fun encode(): ByteArray {
        val zMod = z.mod(P)
        require(zMod.signum() != 0) { "degenerate Ed25519 point: Z == 0 (mod p)" }
        val inverseZ = zMod.modInverse(P)
        val affineX = x * inverseZ % P
        val affineY = (y * inverseZ).mod(P)
        val out = toLe(affineY, ENCODED_SIZE)
        if (affineX.mod(P).testBit(0)) {
            out[SIGN_BYTE_INDEX] = (out[SIGN_BYTE_INDEX].toInt() or SIGN_BIT_MASK).toByte()
        }
        return out
    }

    override fun equals(other: Any?): Boolean =
        other is Ed25519Point &&
            (x * other.z - other.x * z).mod(P).signum() == 0 &&
            (y * other.z - other.y * z).mod(P).signum() == 0

    override fun hashCode(): Int = encode().contentHashCode()

    companion object {
        private const val FIELD_BITS = 255
        private const val FIELD_SUBTRACT = 19
        private const val SUBGROUP_BITS = 252
        internal const val ENCODED_SIZE = 32
        private const val SIGN_BYTE_INDEX = 31
        private const val SIGN_BIT_MASK = 0x80
        private const val SIGN_SHIFT = 7
        private const val LOWER_BITS_MASK = 0x7f
        private const val HEX_DIGITS_PER_BYTE = 2
        private const val HEX_RADIX = 16
        private const val CURVE_D_NUMERATOR = -121665
        private const val CURVE_D_DENOMINATOR = 121666
        private const val DECODE_EXPONENT_SUBTRACT = 5
        private const val DECODE_EXPONENT_SHIFT = 3
        private const val SQRT_EXPONENT_SHIFT = 2
        private const val TWO_INT = 2

        // BigInteger.TWO only exists on newer Android; valueOf keeps every API level safe.
        private val TWO: BigInteger = BigInteger.valueOf(TWO_INT.toLong())

        val P: BigInteger = TWO.pow(FIELD_BITS) - BigInteger.valueOf(FIELD_SUBTRACT.toLong())
        val L: BigInteger =
            TWO.pow(SUBGROUP_BITS) + BigInteger("27742317777372353535851937790883648493")
        private val D_NUMERATOR: BigInteger = BigInteger.valueOf(CURVE_D_NUMERATOR.toLong())
        private val D_DENOMINATOR_INVERSE: BigInteger =
            BigInteger.valueOf(CURVE_D_DENOMINATOR.toLong()).modInverse(P)
        private val D: BigInteger = D_NUMERATOR.multiply(D_DENOMINATOR_INVERSE).mod(P)
        private val D2: BigInteger = D * TWO % P
        private val SQRT_M1: BigInteger = TWO.modPow((P - BigInteger.ONE).shiftRight(SQRT_EXPONENT_SHIFT), P)

        val IDENTITY: Ed25519Point = Ed25519Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        val BASE: Ed25519Point =
            requireNotNull(decode(hex("5866666666666666666666666666666666666666666666666666666666666666")))

        /** Decodes a point; null when the encoding is off-curve or non-canonical (RFC 8032 section 5.1.3). */
        fun decode(bytes: ByteArray): Ed25519Point? {
            var result: Ed25519Point? = null
            if (bytes.size == ENCODED_SIZE) {
                val raw = bytes.copyOf()
                val sign = raw[SIGN_BYTE_INDEX].toInt() ushr SIGN_SHIFT and 1
                raw[SIGN_BYTE_INDEX] = (raw[SIGN_BYTE_INDEX].toInt() and LOWER_BITS_MASK).toByte()
                val y = fromLe(raw)
                if (y < P) result = pointForY(y, rawSign = sign)
            }
            return result
        }

        private fun pointForY(
            y: BigInteger,
            rawSign: Int,
        ): Ed25519Point? {
            val yy = y * y % P
            val u = (yy - BigInteger.ONE).mod(P)
            val v = (D * yy + BigInteger.ONE) % P
            val v3 = v * v % P * v % P
            val v7 = v3 * v3 % P * v % P
            val exponentBase = P - BigInteger.valueOf(DECODE_EXPONENT_SUBTRACT.toLong())
            val candidate = u * v3 % P * (u * v7 % P).modPow(exponentBase.shiftRight(DECODE_EXPONENT_SHIFT), P) % P
            val vxx = v * candidate % P * candidate % P
            val root =
                when {
                    vxx == u -> candidate
                    vxx == (P - u).mod(P) -> candidate * SQRT_M1 % P
                    else -> null
                }
            val x =
                root?.let { candidateRoot ->
                    when {
                        candidateRoot.signum() == 0 && rawSign == 1 -> null
                        candidateRoot.testBit(0) != (rawSign == 1) -> P - candidateRoot
                        else -> candidateRoot
                    }
                }
            return x?.let { Ed25519Point(it, y, BigInteger.ONE, it * y % P) }
        }

        fun fromLe(bytes: ByteArray): BigInteger = BigInteger(1, bytes.reversedArray())

        fun toLe(
            value: BigInteger,
            length: Int,
        ): ByteArray {
            val bigEndian = value.toByteArray()
            val out = ByteArray(length)
            for (i in 0 until minOf(length, bigEndian.size)) out[i] = bigEndian[bigEndian.size - 1 - i]
            val onlyZeroOverflow =
                bigEndian.size > length &&
                    bigEndian.copyOfRange(0, bigEndian.size - length).all { it == 0.toByte() }
            require(bigEndian.size <= length || onlyZeroOverflow) { "value too large" }
            return out
        }

        fun hex(text: String): ByteArray =
            ByteArray(text.length / HEX_DIGITS_PER_BYTE) { index ->
                val offset = index * HEX_DIGITS_PER_BYTE
                text.substring(offset, offset + HEX_DIGITS_PER_BYTE).toInt(HEX_RADIX).toByte()
            }
    }
}
