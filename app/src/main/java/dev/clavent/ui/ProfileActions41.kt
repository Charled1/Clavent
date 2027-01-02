package dev.clavent.ui

import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestFailure
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.RoleToolTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun ClaventApp.applyRecommendations(picks: Map<PickerTarget, DshRoute>) {
    picks.forEach { (target, route) ->
        when (target) {
            PickerTarget.Main -> {
                settings.setDshProvider(route.provider)
                settings.setDshModel(route.model)
            }
            PickerTarget.Light -> settings.setLightRoute(route)
            PickerTarget.Vision -> settings.setVisionRoute(route)
            PickerTarget.Helpers -> settings.setSubagentRoute(route)
            is PickerTarget.CapabilityKind ->
                settings.setCapabilityPick(target.capability, CapabilityPick(route.provider, route.model))
            is PickerTarget.Backup -> Unit
        }
    }
}

internal fun ClaventApp.probeProfile(
    scope: CoroutineScope,
    route: DshRoute,
    feature: ModelFeature,
    report: (Boolean, String?) -> Unit,
) {
    val spec = dshProviders.catalog().definitions().firstOrNull { it.id == route.provider }
    val capability = feature.capability
    when {
        spec == null -> report(false, getString(R.string.model_gone))
        capability != null -> testCapability(this, capability, CapabilityPick(spec.id, route.model), scope, report)
        else -> {
            report(true, null)
            scope.launch {
                val key = dshProviders.key(spec.id)
                val line =
                    if (feature == ModelFeature.TOOLS) {
                        testTools(spec, route.model, key)
                    } else {
                        testInput(spec, route.model, key, feature)
                    }
                report(false, line)
            }
        }
    }
}

private suspend fun ClaventApp.testTools(
    spec: ProviderSpec,
    model: String,
    key: String?,
): String {
    val result = RoleToolTest.test(spec, model, key)
    val flags =
        when {
            result is RoleTestResult.Passed -> mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true)
            result is RoleTestResult.Failed && result.kind == RoleTestFailure.NO_TOOL_SUPPORT ->
                mapOf(ModelFeature.TOOLS to false)
            else -> emptyMap()
        }
    if (flags.isNotEmpty()) dshProviders.profiles.update(spec.id, model) { it.copy(probes = it.probes + flags) }
    return roleTestText(this, result)
}

private suspend fun ClaventApp.testInput(
    spec: ProviderSpec,
    model: String,
    key: String?,
    feature: ModelFeature,
): String {
    val discovery = ModelDiscovery()
    val result =
        if (feature == ModelFeature.VISION) discovery.testVision(spec, model, key) else discovery.test(spec, model, key)
    return when {
        result is ModelCheckResult.Failed && feature == ModelFeature.VISION && result.unsupported() -> {
            dshProviders.profiles.update(spec.id, model) { it.copy(probes = it.probes + (feature to false)) }
            getString(R.string.profile_lacks, model, getString(feature.titleRes()))
        }
        result is ModelCheckResult.Failed -> modelFailureText(this, result)
        result is ModelCheckResult.Tested && feature != ModelFeature.REASONING -> {
            dshProviders.profiles.update(spec.id, model) { it.copy(probes = it.probes + (feature to true)) }
            getString(R.string.model_test_ok, result.latencyMs)
        }
        else -> getString(R.string.profile_connection)
    }
}

internal suspend fun ClaventApp.rescanProfiles(
    providers: List<ProviderSpec>,
    route: DshRoute?,
): String? {
    val discovery = ModelDiscovery()
    var failures = 0
    var missing = false
    providers.forEach { spec ->
        val result = discovery.fetch(spec, dshProviders.key(spec.id))
        if (result is ModelCheckResult.Fetched) {
            dshProviders.profiles.scanned(spec.id, result.profiles)
            dshProviders.saveModels(spec.id, result.models, result.visionByModel)
            if (route != null && route.model !in result.profiles) missing = true
        } else {
            failures++
        }
    }
    return when {
        failures > 0 -> resources.getQuantityString(R.plurals.profile_failed, failures, failures)
        missing -> getString(R.string.profile_unlisted)
        else -> null
    }
}
