package dev.clavent.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** null means unverified. An explicit input list outranks the provider default and model name. */
object ModelVision {
    private val family =
        Regex(
            """^(gemini|gpt-(4o|4\.1|5)|claude|qwen[^/]*vl|glm[^/]*v|llava|pixtral)([-.:_]|$)""",
            RegexOption.IGNORE_CASE,
        )

    fun resolve(
        model: String,
        providerVision: Boolean,
        metadata: Map<String, Boolean>,
    ): Boolean? =
        metadata[model] ?: when {
            providerVision || family.containsMatchIn(model.substringAfterLast('/')) -> true
            else -> null
        }

    /** An upstream refusal is capability evidence. Timeouts, bad attachments and quotas are not. */
    fun rejected(error: String?): Boolean {
        val message = error?.lowercase() ?: return false
        return listOf(
            "not supported for vision",
            "does not support vision",
            "does not support image input",
            "does not support images",
            "image input is not supported",
            "image inputs are not supported",
            "images are not supported",
            "only supports text input",
        ).any { it in message }
    }

    internal fun advertised(item: JsonObject): Boolean? {
        val architecture = item["architecture"] as? JsonObject
        val declared = architecture?.get("input_modalities") ?: item["input_modalities"]
        val inputs = declared ?: item["inputModalities"] ?: item["inputs"]
        val types = (inputs as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() }
        val methods = item["supportedGenerationMethods"] as? JsonArray
        return when {
            types.any { it == "image" || it.startsWith("image/") } -> true
            "text" in types -> false
            !methods.isNullOrEmpty() && methods.none { (it as? JsonPrimitive)?.content == "generateContent" } -> false
            else -> null
        }
    }
}
