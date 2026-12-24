package dev.clavent.selfadb

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import javax.crypto.AEADBadTagException

class PairingCryptoTest {
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(hex: String): ByteArray {
        return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** RFC 5869 test case 1 (SHA-256). */
    @Test fun `hkdf-sha256 matches RFC 5869 case 1`() {
        val ikm = ByteArray(22) { 0x0b }
        val salt = unhex("000102030405060708090a0b0c")
        val info = unhex("f0f1f2f3f4f5f6f7f8f9")
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865",
            hex(HkdfSha256.derive(ikm, salt, info, 42)),
        )
    }

    @Test fun `hkdf with empty salt uses 32 zero bytes as in RFC 5869`() {
        val ikm =
            unhex(
                "0f7a68b3c3663f34e0076384c0f27facaca3dd356050798c3fc9127ca69c1090" +
                    "702b64cb45bdd9ae85d172c0ae3a8c7b0ec3411c0867c374c5b41583feec468e",
            )
        val info = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)
        assertEquals("2b6ab15ae4d765469073566789caa593", hex(HkdfSha256.derive(ikm, null, info, 16)))
        assertArrayEquals(
            HkdfSha256.derive(ikm, ByteArray(32), info, 16),
            HkdfSha256.derive(ikm, null, info, 16),
        )
    }

    /** AES-128-GCM with the HKDF key above, nonce = sequence 0 (12 zero bytes), plain "peer". */
    @Test fun `pairing cipher first message matches the pinned ciphertext`() {
        val keyMaterial =
            unhex(
                "0f7a68b3c3663f34e0076384c0f27facaca3dd356050798c3fc9127ca69c1090" +
                    "702b64cb45bdd9ae85d172c0ae3a8c7b0ec3411c0867c374c5b41583feec468e",
            )
        val cipher = PairingCipher(keyMaterial)
        val sealed = cipher.encrypt("peer".toByteArray(Charsets.US_ASCII))
        assertEquals("f9a766e95e8ac543a07232b4345a162bba402ed6", hex(sealed))
    }

    @Test fun `pairing cipher round-trips in sequence and rejects tampering`() {
        val material = ByteArray(64) { (it * 7).toByte() }
        val sender = PairingCipher(material)
        val receiver = PairingCipher(material)
        val first = sender.encrypt("first".toByteArray(Charsets.UTF_8))
        val second = sender.encrypt("second".toByteArray(Charsets.UTF_8))
        assertEquals("first", receiver.decrypt(first).toString(Charsets.UTF_8))
        assertEquals("second", receiver.decrypt(second).toString(Charsets.UTF_8))
        val tampered = second.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        try {
            PairingCipher(material).decrypt(tampered)
            throw AssertionError("tampered ciphertext decrypted")
        } catch (expected: AEADBadTagException) {
            // wrong sequence/tamper must fail authentication
        }
    }
}
