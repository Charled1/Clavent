package dev.clavent.diag

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentRedactionTest {
    @Test fun redactsJsonArgumentsBySensitiveFieldName() {
        val redacted = ContentRedaction.text("""{"api_key":"abcdefghijklmnop"}""")

        val parsed = Json.parseToJsonElement(redacted) as JsonObject
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("api_key"))
        assertFalse(redacted.contains("abcdefghijklmnop"))
    }

    @Test fun redactsNestedPasswordFieldsInJsonStrings() {
        val redacted =
            ContentRedaction.text(
                """{"payload":{"credentials":{"password":"correct horse battery staple","user":"Ada"}},"attempt":2}""",
            )

        val parsed = Json.parseToJsonElement(redacted) as JsonObject
        val payload = parsed.getValue("payload") as JsonObject
        val credentials = payload.getValue("credentials") as JsonObject
        assertEquals(JsonPrimitive("[redacted:password]"), credentials.getValue("password"))
        assertEquals(JsonPrimitive("Ada"), credentials.getValue("user"))
        assertEquals(JsonPrimitive(2), parsed.getValue("attempt"))
        assertFalse(redacted.contains("correct horse battery staple"))
    }

    @Test fun secretBearingKeysAreRedactedRegardlessOfCasingOrSeparators() {
        // G0/S6 (audit O-13): values that match no token pattern still leak when the
        // key itself names a secret (client_secret, secret, refreshToken, …).
        val redacted =
            ContentRedaction.text(
                """{"client_secret":"client-secret-value","secret":"plain-secret-value","refreshToken":"refresh-value-123","accessToken":"access-value-123","secretKey":"secret-key-value","passwd":"passwd-value-123","otpCode":123456,"cardNumber":"4111111111111111","secretary":"Ada","tokenizer":"bert-base","count":3}""",
            )

        val parsed = Json.parseToJsonElement(redacted) as JsonObject
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("client_secret"))
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("secret"))
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("refreshToken"))
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("accessToken"))
        assertEquals(JsonPrimitive("[redacted:api_token]"), parsed.getValue("secretKey"))
        assertEquals(JsonPrimitive("[redacted:password]"), parsed.getValue("passwd"))
        assertEquals(JsonPrimitive("[redacted:verification_code]"), parsed.getValue("otpCode"))
        assertEquals(JsonPrimitive("[redacted:card_number]"), parsed.getValue("cardNumber"))
        assertEquals(JsonPrimitive("Ada"), parsed.getValue("secretary"))
        assertEquals(JsonPrimitive("bert-base"), parsed.getValue("tokenizer"))
        assertEquals(JsonPrimitive(3), parsed.getValue("count"))
        listOf("client-secret-value", "plain-secret-value", "refresh-value-123", "access-value-123", "secret-key-value", "passwd-value-123", "4111111111111111")
            .forEach { secret -> assertFalse("$secret leaked in $redacted", redacted.contains(secret)) }
    }

    @Test fun preservesBenignJsonValuesAndNumbers() {
        val input =
            """{"count":42,"ratio":-3.5,"sequence":9007199254740993,"enabled":true,"nothing":null,"items":["alpha",2,false]}"""

        assertEquals(Json.parseToJsonElement(input), Json.parseToJsonElement(ContentRedaction.text(input)))
    }

    @Test fun malformedJsonFallsBackWithoutLeakingSecrets() {
        val malformed = """{"note":"Bearer abcdefghijklmnop","broken":"""

        val redacted = ContentRedaction.text(malformed)

        assertFalse(redacted.contains("abcdefghijklmnop"))
        assertTrue(redacted.contains("[redacted:api_token]"))
        assertTrue(
            "malformed JSON must not expand without bound",
            redacted.length <= malformed.length + "[redacted:api_token]".length,
        )
    }

    @Test fun oversizedJsonFallsBackWithoutLeakingSecretsOrGrowingWithoutBound() {
        val secret = "abcdefghijklmnop"
        val hugeBenign = "{\n" + " ".repeat(70_000) + "\"count\":42}"
        val hugeSecret = """{"authorization":"Bearer $secret","payload":"${"x".repeat(70_000)}"}"""

        assertEquals("oversized JSON must bypass structured parsing", hugeBenign, ContentRedaction.text(hugeBenign))
        listOf(hugeBenign, hugeSecret).forEach { input ->
            val redacted = ContentRedaction.text(input)
            assertTrue(
                "redaction must not expand oversized JSON without bound",
                redacted.length <= input.length + "[redacted:api_token]".length,
            )
            assertFalse(redacted.contains(secret))
        }
    }

    @Test fun jsonOverloadRedactsSensitiveFieldsAndPreservesNumbers() {
        val input =
            JsonObject(
                mapOf(
                    "credentials" to
                        JsonObject(
                            mapOf(
                                "password" to JsonPrimitive("hunter2!"),
                                "user" to JsonPrimitive("Ada"),
                            ),
                        ),
                    "attempt" to JsonPrimitive(2),
                ),
            )

        val redacted = ContentRedaction.json(input) as JsonObject
        val credentials = redacted.getValue("credentials") as JsonObject
        assertEquals(JsonPrimitive("[redacted:password]"), credentials.getValue("password"))
        assertEquals(JsonPrimitive("Ada"), credentials.getValue("user"))
        assertEquals(JsonPrimitive(2), redacted.getValue("attempt"))
        assertEquals(JsonPrimitive("hunter2!"), (input.getValue("credentials") as JsonObject).getValue("password"))
    }
}
