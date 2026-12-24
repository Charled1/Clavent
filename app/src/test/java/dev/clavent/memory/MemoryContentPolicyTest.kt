package dev.clavent.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryContentPolicyTest {
    @Test fun allowsOrdinaryFactsAndBenignMentions() {
        listOf(
            "I prefer tea at breakfast",
            "I use a password manager",
            "Verification is complete",
            "My card is blue",
            "I prefer API integrations with clear documentation",
        ).forEach { assertNull("unexpected rejection: $it", MemoryContentPolicy.findSecret(it)) }
    }

    @Test fun classifiesPasswordVerificationCardAndApiTokenValues() {
        assertEquals(
            MemoryContentPolicy.SecretKind.PASSWORD,
            MemoryContentPolicy.findSecret("My password is hunter2!")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.PASSWORD,
            MemoryContentPolicy.findSecret("parolam 1234")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.PASSWORD,
            MemoryContentPolicy.findSecret("şifrem: hunter2")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.VERIFICATION_CODE,
            MemoryContentPolicy.findSecret("verification code: 123456")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.VERIFICATION_CODE,
            MemoryContentPolicy.findSecret("OTP 654321")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.CARD_NUMBER,
            MemoryContentPolicy.findSecret("4111-1111-1111-1111")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.API_TOKEN,
            MemoryContentPolicy.findSecret("token: abcdefghijklmnop")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.API_TOKEN,
            MemoryContentPolicy.findSecret("api_key=secret123")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.API_TOKEN,
            MemoryContentPolicy.findSecret("api_key: \"abcdefghijklmnop\"")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.API_TOKEN,
            MemoryContentPolicy.findSecret("api key = 'abcdefghijklmnop'")?.kind,
        )
        assertEquals(
            MemoryContentPolicy.SecretKind.API_TOKEN,
            MemoryContentPolicy.findSecret("sk-abcdefghij-klmnopqrstuvwxyz")?.kind,
        )
    }

    @Test fun redactionMasksAllRawSecretValues() {
        val multiword = MemoryContentPolicy.redact("password: correct horse battery staple\nI prefer tea")
        assertFalse(multiword.contains("correct horse battery staple"))
        assertTrue(multiword.contains("I prefer tea"))
        val values =
            listOf(
                "hunter2!",
                "123456",
                "4111-1111-1111-1111",
                "sk-abcdefghij-klmnopqrstuvwxyz",
            )
        val text = "password: ${values[0]}\nverification code ${values[1]}\ncard ${values[2]}\nkey ${values[3]}"
        val redacted = MemoryContentPolicy.redact(text)
        values.forEach { assertFalse("raw value leaked: $it", redacted.contains(it)) }
        assertTrue(redacted.contains("[redacted:password]"))
        assertTrue(redacted.contains("[redacted:verification_code]"))
        assertTrue(redacted.contains("[redacted:card_number]"))
        assertTrue(redacted.contains("[redacted:api_token]"))
        assertTrue(redacted.contains("key"))
        val quoted = MemoryContentPolicy.redact("şifrem: hunter2\napi_key: \"abcdefghijklmnop\"")
        assertFalse(quoted.contains("hunter2"))
        assertFalse(quoted.contains("abcdefghijklmnop"))
    }
}
