// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/provider/Providers.kt (provider model)
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
@file:Suppress("ktlint:standard:filename")

package dev.clavent.engine

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import java.net.URI
import java.util.Locale

/** Model-specific limits carried across the engine process boundary without the full profile. */
@Serializable
data class ModelLimits(
    val context: Int? = null,
    val output: Int? = null,
)

/** One model provider as the engine sees it. [api] is an llm-service-lite interface id. */
@Serializable
data class Provider(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val api: String,
    val models: List<String>,
    val hasKey: Boolean,
    /** False for an open/local endpoint that needs no API key. */
    val requiresKey: Boolean = true,
    /** Whether the selected model accepts image inputs. */
    val vision: Boolean = false,
    val visionByModel: Map<String, Boolean> = emptyMap(),
    val limitsByModel: Map<String, ModelLimits> = emptyMap(),
)

/** A provider definition stored in Settings; the key value itself is never serialized here. */
@Serializable
data class ProviderSpec(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val api: String,
    val models: List<String>,
    val requiresKey: Boolean = true,
    val vision: Boolean = false,
    val visionByModel: Map<String, Boolean> = emptyMap(),
) {
    fun isValid(): Boolean =
        ID.matches(id) && displayName.isNotBlank() && models.isNotEmpty() && models.all { it.isNotBlank() } &&
            api in setOf(API_CHAT, API_RESPONSES, API_ANTHROPIC) &&
            runCatching {
                val uri = URI(baseUrl.trim())
                uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank()
            }.getOrDefault(false)

    companion object {
        const val API_CHAT = "openai-chat-completions"
        const val API_RESPONSES = "openai-responses"
        const val API_ANTHROPIC = "anthropic-messages"
        val ID = Regex("[a-z0-9][a-z0-9_-]{0,47}")
    }
}

/** Built-ins plus user-defined providers; secret values stay in [ProviderSecrets], never in the patch layer. */
class ProviderCatalog(
    private val secrets: ProviderSecrets,
    private val custom: List<ProviderSpec>,
    private val modelOverrides: Map<String, List<String>> = emptyMap(),
    private val visionOverrides: Map<String, Map<String, Boolean>> = emptyMap(),
) {
    fun definitions(): List<ProviderSpec> =
        (BUILT_IN + custom.filter(ProviderSpec::isValid))
            .associateBy { it.id }
            .values
            .map { spec ->
                spec.copy(
                    models = modelOverrides[spec.id]?.takeIf(List<String>::isNotEmpty) ?: spec.models,
                    visionByModel = visionOverrides[spec.id] ?: spec.visionByModel,
                )
            }

    fun engineProviders(): List<Provider> =
        definitions().map { spec ->
            Provider(
                id = spec.id,
                displayName = spec.displayName,
                baseUrl = spec.baseUrl,
                api = spec.api,
                models = spec.models,
                hasKey = secrets.get(keyName(spec.id))?.isNotBlank() == true,
                requiresKey = spec.requiresKey,
                vision = spec.vision,
                visionByModel = spec.visionByModel,
            )
        }

    fun keys(): Map<String, String> =
        definitions()
            .mapNotNull { spec -> secrets.get(keyName(spec.id))?.takeIf(String::isNotBlank)?.let { spec.id to it } }
            .toMap()

    companion object {
        val BUILT_IN =
            listOf(
                ProviderSpec(
                    "deepseek-api",
                    "DeepSeek API",
                    "https://api.deepseek.com/v1",
                    ProviderSpec.API_CHAT,
                    listOf("deepseek-chat", "deepseek-reasoner"),
                ),
                ProviderSpec(
                    "openai",
                    "OpenAI API",
                    "https://api.openai.com/v1",
                    ProviderSpec.API_CHAT,
                    listOf("gpt-4.1", "gpt-4.1-mini"),
                    vision = true,
                ),
                ProviderSpec(
                    "anthropic",
                    "Anthropic API",
                    "https://api.anthropic.com/v1",
                    ProviderSpec.API_ANTHROPIC,
                    listOf("claude-sonnet-4-5", "claude-haiku-4-5"),
                    vision = true,
                ),
            )

        fun keyName(id: String): String = "provider_key_" + id.uppercase(Locale.ROOT).map { if (it.isLetterOrDigit()) it else '_' }.joinToString("")
    }
}
