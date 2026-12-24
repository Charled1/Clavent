package dev.clavent.selfadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.interfaces.RSAPublicKey

class AdbIdentityTest {
    @Test fun `the adb public key block is 524 bytes with the rsa-2048 shape`() {
        val identity = AdbIdentity.generate("clavent-test")
        val block = AdbPublicKeyCodec.encode(identity.publicKey)
        assertEquals(524, block.size)
        // word count 64, little-endian
        assertArrayEquals(byteArrayOf(64, 0, 0, 0), block.copyOfRange(0, 4))
        // public exponent 65537, little-endian, last field
        assertArrayEquals(byteArrayOf(1, 0, 1, 0), block.copyOfRange(520, 524))
        // n0inv * n == -1 (mod 2^32)
        val n = identity.publicKey.modulus
        val n0inv = littleEndianUnsigned(block, 4, 4)
        val lowWord = n.mod(BigInteger.ONE.shiftLeft(32))
        assertEquals(
            BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE),
            lowWord.multiply(n0inv).mod(BigInteger.ONE.shiftLeft(32)),
        )
        // modulus bytes round-trip little-endian at offset 8
        assertArrayEquals(Ed25519Point.toLe(n, 256), block.copyOfRange(8, 264))
        assertEquals(2048, identity.publicKey.modulus.bitLength())
        assertTrue(identity.adbPublicKey.startsWith("test") || identity.adbPublicKey.contains(" "))
        assertEquals("clavent-test", identity.adbPublicKey.substringAfterLast(' '))
    }

    @Test fun `pkcs8 round-trip keeps the same public key`() {
        val identity = AdbIdentity.generate("clavent-test")
        val restored = AdbIdentity.fromPkcs8(identity.keyPair.private.encoded, "clavent-test")
        assertEquals(identity.publicKey.modulus, restored.publicKey.modulus)
        assertEquals(identity.publicKey.publicExponent, restored.publicKey.publicExponent)
        assertArrayEquals(
            AdbPublicKeyCodec.encode(identity.publicKey),
            AdbPublicKeyCodec.encode(restored.publicKey),
        )
    }

    @Test fun `fromPkcs8 zeroes the unwrapped key bytes after parsing`() {
        val identity = AdbIdentity.generate("clavent-test")
        val pkcs8 = identity.keyPair.private.encoded
        val restored = AdbIdentity.fromPkcs8(pkcs8, "clavent-test")
        assertEquals(identity.publicKey.modulus, restored.publicKey.modulus)
        assertTrue("unwrapped pkcs8 must be wiped", pkcs8.all { it == 0.toByte() })
    }

    @Test fun `the self-signed certificate carries our rsa key`() {
        val identity = AdbIdentity.generate("clavent-test")
        val cert = identity.certificate
        assertEquals(
            (identity.publicKey as RSAPublicKey).modulus,
            (cert.publicKey as RSAPublicKey).modulus,
        )
        assertEquals("CN=Clavent", cert.subjectX500Principal.name)
    }

    private fun littleEndianUnsigned(
        bytes: ByteArray,
        offset: Int,
        length: Int,
    ): BigInteger {
        var value = BigInteger.ZERO
        for (i in offset + length - 1 downTo offset) {
            value = value.shiftLeft(8).add(BigInteger.valueOf((bytes[i].toInt() and 0xff).toLong()))
        }
        return value
    }
}
