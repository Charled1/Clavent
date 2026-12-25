package dev.clavent.decision

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** TypeSafe System One (TypeSafe, OpenRouter, or a compatible address): typed questions go as they are. */
class SystemOneDecider(
    private val url: String,
    private val model: String,
    private val key: String?,
    private val timeoutMs: Long = 1500,
) : Decider {
    override suspend fun ask(
        state: JsonObject,
        questions: List<Question>,
    ): Map<String, Answer>? {
        val headers = key?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        val body = postJson(url, headers, systemOneBody(model, state, questions).toString(), timeoutMs) ?: return null
        return parseSystemOne(body, questions)
    }
}

/** Request body per docs.typesafe.ai/go/api: Noul criteria {true,false}; Choice criteria {name: description}. */
internal fun systemOneBody(
    model: String,
    state: JsonObject,
    questions: List<Question>,
): JsonObject =
    buildJsonObject {
        put("model", model)
        put("state", state)
        putJsonObject("questions") {
            questions.forEach { q ->
                putJsonObject(q.id) {
                    when (q) {
                        is Noul -> {
                            put("type", "noul")
                            put("instructions", q.instructions)
                            putJsonObject("criteria") {
                                put("true", q.yes)
                                put("false", q.no)
                            }
                        }
                        is Choice -> {
                            put("type", "choice")
                            put("instructions", q.instructions)
                            putJsonObject("criteria") { q.options.forEach { (name, desc) -> put(name, desc) } }
                        }
                    }
                }
            }
        }
    }

/** answers.<id>.noul = number; answers.<id>.probabilities = {option: p}. Unreadable body → null. */
internal fun parseSystemOne(
    body: String,
    questions: List<Question>,
): Map<String, Answer>? {
    val answers = (runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject)?.get("answers") as? JsonObject ?: return null
    return buildMap {
        questions.forEach { q ->
            val a = answers[q.id] as? JsonObject ?: return@forEach
            when (q) {
                is Noul -> a["noul"]?.jsonPrimitive?.doubleOrNull?.takeIf { it in 0.0..1.0 }?.let { put(q.id, NoulAnswer(it)) }
                is Choice -> {
                    val probs = (a["probabilities"] as? JsonObject)?.probabilities(q.options.keys)
                    if (!probs.isNullOrEmpty()) put(q.id, ChoiceAnswer(probs))
                }
            }
        }
    }
}

/** Option probabilities restricted to [names], each in 0..1. */
internal fun JsonObject.probabilities(names: Set<String>): Map<String, Double> =
    entries.mapNotNull { (k, v) ->
        if (k !in names) return@mapNotNull null
        (v as? JsonPrimitive)?.doubleOrNull?.takeIf { it in 0.0..1.0 }?.let { k to it }
    }.toMap()
