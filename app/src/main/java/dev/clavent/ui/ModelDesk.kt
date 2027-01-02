package dev.clavent.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.CapabilityPicks
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.RoleToolTest
import dev.clavent.engine.Support
import dev.clavent.engine.TurnOutcome
import dev.clavent.engine.routeKey
import dev.clavent.keepalive.modelsForCapability
import dev.clavent.keepalive.needsChatApi
import dev.clavent.settings.Profiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Who does what as the settings stand: read once per drawing, so everything on the page speaks of the same moment. */
internal class ModelsNow(
    val definitions: List<ProviderSpec>,
    val profiles: Profiles,
    val main: DshRoute,
    val light: DshRoute?,
    val vision: DshRoute?,
    val backups: List<DshRoute>,
    val picks: CapabilityPicks,
    val helpers: DshRoute? = null,
) {
    fun spec(id: String): ProviderSpec? = definitions.firstOrNull { it.id == id }

    fun profileOf(route: DshRoute): ProfileModel? = spec(route.provider)?.profileModel(route.model, profiles)

    /** Who does [target] now. A pick its service no longer offers runs on the phone, so it counts as nobody. */
    fun holder(
        target: PickerTarget,
        usable: (Capability, CapabilityPick) -> Boolean,
    ): DshRoute? =
        when (target) {
            PickerTarget.Main -> main
            PickerTarget.Light -> light
            PickerTarget.Vision -> vision
            PickerTarget.Helpers -> helpers
            is PickerTarget.Backup -> backups.getOrNull(target.slot)
            is PickerTarget.CapabilityKind -> picks.pick(target.capability)?.takeIf { usable(target.capability, it) }?.let { DshRoute(it.provider, it.model) }
        }
}

