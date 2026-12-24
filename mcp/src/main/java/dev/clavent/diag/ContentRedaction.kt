package dev.clavent.diag

import dev.clavent.memory.MemoryContentPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Redaction at persistence/display boundaries. Never persist a rejected credential merely because a tool echoed it. */
object ContentRedaction {
    private val json = Json { ignoreUnknownKeys = true }
    private const val MAX_JSON_CHARS = 65_536
    private const val MAX_JSON_DEPTH = 5

    fun text(value: String): String {
        val plain = MemoryContentPolicy.redact(value)
        val trimmed = value.trim()
        if ((trimmed.startsWith('{') || trimmed.startsWith('[')) && trimmed.length <= MAX_JSON_CHARS) {
            runCatching {
                val parsed = json.parseToJsonElement(trimmed)
                if (depth(parsed) <= MAX_JSON_DEPTH) return redactElement(parsed, 0).toString()
            }
        }
        return plain
    }

    fun json(value: JsonElement): JsonElement = redactElement(value, 0)

    private fun redactElement(
        value: JsonElement,
        depth: Int,
    ): JsonElement {
        if (depth > MAX_JSON_DEPTH) return JsonPrimitive(MemoryContentPolicy.redact(value.toString()))
        return when (value) {
            is JsonObject ->
                JsonObject(
                    value.mapValues { (key, child) ->
                        val kind = secretKind(key, child)
                        if (kind != null) JsonPrimitive("[redacted:$kind]") else redactElement(child, depth + 1)
                    },
                )
            is JsonArray ->
                if (depth >= MAX_JSON_DEPTH) {
                    JsonArray(
                        value.map {
                            JsonPrimitive(MemoryContentPolicy.redact(it.toString()))
                        },
                    )
                } else {
                    JsonArray(value.map { redactElement(it, depth + 1) })
                }
            is JsonPrimitive -> if (value.isString) JsonPrimitive(MemoryContentPolicy.redact(value.content)) else value
            JsonNull -> value
        }
    }

    /**
     * Splits a JSON key into lowercase `_`-separated segments: camelCase boundaries become
     * separators and `-`, space, `.` fold to `_` (G0/S6). `refreshToken` → `refresh_token`,
     * `client-secret` → `client_secret`, `APIKey` → `api_key`.
     */
    private fun normalizeKey(key: String): String {
        val out = StringBuilder(key.length + 4)
        key.forEachIndexed { index, c ->
            val previous = key.getOrNull(index - 1)
            when {
                c.isUpperCase() -> {
                    if (previous != null && (previous.isLowerCase() || previous.isDigit())) out.append('_')
                    out.append(c.lowercaseChar())
                }
                c == '-' || c == ' ' || c == '.' -> out.append('_')
                else -> out.append(c.lowercaseChar())
            }
        }
        return out.toString().replace(Regex("_+"), "_").trim('_')
    }

    private fun secretKind(
        key: String,
        value: JsonElement,
    ): String? {
        val normalized = normalizeKey(key)
        val parts = normalized.split('_').filter { it.isNotEmpty() }
        return when {
            normalized.contains("password") || normalized.contains("passcode") || normalized.contains("passwd") ||
                "pwd" in parts -> "password"
            "otp" in parts || "pin" in parts || normalized.contains("verification") -> "verification_code"
            "secret" in parts || parts.lastOrNull() == "token" -> "api_token"
            normalized.contains("api_key") || normalized.contains("apikey") ||
                normalized.contains("authorization") || normalized.startsWith("cookie") || "_cookie" in normalized -> "api_token"
            normalized.contains("card_number") || normalized.contains("creditcard") ||
                normalized.contains("cardnumber") || "cvv" in parts -> "card_number"
            normalized == "code" && value is JsonPrimitive && value.content.matches(Regex("\\d{4,10}")) -> "verification_code"
            else -> null
        }
    }

    private fun depth(
        value: JsonElement,
        level: Int = 0,
    ): Int {
        if (level > MAX_JSON_DEPTH) return level
        return when (value) {
            is JsonObject -> 1 + (value.values.maxOfOrNull { depth(it, level + 1) } ?: 0)
            is JsonArray -> 1 + (value.maxOfOrNull { depth(it, level + 1) } ?: 0)
            else -> 0
        }
    }
}
