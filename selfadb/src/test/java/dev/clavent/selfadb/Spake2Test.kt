package dev.clavent.selfadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger

/** SPAKE2 vectors for the adb variant (edwards25519 + SHA-512), password = "123456" + 64 bytes of 0xAB. */
class Spake2Test {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun password(): ByteArray = "123456".toByteArray(Charsets.US_ASCII) + ByteArray(64) { 0xab.toByte() }

    private fun pair(
        passwordBytes: ByteArray = password(),
        aliceSeed: ByteArray = ByteArray(64) { it.toByte() },
        bobSeed: ByteArray = ByteArray(64) { (255 - it).toByte() },
    ): Pair<ByteArray, ByteArray> {
        val alice =
            Spake2(Spake2.Role.ALICE, PairingAuth.CLIENT_NAME, PairingAuth.SERVER_NAME)
                .also { aliceMsg = it.generateMessage(passwordBytes, aliceSeed) }
        val bob =
            Spake2(Spake2.Role.BOB, PairingAuth.SERVER_NAME, PairingAuth.CLIENT_NAME)
                .also { bobMsg = it.generateMessage(passwordBytes, bobSeed) }
        return alice.processMessage(bobMsg) to bob.processMessage(aliceMsg)
    }

    private lateinit var aliceMsg: ByteArray
    private lateinit var bobMsg: ByteArray

    @Test fun `M and N derive from the published seeds`() {
        assertEquals(
            "5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e",
            hex(Spake2.derivePoint(Spake2.SEED_M).encode()),
        )
        assertEquals(
            "10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778",
            hex(Spake2.derivePoint(Spake2.SEED_N).encode()),
        )
        assertArrayEquals(Spake2.POINT_M.encode(), Spake2.derivePoint(Spake2.SEED_M).encode())
        assertArrayEquals(Spake2.POINT_N.encode(), Spake2.derivePoint(Spake2.SEED_N).encode())
    }

    @Test fun `fixed seeds give the pinned messages and shared key`() {
        val (aliceKey, bobKey) = pair()
        assertEquals(
            "041837c823843776aec3dd0134b87b9641964c7a269e622199dd8b0a7f512697",
            hex(aliceMsg),
        )
        assertEquals(
            "079a4af7417c78f7bc6c35c30807fe83e0b1ff195d0abad028e51a33febce000",
            hex(bobMsg),
        )
        assertArrayEquals(aliceKey, bobKey)
        assertEquals(
            "0f7a68b3c3663f34e0076384c0f27facaca3dd356050798c3fc9127ca69c1090" +
                "702b64cb45bdd9ae85d172c0ae3a8c7b0ec3411c0867c374c5b41583feec468e",
            hex(aliceKey),
        )
    }

    @Test fun `a wrong password derives a different key on each side`() {
        val (aliceKey, _) = pair()
        val wrong = "123457".toByteArray(Charsets.US_ASCII) + ByteArray(64) { 0xab.toByte() }
        val bob =
            Spake2(Spake2.Role.BOB, PairingAuth.SERVER_NAME, PairingAuth.CLIENT_NAME)
                .also { it.generateMessage(wrong, ByteArray(64) { (255 - it).toByte() }) }
        val bobKey = bob.processMessage(aliceMsg)
        assertNotEquals(hex(aliceKey), hex(bobKey))
    }

    @Test fun `a degenerate point with Z zero mod p is rejected before any inversion`() {
        assertThrows(IllegalArgumentException::class.java) {
            Ed25519Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ZERO, BigInteger.ZERO)
        }
        assertThrows(IllegalArgumentException::class.java) {
            Ed25519Point(BigInteger.ZERO, BigInteger.ONE, Ed25519Point.P, BigInteger.ZERO)
        }
    }

    @Test fun `the base point round-trips through encode and decode`() {
        val decoded = Ed25519Point.decode(Ed25519Point.BASE.encode())
        assertEquals(Ed25519Point.BASE, decoded)
        val baseBytes = hexToBytes("5866666666666666666666666666666666666666666666666666666666666666")
        assertArrayEquals(Ed25519Point.BASE.encode(), baseBytes)
    }

    private fun hexToBytes(hex: String): ByteArray {
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }
}
