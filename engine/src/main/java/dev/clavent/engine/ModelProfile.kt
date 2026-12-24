package dev.clavent.engine

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URI

enum class ModelFeature(val capability: Capability? = null) {
    CHAT,
    TOOLS,
    VISION,
    EMBEDDING(Capability.EMBEDDING),
    STT(Capability.SPEECH_TO_TEXT),
    TTS(Capability.TEXT_TO_SPEECH),
    IMAGE(Capability.IMAGE),
    VIDEO(Capability.VIDEO),
    REASONING,
}

enum class Support { YES, NO, UNKNOWN }

enum class Evidence { PROVIDER, KNOWN_FAMILY, LIVE_PROBE, USER_OVERRIDE }

data class Finding(val state: Support, val source: Evidence? = null)

@Serializable
data class ModelProfile(
    val advertised: Map<ModelFeature, Boolean> = emptyMap(),
    val probes: Map<ModelFeature, Boolean> = emptyMap(),
    val overrides: Map<ModelFeature, Boolean> = emptyMap(),
    val contextTokens: Int? = null,
    val scannedAt: Long? = null,
    val specialist: Boolean = false,
    val outputTokens: Int? = null,
) {
    fun resolve(
        model: String,
        feature: ModelFeature,
    ): Finding {
        fun fact(
            value: Boolean,
            evidence: Evidence,
        ) = Finding(if (value) Support.YES else Support.NO, evidence)
        return overrides[feature]?.let { fact(it, Evidence.USER_OVERRIDE) }
            ?: probes[feature]?.let { fact(it, Evidence.LIVE_PROBE) }
            ?: advertised[feature]?.let { fact(it, Evidence.PROVIDER) }
            ?: family(model, feature)?.let { fact(it, Evidence.KNOWN_FAMILY) }
            ?: Finding(Support.NO, Evidence.PROVIDER).takeIf { feature in makers && answersText(model) }
            ?: Finding(Support.UNKNOWN)
    }

    /**
     * Whether this is known to be a model that writes. Such a model is not offered for pictures or videos: those
     * that do both say so in the provider's list or in their name, and both of those were asked first.
     */
    private fun answersText(model: String): Boolean =
        !specialist &&
            (
                advertised[ModelFeature.CHAT] == true || advertised[ModelFeature.TOOLS] == true || probes[ModelFeature.CHAT] == true ||
                    probes[ModelFeature.TOOLS] == true || family(model, ModelFeature.CHAT) == true
            )
}

private val makers = setOf(ModelFeature.IMAGE, ModelFeature.VIDEO)

private val specialistTypes =
    mapOf(
        "embedding" to ModelFeature.EMBEDDING,
        "embeddings" to ModelFeature.EMBEDDING,
        "tts" to ModelFeature.TTS,
        "transcription" to ModelFeature.STT,
        "image" to ModelFeature.IMAGE,
        "video" to ModelFeature.VIDEO,
    )

private fun family(
    model: String,
    feature: ModelFeature,
): Boolean? {
    val id = model.substringAfterLast('/').lowercase()
    val specialist = if (model.startsWith("pcm/")) ModelFeature.TTS else specialistFamily(id)
    if (specialist != null) return specialist == feature
    return when (feature) {
        ModelFeature.VISION -> ModelVision.resolve(id, false, emptyMap())
        ModelFeature.CHAT, ModelFeature.TOOLS ->
            true.takeIf { chatFamilies.any(id::startsWith) }
        ModelFeature.REASONING -> true.takeIf { reasoningFamilies.any(id::startsWith) }
        else -> null
    }
}

private fun specialistFamily(id: String): ModelFeature? =
    when {
        id.startsWith("text-embedding-") || id.startsWith("embedding-") -> ModelFeature.EMBEDDING
        id.startsWith("whisper-") || id.endsWith("-transcribe") -> ModelFeature.STT
        id.startsWith("gpt-realtime") || id.startsWith("eleven_") ||
            (id.startsWith("gemini-") && "-live" in id) -> ModelFeature.TTS
        id.startsWith("tts-") || id.endsWith("-tts") -> ModelFeature.TTS
        videoNames.any { it.containsMatchIn(id) } -> ModelFeature.VIDEO
        imageNames.any { it.containsMatchIn(id) } -> ModelFeature.IMAGE
        else -> null
    }

/** Names of the model families that make videos or pictures and nothing else; a video name is asked first ("-image-to-video"). */
private val videoNames =
    listOf(
        "^sora", "^veo-", "^kling", "^hailuo", "^seedance", "^wan-?[0-9]", "^ltx", "^runway", "^gen-[0-9]", "^luma", "^ray-[0-9]", "^pika",
        "^cogvideo", "^hunyuan-?video", "^mochi", "(^|[-_.])video([-_.]|$)", "[-_](t2v|i2v)([-_.]|$)", "^minimax-h3-(highspeed|lite)$",
    ).map(::Regex)
