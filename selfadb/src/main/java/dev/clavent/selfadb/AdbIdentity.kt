/*
 * Portions derived from Mika (Apache-2.0), modified by the Clavent authors.
 * See third_party/mika/LICENSE and third_party/mika/NOTICE.
 */

package dev.clavent.selfadb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** A stored key exists but cannot be read back; callers must not silently mint a different key (ADR-0063). */
class AdbKeyUnreadableException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Our RSA-2048 adb identity: the key pair plus the self-signed certificate adbd compares by public key. */
class AdbIdentity(
    val keyPair: KeyPair,
    val name: String,
) {
    val publicKey: RSAPublicKey get() = keyPair.public as RSAPublicKey

    val certificate: X509Certificate by lazy { SelfSignedCertificate.create(keyPair) }

    /** One adb_keys line: base64 of the 524-byte public block, a space, and a whitespace-free name. */
    val adbPublicKey: String by lazy {
        Base64.getEncoder().encodeToString(AdbPublicKeyCodec.encode(publicKey)) + " " + name.replace(WHITESPACE, "_")
    }

    companion object {
        private val WHITESPACE = Regex("\\s")
        private const val KEY_BITS = 2048
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
        private const val KEY_CHECK_DATA = "clavent-adb-key-check"

        val PUBLIC_EXPONENT: BigInteger = RSAKeyGenParameterSpec.F4

        fun generate(name: String): AdbIdentity {
            val generator = KeyPairGenerator.getInstance("RSA")
            generator.initialize(RSAKeyGenParameterSpec(KEY_BITS, PUBLIC_EXPONENT))
            return AdbIdentity(generator.generateKeyPair(), name)
        }

        /**
         * Rebuilds the identity from stored PKCS#8; throws [AdbKeyUnreadableException] when it does not parse.
         * The unwrapped [pkcs8] bytes are zeroed on every path once parsing is done with them: the caller
         * handed us key material, and no copy of it should linger in a byte array afterwards.
         */
        fun fromPkcs8(
            pkcs8: ByteArray,
            name: String,
        ): AdbIdentity =
            try {
                val factory = KeyFactory.getInstance("RSA")
                val private =
                    try {
                        factory.generatePrivate(PKCS8EncodedKeySpec(pkcs8))
                    } catch (failure: GeneralSecurityException) {
                        throw AdbKeyUnreadableException("stored key is not valid PKCS#8", failure)
                    }
                val rsaPrivate =
                    private as? RSAPrivateKey
                        ?: throw AdbKeyUnreadableException("stored key is not RSA (${private.javaClass.simpleName})")
                val exponent = publicExponent(rsaPrivate, pkcs8)
                val publicSpec = RSAPublicKeySpec(rsaPrivate.modulus, exponent)
                val public = factory.generatePublic(publicSpec) as RSAPublicKey
                AdbIdentity(KeyPair(public, rsaPrivate), name)
            } finally {
                pkcs8.fill(0)
            }

        private fun publicExponent(
            key: RSAPrivateKey,
            pkcs8: ByteArray,
        ): BigInteger {
            val fromKey = (key as? RSAPrivateCrtKey)?.publicExponent?.takeIf { it.signum() > 0 }
            val fromDer = Pkcs8Rsa.publicExponent(pkcs8)?.takeIf { it.signum() > 0 }
            val resolved = fromKey ?: fromDer
            if (resolved != null) return resolved
            if (!signsWith(key, PUBLIC_EXPONENT)) {
                throw AdbKeyUnreadableException("cannot recover the public exponent of the stored key")
            }
            return PUBLIC_EXPONENT
        }

        private fun signsWith(
            key: RSAPrivateKey,
            exponent: BigInteger,
        ): Boolean =
            runCatching {
                val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(key.modulus, exponent))
                val data = KEY_CHECK_DATA.toByteArray()
                val signature =
                    Signature.getInstance(SIGNATURE_ALGORITHM).run {
                        initSign(key)
                        update(data)
                        sign()
                    }
                Signature.getInstance(SIGNATURE_ALGORITHM).run {
                    initVerify(public)
                    update(data)
                    verify(signature)
                }
            }.getOrDefault(false)
    }
}

/**
 * The adb RSA public key block (524 bytes, little-endian): word count, n0inv = -1/n (mod 2^32), modulus,
 * rr = (2^2048)^2 mod n, public exponent.
 */
object AdbPublicKeyCodec {
    private const val WORDS = 64
    private const val MODULUS_BYTES = 256
    private const val WORD_BITS = 32
    private const val BITS_PER_BYTE = 8

    const val SIZE = 4 + 4 + WORDS * 4 * 2 + 4

    fun encode(key: RSAPublicKey): ByteArray {
        val modulus = key.modulus
        require(modulus.bitLength() == MODULUS_BYTES * BITS_PER_BYTE) { "adb keys are RSA-2048" }
        val wordModulus = BigInteger.ONE.shiftLeft(WORD_BITS)
        val n0inv = wordModulus - modulus.mod(wordModulus).modInverse(wordModulus)
        val modulusBits = MODULUS_BYTES * BITS_PER_BYTE
        val rr = BigInteger.ONE.shiftLeft(modulusBits * 2).mod(modulus)
        val buffer = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(WORDS)
        buffer.putInt(n0inv.toInt())
        buffer.put(Ed25519Point.toLe(modulus, MODULUS_BYTES))
        buffer.put(Ed25519Point.toLe(rr, MODULUS_BYTES))
        buffer.putInt(key.publicExponent.toInt())
        return buffer.array()
    }
}