/** Every change the model pages make: choosing, testing, fetching. What it is busy with and what it last found stand here. */
internal class ModelDesk(
    private val app: ClaventApp,
    private val scope: CoroutineScope,
) {
    private val discovery = ModelDiscovery()

    /** The question that is open, the model whose line stands open in it, and what its test said. */
    var asking by mutableStateOf<PickerTarget?>(null)
        private set
    var open by mutableStateOf<DshRoute?>(null)
        private set
    var testing by mutableStateOf(false)
        private set
    var testLine by mutableStateOf<String?>(null)
        private set

    /** The model whose own page is open. */
    var about by mutableStateOf<DshRoute?>(null)

    var busyProviders by mutableStateOf<Set<String>>(emptySet())
        private set
    var providerLines by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var roleLines by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var capabilityLines by mutableStateOf<Map<Capability, String>>(emptyMap())
        private set
    var capabilityTesting by mutableStateOf<Set<Capability>>(emptySet())
        private set
    var scanning by mutableStateOf(false)
        private set
    var scanLine by mutableStateOf<String?>(null)
        private set

    fun ask(target: PickerTarget) {
        asking = target
        lookAt(null)
    }

    fun close() {
        asking = null
        lookAt(null)
    }

    fun lookAt(route: DshRoute?) {
        open = route
        testing = false
        testLine = null
    }

    fun write(route: DshRoute) {
        app.settings.setDshProvider(route.provider)
        app.settings.setDshModel(route.model)
    }

    fun choice(now: ModelsNow): ModelChoiceUi? {
        val target = asking ?: return null
        val feature = target.feature()?.takeIf { it != ModelFeature.CHAT }
        val pending = open
        val taken = target is PickerTarget.Backup && pending != null && backupAfterPick(now.main, now.backups, target.slot, pending) == null
        val sees = pending?.takeIf { target == PickerTarget.Vision }?.let(now::profileOf)?.finding(ModelFeature.VISION)?.state
        val warning =
            when {
                taken -> R.string.mc_taken
                sees == Support.NO -> R.string.role_vision_not_marked
                sees == Support.UNKNOWN -> R.string.role_vision_unknown
                else -> null
            }
        return ModelChoiceUi(
            target = target,
            now = holder(target, now),
            sections = choiceSections(groups(target, now), feature, recentRoutes(now.main, now.light, now.vision, now.backups, now.picks), now::profileOf),
            open = pending,
            testing = testing,
            testLine = testLine,
            warning = warning?.let(app::getString),
            canUse = !taken,
        )
    }

    private fun holder(
        target: PickerTarget,
        now: ModelsNow,
    ): DshRoute? = now.holder(target) { kind, pick -> isCapabilityUsable(app, kind, pick) }

    private fun groups(
        target: PickerTarget,
        now: ModelsNow,
    ): List<ModelPickerGroupUi> {
        val usable = now.definitions.filter { backupProviderAvailable(app, now.definitions, it.id) }
        if (target is PickerTarget.CapabilityKind) {
            return usable.filter { it.api == ProviderSpec.API_CHAT || !target.capability.needsChatApi() }
                .map { ModelPickerGroupUi(it.id, it.displayName, capabilityModels(app, target.capability, it)) }
        }
        return usable.map { ModelPickerGroupUi(it.id, it.displayName, app.dshProviders.modelsFor(it).distinct()) }
    }

    fun use(now: ModelsNow) {
        val target = asking ?: return
        val route = open ?: return
        when (target) {
            PickerTarget.Main -> write(route)
            PickerTarget.Light -> {
                app.settings.setLightRoute(route)
                testRole(route) { _, line -> roleSaid(route, line) }
            }
            PickerTarget.Helpers -> {
                app.settings.setSubagentRoute(route)
                testRole(route) { _, line -> roleSaid(route, line) }
            }
            PickerTarget.Vision -> {
                app.settings.setVisionRoute(route)
                if (now.profileOf(route)?.finding(ModelFeature.VISION)?.state == Support.UNKNOWN) {
                    app.probeProfile(scope, route, ModelFeature.VISION) { _, line -> roleSaid(route, line) }
                }
            }
            is PickerTarget.Backup -> app.settings.setBackupRoutes(backupAfterPick(now.main, now.backups, target.slot, route) ?: return)
            is PickerTarget.CapabilityKind -> give(target.capability, CapabilityPick(route.provider, route.model))
        }
        close()
    }

    private fun give(
        capability: Capability,
        pick: CapabilityPick,
    ) {
        app.settings.setCapabilityPick(capability, pick)
        testCapability(app, capability, pick, scope) { running, line ->
            capabilityTesting = if (running) capabilityTesting + capability else capabilityTesting - capability
            capabilityLines = if (line == null) capabilityLines - capability else capabilityLines + (capability to line)
        }
    }

    private fun roleSaid(
        route: DshRoute,
        line: String?,
    ) {
        if (line != null) roleLines = roleLines + (routeKey(route) to line)
    }

    /** Nobody is chosen for it any more: the main model or the phone does it. */
    fun nobody() {
        when (val target = asking) {
            PickerTarget.Light -> app.settings.setLightRoute(null)
            PickerTarget.Vision -> app.settings.setVisionRoute(null)
            PickerTarget.Helpers -> {
                app.settings.setSubagentRoute(null)
            }
            is PickerTarget.CapabilityKind -> {
                app.settings.setCapabilityPick(target.capability, null)
                capabilityLines = capabilityLines - target.capability
            }
            else -> return
        }
        close()
    }

    /** Tries the open model at the work it is asked for. An answer that comes after the user moved on is not shown. */
    fun test() {
        val target = asking ?: return
        val route = open ?: return
        val report = { running: Boolean, line: String? ->
            if (open == route && asking == target) {
                testing = running
                testLine = line
            }
        }
        val feature = target.feature()?.takeIf { it != ModelFeature.CHAT }
        if (feature == null) testRole(route, report) else app.probeProfile(scope, route, feature, report)
    }

    /** Whether [route] answers and can use tools; what it shows is kept in its profile and in how the model has been doing. */
    private fun testRole(
        route: DshRoute,
        report: (Boolean, String?) -> Unit,
    ) {
        val spec = app.dshProviders.catalog().definitions().firstOrNull { it.id == route.provider }
        if (spec == null) {
            report(false, app.getString(R.string.model_gone))
            return
        }
        report(true, null)
        scope.launch {
            val result = RoleToolTest.test(spec, route.model, app.dshProviders.key(spec.id))
            val passed = result is RoleTestResult.Passed
            val text = roleTestText(app, result)
            if (passed) {
                app.dshProviders.profiles.update(spec.id, route.model) {
                    it.copy(probes = it.probes + mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true))
                }
            }
            app.modelOutcomes.record(TurnOutcome(routeKey(route), passed, text.takeUnless { passed }))
            report(false, text)
        }
    }

    /** Asks [spec] for its models, or with [fetchModels] off whether it answers at all. */
    fun check(
        spec: ProviderSpec,
        fetchModels: Boolean,
    ) {
        if (spec.id in busyProviders) return
        busyProviders = busyProviders + spec.id
        scope.launch {
            val key = app.dshProviders.key(spec.id)
            val main = DshRoute(app.settings.dshProvider.value, app.settings.dshModel.value)
            val tested = if (main.provider == spec.id) main.model else app.dshProviders.modelsFor(spec).first()
            val result = if (fetchModels) discovery.fetch(spec, key) else discovery.test(spec, tested, key)
            val message =
                when (result) {
                    is ModelCheckResult.Fetched -> {
                        app.dshProviders.profiles.scanned(spec.id, result.profiles)
                        app.dshProviders.saveModels(spec.id, result.models, result.visionByModel)
                        if (result.models.isNotEmpty() && main.provider == spec.id && main.model !in result.models) {
                            app.settings.setDshModel(result.models.first())
                        }
                        app.resources.getQuantityString(R.plurals.models_found, result.models.size, result.models.size)
                    }
                    is ModelCheckResult.Tested -> app.getString(R.string.model_test_ok, result.latencyMs)
                    is ModelCheckResult.Failed -> modelFailureText(app, result)
                }
            providerLines = providerLines + (spec.id to message)
            if (!fetchModels) {
                app.modelOutcomes.record(
                    TurnOutcome("${spec.id}/$tested", result is ModelCheckResult.Tested, message.takeIf { result is ModelCheckResult.Failed }),
                )
            }
            busyProviders = busyProviders - spec.id
        }
    }

    /** Asks the services again what their models can do: all of them, or only the one of [route]. */
    fun scan(
        now: ModelsNow,
        route: DshRoute? = null,
    ) {
        if (scanning) return
        scanning = true
        scanLine = null
        scope.launch {
            val specs = now.definitions.filter { backupProviderAvailable(app, now.definitions, it.id) && (route == null || it.id == route.provider) }
            scanLine = app.rescanProfiles(specs, route) ?: app.getString(R.string.mc_scanned)
            scanning = false
        }
    }

    /** Who would do each kind of work if it were up to what is known of the models; only what differs from now. */
    fun advice(now: ModelsNow): Map<PickerTarget, DshRoute> {
        val models =
            now.definitions.filter { backupProviderAvailable(app, now.definitions, it.id) }.flatMap { spec ->
                (app.dshProviders.modelsForCapability(spec, Capability.IMAGE) + app.dshProviders.modelsForCapability(spec, Capability.VIDEO))
                    .distinct()
                    .map { spec.profileModel(it, now.profiles) }
            }
        return recommendations(models).filter { (target, route) -> holder(target, now) != route }
    }

    fun follow(advice: Map<PickerTarget, DshRoute>) = app.applyRecommendations(advice)
}
