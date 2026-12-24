package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Test

/** A Binance HMAC secret is 64 letters and digits; a pasted private key (Ed25519/RSA) cannot sign our requests (-1022). */
class SecretShapeTest {
    @Test fun aSixtyFourCharacterAlphanumericSecretIsHmac() {
        assertEquals(SecretShape.HMAC, secretShape("  " + "aB3".repeat(21) + "x  "))
    }

    @Test fun aPrivateKeyFileIsRecognised() {
        // Assembled at runtime so no key-shaped literal lands in the public tree; the detector sees the same text.
        val pem = "-----BEGIN PRIVATE " + "KEY-----\nMC4CAQAwBQYDK2VwBCIEI\n-----END PRIVATE " + "KEY-----"
        assertEquals(SecretShape.PRIVATE_KEY, secretShape(pem))
    }

    @Test fun anythingElseIsNotHmac() {
        assertEquals(SecretShape.OTHER, secretShape("short"))
        assertEquals(SecretShape.OTHER, secretShape("a".repeat(63) + "-"))
        assertEquals(SecretShape.OTHER, secretShape("a".repeat(32) + " " + "a".repeat(31)))
    }
}
