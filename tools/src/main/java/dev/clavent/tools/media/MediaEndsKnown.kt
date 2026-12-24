package dev.clavent.tools.media

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * The picture and video addresses the app already knows, read from the providers' own pages on 2026-12-24
 * (ADR-0114). One the agent saved for the same model comes first, so a provider that changes its address
 * needs no new version of the app.
 */
object MediaEndsKnown {
    /** The end for [model] of [provider], or null when its address has to be learned. */
    fun find(
        provider: MediaProvider,
        kind: String,
        model: String,
    ): MediaEnd? = of(provider).firstOrNull { it.serves(provider.id, kind, model) }

    /** Models that make [kind] here but that the provider's own model list may leave out (NVIDIA lists only chat ones). */
    fun models(
        baseUrl: String,
        kind: String,
    ): List<String> =
        of(MediaProvider(id = "", displayName = "", baseUrl = baseUrl, api = "", models = emptyList(), key = null))
            .filter { it.kind == kind && NVIDIA_SITE == siteOfBase(baseUrl) }
            .flatMap { it.models }

    private fun of(provider: MediaProvider): List<MediaEnd> {
        val host = hostOf(provider.baseUrl) ?: return emptyList()
        return when {
            siteOfBase(provider.baseUrl) == NVIDIA_SITE -> nvidia(provider.id)
            host == "opencode.ai" -> openCode(provider.id)
            host == "api.x.ai" || host == "api.grok.com" -> grok(provider.id, "https://$host/v1")
            host == "generativelanguage.googleapis.com" -> google(provider.id)
            else -> emptyList()
        }
    }

    private fun siteOfBase(baseUrl: String): String? = hostOf(baseUrl)?.split('.')?.takeLast(2)?.joinToString(".")

    private fun nvidia(id: String): List<MediaEnd> {
        val size = """"width":1024,"height":1024,"seed":0"""

        fun flux(
            model: String,
            body: String,
        ) = MediaEnd(
            provider = id,
            kind = MediaProviderHealth.KIND_IMAGE,
            models = listOf("black-forest-labs/$model"),
            url = "https://ai.api.nvidia.com/v1/genai/{model}",
            body = json(body),
            result = "artifacts.0.base64",
            source = "https://docs.api.nvidia.com/nim/reference/visual-models-apis",
        )
        val quick = """{"prompt":"{prompt}",$size,"steps":4}"""
        return listOf(
            flux("flux.2-klein-4b", quick),
            flux("flux.1-schnell", quick),
            flux("flux.1-dev", """{"prompt":"{prompt}","mode":"base","cfg_scale":3.5,$size,"steps":50}"""),
        )
    }

    private fun openCode(id: String): List<MediaEnd> {
        val root = "https://opencode.ai/inference"

        fun image(
            models: String,
            path: String,
            body: String = """{"model":"{model}","prompt":"{prompt}"}""",
            result: String = ROWS,
        ) = MediaEnd(id, MediaProviderHealth.KIND_IMAGE, listOf(models), "$root/$path", json(body), result, source = "https://opencode.ai/docs/zen/")
        return listOf(
            image("gpt-image-*", "openai/v1/images/generations", """{"model":"{model}","prompt":"{prompt}","size":"1024x1024"}"""),
            image(
                "gemini-nano-banana-*",
                "google/v1beta/models/{model}:generateContent",
                """{"contents":[{"parts":[{"text":"{prompt}"}]}]}""",
                "candidates.*.content.parts.*.inlineData.data",
            ),
            image("seedream-*", "openrouter/api/v1/images"),
            image("minimax-h3-image", "minimax/v1/images/generations"),
        ) + grok(id, "$root/xai/v1")
    }

    private fun grok(
        id: String,
        root: String,
    ): List<MediaEnd> {
        val source = "https://docs.grok.com/docs/guides/"
        return listOf(
            MediaEnd(
                provider = id,
                kind = MediaProviderHealth.KIND_IMAGE,
                models = listOf("grok-imagine-image*"),
                url = "$root/images/generations",
                body = json("""{"model":"{model}","prompt":"{prompt}"}"""),
                result = ROWS,
                source = source + "image-generations",
            ),
            MediaEnd(
                provider = id,
                kind = MediaProviderHealth.KIND_VIDEO,
                models = listOf("grok-imagine-video*"),
                url = "$root/videos/generations",
                body = json("""{"model":"{model}","prompt":"{prompt}","duration":"{seconds}"}"""),
                result = "video.url",
                job = MediaEndJob(id = "request_id", url = "$root/videos/{id}", state = "status"),
                source = source + "video-generations",
            ),
        )
    }

    private fun google(id: String): List<MediaEnd> =
        listOf(
            MediaEnd(
                provider = id,
                kind = MediaProviderHealth.KIND_IMAGE,
                models = listOf("gemini-nano-banana-*"),
                url = "https://generativelanguage.googleapis.com/v1beta/interactions",
                body = json("""{"model":"{model}","input":[{"type":"text","text":"{prompt}"}]}"""),
                result = "steps.*.content.*.data",
                keyHeader = "x-goog-api-key",
                headers = mapOf("Api-Revision" to "2026-05-20"),
                source = "https://aistudio.google.com/docs/image-generation",
            ),
        )

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    private const val NVIDIA_SITE = "nvidia.com"

    /** The OpenAI shape most of them answer with. */
    private const val ROWS = "data.0.b64_json|data.0.url"
}