private val imageNames =
    listOf(
        "^gpt-image", "^chatgpt-image", "^dall-e", "^imagen", "^flux", "^stable-diffusion", "^stable-image", "^sdxl", "^sd3", "^seedream",
        "^ideogram", "^recraft", "^kolors", "^hidream", "^nano-banana", "^gemini-nano-banana", "^midjourney", "^janus", "^cogview",
        "(^|[-_.])image([-_.]|$)", "[-_]t2i([-_.]|$)",
    ).map(::Regex)

private val chatFamilies =
    listOf("gpt-4", "gpt-5", "claude-3", "claude-sonnet", "claude-opus", "gemini-", "deepseek-chat", "deepseek-v4")
private val reasoningFamilies = listOf("deepseek-r1", "deepseek-reasoner", "o3", "o4-", "gpt-5")

internal fun advertisedProfile(
    item: JsonObject,
    type: String?,
): ModelProfile {
    val flags = mutableMapOf<ModelFeature, Boolean>()
    val specialist = specialistTypes[type]
    if (specialist != null) {
        flags[specialist] = true
        flags[ModelFeature.CHAT] = false
        flags[ModelFeature.TOOLS] = false
    }
    ModelVision.advertised(item)?.let { flags[ModelFeature.VISION] = it }
    val outputs = outputs(item)
    if (outputs.isNotEmpty()) {
        flags[ModelFeature.IMAGE] = "image" in outputs
        flags[ModelFeature.VIDEO] = "video" in outputs
        if ("text" !in outputs && specialist == null) flags[ModelFeature.CHAT] = false
    }
    if (type == "chat") flags[ModelFeature.CHAT] = true
    val parameters = (item["supported_parameters"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content }
    if (!parameters.isNullOrEmpty()) {
        flags[ModelFeature.TOOLS] = "tools" in parameters
        if ("reasoning" in parameters) flags[ModelFeature.REASONING] = true
    }
    val methods = (item["supportedGenerationMethods"] as? JsonArray)?.map { (it as? JsonPrimitive)?.content }.orEmpty()
    if ("embedContent" in methods) flags[ModelFeature.EMBEDDING] = true
    if ("generateContent" in methods) flags[ModelFeature.CHAT] = true
    val caps = item["capabilities"] as? JsonObject
    ModelFeature.entries.forEach { feature ->
        (caps?.get(feature.name.lowercase()) as? JsonPrimitive)?.booleanOrNull?.let { flags[feature] = it }
    }
    fun positive(vararg fields: String): Int? =
        fields.firstNotNullOfOrNull { field -> (item[field] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } }
    return ModelProfile(
        advertised = flags,
        contextTokens = positive("context_length", "context_window", "contextWindow", "inputTokenLimit", "max_input_tokens"),
        outputTokens =
            positive("max_output_tokens", "outputTokenLimit", "maxOutputTokens", "max_completion_tokens", "maxTokens", "max_tokens"),
        specialist = specialist != null || type == "audio" || (outputs.isNotEmpty() && "text" !in outputs),
    )
}

/** What the provider says a model gives back: "text", "image", "video"…; empty when it does not say. */
private fun outputs(item: JsonObject): Set<String> {
    val architecture = item["architecture"] as? JsonObject
    val declared = architecture?.get("output_modalities") ?: item["output_modalities"] ?: item["outputModalities"]
    return (declared as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content?.lowercase() }.toSet()
}

fun nonStandardPath(base: String): Boolean = runCatching { URI(base).path.trimEnd('/') != "/v1" }.getOrDefault(false)

// A fixed one-pixel PNG. Never read the screen, gallery or conversation for a probe.
private const val PIXEL = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="

internal fun visionBody(
    api: String,
    model: String,
): String {
    val url = "data:image/png;base64,$PIXEL"
    val responses = api == ProviderSpec.API_RESPONSES
    val image =
        when (api) {
            ProviderSpec.API_ANTHROPIC ->
                """{"type":"image","source":{"type":"base64","media_type":"image/png","data":"$PIXEL"}}"""
            ProviderSpec.API_RESPONSES -> """{"type":"input_image","image_url":"$url"}"""
            else -> """{"type":"image_url","image_url":{"url":"$url"}}"""
        }
    val text = if (responses) "input_text" else "text"
    val field = if (responses) """"max_output_tokens":16,"input"""" else """"max_tokens":8,"messages""""
    val content = """[{"type":"$text","text":"Reply OK."},$image]"""
    return """{"model":${JsonPrimitive(model)},$field:[{"role":"user","content":$content}]}"""
}
