package dev.clavent.ui

import dev.clavent.R
import dev.clavent.engine.DshRoute
import dev.clavent.engine.Evidence
import dev.clavent.engine.Finding
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelProfile
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.Support
import dev.clavent.keepalive.needsChatApi
import dev.clavent.settings.Profiles

internal val assignedFeatures = ModelFeature.entries.filter { it != ModelFeature.REASONING && it != ModelFeature.TOOLS }

internal fun ModelFeature.titleRes(): Int =
    when (this) {
        ModelFeature.CHAT -> R.string.profile_chat
        ModelFeature.TOOLS -> R.string.profile_tools
        ModelFeature.VISION -> R.string.role_vision_title
        ModelFeature.EMBEDDING -> R.string.profile_embed
        ModelFeature.STT -> R.string.profile_stt
        ModelFeature.TTS -> R.string.profile_tts
        ModelFeature.IMAGE -> R.string.capability_image_title
        ModelFeature.VIDEO -> R.string.capability_video_title
        ModelFeature.REASONING -> R.string.profile_reason
    }

internal fun ModelFeature.roleRes() = if (this == ModelFeature.CHAT) R.string.profile_chat_tools else titleRes()

internal fun ModelFeature.target(): PickerTarget =
    when (this) {
        ModelFeature.CHAT -> PickerTarget.Main
        ModelFeature.VISION -> PickerTarget.Vision
        else -> PickerTarget.CapabilityKind(requireNotNull(capability))
    }

internal fun PickerTarget.feature(): ModelFeature? =
    when (this) {
        PickerTarget.Main, PickerTarget.Light, PickerTarget.Helpers -> ModelFeature.CHAT
        PickerTarget.Vision -> ModelFeature.VISION
        is PickerTarget.CapabilityKind -> ModelFeature.entries.first { it.capability == capability }
        is PickerTarget.Backup -> null
    }

internal data class ProfileModel(
    val route: DshRoute,
    val provider: String,
    val endpoint: String,
    val profile: ModelProfile,
    val chatApi: Boolean = true,
) {
    fun finding(feature: ModelFeature): Finding = profile.resolve(route.model, feature)

    fun fits(feature: ModelFeature): Finding {
        val result = finding(feature)
        if (feature != ModelFeature.CHAT || result.state == Support.NO) return result
        val tools = finding(ModelFeature.TOOLS)
        return when {
            tools.state != Support.YES -> tools
            result.state != Support.YES -> result
            else -> listOf(result, tools).minBy { it.rank() }
        }
    }
}

internal fun ProviderSpec.profileModel(
    model: String,
    profiles: Profiles,
): ProfileModel {
    val cached = profiles[id]?.get(model) ?: ModelProfile()
    val vision = visionByModel[model] ?: true.takeIf { this.vision }
    val profile =
        if (vision != null && ModelFeature.VISION !in cached.advertised) {
            cached.copy(advertised = cached.advertised + (ModelFeature.VISION to vision))
        } else {
            cached
        }
    return ProfileModel(DshRoute(id, model), displayName, baseUrl, profile, api == ProviderSpec.API_CHAT)
}

// Strongest evidence first, retaining provider and model order for ties.
private fun Finding.rank(): Int = listOf(Evidence.KNOWN_FAMILY, Evidence.PROVIDER, Evidence.LIVE_PROBE, Evidence.USER_OVERRIDE).indexOf(source)

private fun ModelFeature.takesPart(model: ProfileModel): Boolean = capability?.let { model.chatApi || !it.needsChatApi() } ?: !model.profile.specialist

internal fun profileSections(
    models: List<ProfileModel>,
    feature: ModelFeature,
): Map<Support, List<ProfileModel>> =
    models.filter { feature.takesPart(it) }
        .groupBy { it.fits(feature).state }
        .mapValues { (_, rows) -> rows.sortedByDescending { it.fits(feature).rank() } }

internal fun recommendations(models: List<ProfileModel>): Map<PickerTarget, DshRoute> =
    buildMap {
        assignedFeatures.forEach { feature ->
            val matches = profileSections(models, feature)[Support.YES].orEmpty()
            matches.firstOrNull()?.let { put(feature.target(), it.route) }
            if (feature == ModelFeature.CHAT && matches.isNotEmpty()) {
                val light = matches.firstOrNull { compactModel.containsMatchIn(it.route.model) } ?: matches.first()
                put(PickerTarget.Light, light.route)
            }
        }
    }

private val compactModel = Regex("""(?i)(mini|flash|lite|haiku|nano|small)""")