/** Reads fields out of a PKCS#8 blob: PrivateKeyInfo wraps an RSAPrivateKey whose third field is the exponent. */
internal object Pkcs8Rsa {
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_INTEGER = 0x02
    private const val TAG_OCTET_STRING = 0x04
    private const val LENGTH_FORM = 0x80
    private const val LENGTH_MASK = 0x7f
    private const val BYTE_MASK = 0xff
    private const val BYTE_SHIFT = 8
    private const val MAX_LENGTH_BYTES = 3

    fun publicExponent(pkcs8: ByteArray): BigInteger? =
        runCatching {
            val info = DerReader(pkcs8).read(TAG_SEQUENCE)
            val versionReader = DerReader(info)
            versionReader.read(TAG_INTEGER)
            versionReader.read(TAG_SEQUENCE)
            val inner = versionReader.read(TAG_OCTET_STRING)
            val rsa = DerReader(DerReader(inner).read(TAG_SEQUENCE))
            rsa.read(TAG_INTEGER)
            rsa.read(TAG_INTEGER)
            BigInteger(rsa.read(TAG_INTEGER))
        }.getOrNull()

    private class DerReader(private val bytes: ByteArray) {
        private var position = 0

        fun read(tag: Int): ByteArray {
            require((bytes[position++].toInt() and BYTE_MASK) == tag) { "unexpected DER tag" }
            var length = bytes[position++].toInt() and BYTE_MASK
            if (length >= LENGTH_FORM) {
                val count = length and LENGTH_MASK
                require(count in 1..MAX_LENGTH_BYTES) { "unsupported DER length" }
                length = 0
                repeat(count) { length = (length shl BYTE_SHIFT) or (bytes[position++].toInt() and BYTE_MASK) }
            }
            require(position + length <= bytes.size) { "truncated DER" }
            return bytes.copyOfRange(position, position + length).also { position += length }
        }
    }
}

/** The smallest self-signed X.509 v3 certificate: CN=Clavent, 1970-2099, SHA256withRSA, no extensions. */
internal object SelfSignedCertificate {
    private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
    private const val COMMON_NAME_TEXT = "Clavent"
    private const val TAG_INTEGER = 0x02
    private const val TAG_BIT_STRING = 0x03
    private const val TAG_OID = 0x06
    private const val TAG_UTF8 = 0x0c
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_SET = 0x31
    private const val TAG_CONTEXT_0 = 0xa0
    private const val TAG_NULL = 0x05
    private const val TAG_UTC_TIME = 0x17
    private const val TAG_GENERALIZED_TIME = 0x18
    private const val VERSION_THREE = 2
    private const val SINGLE = 1
    private const val SHORT_LENGTH_LIMIT = 0x80
    private const val LENGTH_BYTE_1 = 0x81
    private const val LENGTH_BYTE_2 = 0x82
    private const val LENGTH_BYTE_3 = 0x83
    private const val LENGTH_ONE_BYTE_LIMIT = 256
    private const val LENGTH_TWO_BYTE_LIMIT = 65536
    private const val BYTE_MASK = 0xff
    private const val BYTE_SHIFT = 8

    private val SHA256_WITH_RSA_OID = Ed25519Point.hex("2a864886f70d01010b")
    private val COMMON_NAME_OID = Ed25519Point.hex("550403")

    fun create(keyPair: KeyPair): X509Certificate {
        val algorithm = sequence(tagged(TAG_OID, SHA256_WITH_RSA_OID), tagged(TAG_NULL, ByteArray(0)))
        val namePart = sequence(tagged(TAG_OID, COMMON_NAME_OID), tagged(TAG_UTF8, COMMON_NAME_TEXT.toByteArray()))
        val name = sequence(tagged(TAG_SET, namePart))
        // UTCTime ends at 2049 (RFC 5280), so the 2099 end date uses GeneralizedTime with a 4-digit year.
        val validity =
            sequence(
                taggedUniversalTime("700101000000Z"),
                tagged(TAG_GENERALIZED_TIME, "20991231235959Z".toByteArray()),
            )
        val tbs =
            sequence(
                tagged(TAG_CONTEXT_0, tagged(TAG_INTEGER, byteArrayOf(VERSION_THREE.toByte()))),
                tagged(TAG_INTEGER, byteArrayOf(SINGLE.toByte())),
                algorithm,
                name,
                validity,
                name,
                keyPair.public.encoded,
            )
        val signature =
            Signature.getInstance(SIGNATURE_ALGORITHM).run {
                initSign(keyPair.private)
                update(tbs)
                sign()
            }
        val der = sequence(tbs, algorithm, tagged(TAG_BIT_STRING, byteArrayOf(0) + signature))
        return CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(der)) as X509Certificate
    }

    private fun taggedUniversalTime(text: String): ByteArray = tagged(TAG_UTC_TIME, text.toByteArray())

    private fun sequence(vararg parts: ByteArray): ByteArray {
        return tagged(TAG_SEQUENCE, parts.fold(ByteArray(0)) { acc, part -> acc + part })
    }

    private fun tagged(
        tag: Int,
        content: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val size = content.size
        when {
            size < SHORT_LENGTH_LIMIT -> out.write(size)
            size < LENGTH_ONE_BYTE_LIMIT -> {
                out.write(LENGTH_BYTE_1)
                out.write(size)
            }
            size < LENGTH_TWO_BYTE_LIMIT -> {
                out.write(LENGTH_BYTE_2)
                out.write(size ushr BYTE_SHIFT)
                out.write(size and BYTE_MASK)
            }
            else -> {
                out.write(LENGTH_BYTE_3)
                out.write(size ushr (BYTE_SHIFT * 2))
                out.write((size ushr BYTE_SHIFT) and BYTE_MASK)
                out.write(size and BYTE_MASK)
            }
        }
        out.write(content)
        return out.toByteArray()
    }
}
