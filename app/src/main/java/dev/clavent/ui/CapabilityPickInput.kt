package dev.clavent.ui

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.ProviderSpec
import dev.clavent.keepalive.modelsForCapability
import dev.clavent.keepalive.needsChatApi
import dev.clavent.voice.speechPresets
import java.net.URI

/*
 * Stitch 53: the capability picks are made in the shared sheet now; this file keeps the facts
 * that sheet and the capability rows need — which providers/models a capability may use, how a
 * probe result reads, and each capability's title/desc/local-path words.
 */

/** Whether [pick] may run its capability today: a chat provider, keyed when it needs one, offering the model. */
internal fun isCapabilityUsable(
    app: ClaventApp,
    capability: Capability,
    pick: CapabilityPick,
): Boolean {
    val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == pick.provider } ?: return false
    val usable =
        (spec.api == ProviderSpec.API_CHAT || !capability.needsChatApi()) &&
            (!spec.requiresKey || app.dshProviders.hasKey(spec.id)) &&
            offersCapabilityModel(spec, capability, pick.model, app.dshProviders.modelsForCapability(spec, capability))
    return usable
}

/**
 * Whether [spec] serves [model] for [capability]: a model it lists, or the capability default name
 * (whisper-1, tts-1, text-embedding-3-small, gpt-image-1), which only OpenAI itself answers to.
 */
internal fun offersCapabilityModel(
    spec: ProviderSpec,
    capability: Capability,
    model: String,
    listed: List<String>,
): Boolean =
    model in listed || (model == capability.defaultModel && spec.isOpenAiHost()) ||
        (capability == Capability.TEXT_TO_SPEECH && model in speechPresets(spec.baseUrl))

private fun ProviderSpec.isOpenAiHost(): Boolean = runCatching { URI(baseUrl.trim()).host }.getOrNull()?.lowercase() == OPENAI_HOST

private const val OPENAI_HOST = "api.openai.com"

/** The models [spec] offers a capability: its listed models, plus the capability's default when usable. */
internal fun capabilityModels(
    app: ClaventApp,
    capability: Capability,
    spec: ProviderSpec?,
): List<String> {
    if (spec == null) return listOf(capability.defaultModel)
    val listed = app.dshProviders.modelsForCapability(spec, capability)
    val pick = CapabilityPick(spec.id, capability.defaultModel)
    val named = if (isCapabilityUsable(app, capability, pick)) listOf(capability.defaultModel) else emptyList()
    val voices = if (capability == Capability.TEXT_TO_SPEECH) speechPresets(spec.baseUrl) else emptyList()
    return (voices + named + listed).distinct()
}

/** The probe result as a line: ✓/✗ plus the short reason (never a key). */
internal fun capabilityTestText(
    app: ClaventApp,
    result: CapabilityResult<*>,
): String =
    when (result) {
        is CapabilityResult.Ok -> app.getString(R.string.capability_test_ok, result.latencyMs)
        is CapabilityResult.Failed -> capabilityFailureText(app, result)
    }

private fun capabilityFailureText(
    app: ClaventApp,
    failed: CapabilityResult.Failed,
): String =
    when (failed.kind) {
        CapabilityFailure.AUTH -> app.getString(R.string.role_test_fail_auth)
        CapabilityFailure.QUOTA -> app.getString(R.string.role_test_fail_quota)
        CapabilityFailure.TIMEOUT -> app.getString(R.string.role_test_fail_timeout)
        CapabilityFailure.NETWORK -> app.getString(R.string.role_test_fail_network)
        CapabilityFailure.INVALID_RESPONSE -> app.getString(R.string.role_test_fail_invalid)
        CapabilityFailure.UNSUPPORTED -> app.getString(R.string.role_test_fail_http)
        CapabilityFailure.HTTP -> {
            val label = app.getString(R.string.role_test_fail_http)
            failed.code?.let { code -> app.getString(R.string.model_error_code, label, code) } ?: label
        }
    }

internal fun capabilityTitleRes(capability: Capability): Int =
    when (capability) {
        Capability.SPEECH_TO_TEXT -> R.string.capability_stt_title
        Capability.TEXT_TO_SPEECH -> R.string.capability_tts_title
        Capability.EMBEDDING -> R.string.capability_embedding_title
        Capability.IMAGE -> R.string.capability_image_title
        Capability.VIDEO -> R.string.capability_video_title
    }

internal fun capabilityDescRes(capability: Capability): Int =
    when (capability) {
        Capability.SPEECH_TO_TEXT -> R.string.capability_stt_desc
        Capability.TEXT_TO_SPEECH -> R.string.capability_tts_desc
        Capability.EMBEDDING -> R.string.capability_embedding_desc
        Capability.IMAGE -> R.string.capability_image_desc
        Capability.VIDEO -> R.string.capability_video_desc
    }

/** The provider id of the on-phone path in a capability pick (no provider). */
internal const val LOCAL_PROVIDER_CONST = ""
