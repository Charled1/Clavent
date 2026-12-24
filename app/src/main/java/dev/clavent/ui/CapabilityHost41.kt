package dev.clavent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ProviderSpec
import dev.clavent.keepalive.modelsForCapability
import dev.clavent.settings.Profiles
import dev.clavent.ui.settings.LocalSettingsNav
import kotlinx.coroutines.launch

internal fun profilePicker(
    feature: ModelFeature,
    groups: List<ModelPickerGroupUi>,
    definitions: List<ProviderSpec>,
    profiles: Profiles,
): ProfilePicker {
    val models =
        groups.flatMap { group ->
            val spec = definitions.find { it.id == group.providerId }
            if (spec == null) emptyList() else group.models.map { spec.profileModel(it, profiles) }
        }
    return ProfilePicker(feature, models)
}

internal fun assignedRoutes(
    primary: DshRoute,
    vision: DshRoute?,
    picks: CapabilityPicks,
    usable: (Capability, CapabilityPick) -> Boolean,
): Map<ModelFeature, DshRoute> =
    buildMap {
        put(ModelFeature.CHAT, primary)
        vision?.let { put(ModelFeature.VISION, it) }
        assignedFeatures.forEach { feature ->
            val capability = feature.capability ?: return@forEach
            // A pick the provider no longer offers runs on the phone, so the card says so too.
            val pick = picks.pick(capability)?.takeIf { usable(capability, it) } ?: return@forEach
            put(feature, DshRoute(pick.provider, pick.model))
        }
    }

@Composable
internal fun CapabilityHost41(
    app: ClaventApp,
    definitions: List<ProviderSpec>,
    profiles: Profiles,
    assigned: Map<ModelFeature, DshRoute>,
    open: (PickerTarget) -> Unit,
) {
    val nav = LocalSettingsNav.current
    val scope = rememberCoroutineScope()
    val route = nav.profile
    val available = definitions.filter { backupProviderAvailable(app, definitions, it.id) }
    val models =
        remember(available, profiles) {
            available.flatMap { spec ->
                (app.dshProviders.modelsForCapability(spec, Capability.IMAGE) + app.dshProviders.modelsForCapability(spec, Capability.VIDEO))
                    .distinct()
                    .map { spec.profileModel(it, profiles) }
            }
        }
    val account = DshRoute.DEFAULT.provider to app.getString(R.string.dsh_account)
    val names = definitions.associate { it.id to it.displayName } + account
    var busy by remember { mutableStateOf(false) }
    var message by remember(route) { mutableStateOf<String?>(null) }
    val actions =
        ProfileActions(
            back = { nav.back() },
            scan = {
                scope.launch {
                    busy = true
                    message = null
                    val specs = available.filter { route == null || it.id == route.provider }
                    message = app.rescanProfiles(specs, route)
                    busy = false
                }
            },
            probe = { candidate, feature ->
                val test = if (feature == ModelFeature.CHAT && route == null) ModelFeature.TOOLS else feature
                app.probeProfile(scope, candidate, test) { running, line ->
                    busy = running
                    message = line
                }
            },
            pick = open,
            detail = { nav.openCapabilities(it) },
            apply = {
                app.applyRecommendations(recommendations(models))
                message = app.getString(R.string.profile_applied)
            },
            override = { feature, flag ->
                if (route != null) {
                    app.dshProviders.profiles.update(route.provider, route.model) { current ->
                        val old = current.overrides
                        val flags = if (flag == null) old - feature else old + (feature to flag)
                        current.copy(overrides = flags)
                    }
                }
            },
        )
    val spec = available.find { it.id == route?.provider }
    if (route != null && spec != null) {
        ModelProfile41Content(spec.profileModel(route.model, profiles), actions, busy, message)
    } else {
        Capabilities41Content(CapabilityPage41(models, assigned, names, busy, message), actions)
    }
}
