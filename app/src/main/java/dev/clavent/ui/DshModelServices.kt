package dev.clavent.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.CapabilityPick
import dev.clavent.engine.DshRoute
import dev.clavent.engine.MAX_BACKUP_ROUTES
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ModelFeature
import dev.clavent.engine.ModelVision
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestFailure
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.RoleToolTest
import dev.clavent.engine.TurnOutcome
import dev.clavent.engine.cleanBackupRoutes
import dev.clavent.engine.of
import dev.clavent.engine.routeKey
import dev.clavent.keepalive.needsChatApi
import dev.clavent.tools.media.MediaEnd
import dev.clavent.tools.media.MediaEndStoreHolder
import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.ModelRow
import dev.clavent.ui.settings.ModelReadinessStatus
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate

/**
 * The model page's host: the engine's route, the DeepSeek account and the API-key services. It owns every setting,
 * restart, test and dialog; [ModelPage] and [ProviderPage] say how they stand and [ModelPickerSheet] takes every pick.
 * [inSetup] leaves out the ways to pages the first setup does not have.
 */
@Composable
fun DshModelServices(
    app: ClaventApp,
    resumed: Int,
    inSetup: Boolean = false,
) {
    val nav = dev.clavent.ui.settings.LocalSettingsNav.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val custom by app.dshProviders.custom.collectAsState()
    val modelOverrides by app.dshProviders.modelOverrides.collectAsState()
    val visionMetadata by app.dshProviders.vision.collectAsState()
    val profiles by app.dshProviders.profiles.all.collectAsState()
    val definitions =
        remember(custom, modelOverrides, visionMetadata, profiles) { app.dshProviders.catalog().definitions() }
    val provider by app.settings.dshProvider.collectAsState()
    val model by app.settings.dshModel.collectAsState()
    val effort by app.settings.dshEffort.collectAsState()
    val thinking by app.thinkLevels.all.collectAsState()
    val lightRoute by app.settings.lightRoute.collectAsState()
    val visionRoute by app.settings.visionRoute.collectAsState()
    val backups by app.settings.backupRoutes.collectAsState()
    val capabilityPicks by app.settings.capabilityPicks.collectAsState()
    val budgets by app.dshProviders.budgets.collectAsState()
    val work by produceState<List<ModelRow>?>(null, resumed) {
        value = withContext(Dispatchers.IO) { AgentReport.of(app.agentPerformance.work(), System.currentTimeMillis()).models }
    }
    var editingKey by remember { mutableStateOf<ProviderSpec?>(null) }
    var addingProvider by remember { mutableStateOf(false) }
    val discovery = remember { ModelDiscovery() }
    var busyProviders by remember { mutableStateOf<Set<String>>(emptySet()) }
    var providerStatus by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val detailId = nav.providerId
    var sheetTarget by remember { mutableStateOf<PickerTarget?>(null) }
    var sheetSession by remember { mutableIntStateOf(0) }
    var pendingProvider by remember { mutableStateOf("") }
    var pendingModel by remember { mutableStateOf("") }
    var pickerTestLine by remember { mutableStateOf<String?>(null) }
    var pickerTesting by remember { mutableStateOf(false) }
    var budgetExpanded by remember { mutableStateOf(false) }
    var roleTestLines by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var capabilityTestLines by remember { mutableStateOf<Map<Capability, String?>>(emptyMap()) }
    var capabilityTesting by remember { mutableStateOf<Set<Capability>>(emptySet()) }

    fun restartEngine() = app.dshEngine.stop()

    fun checkProvider(
        spec: ProviderSpec,
        fetchModels: Boolean,
    ) {
        if (spec.id in busyProviders) return
        scope.launch {
            busyProviders = busyProviders + spec.id
            val key = app.dshProviders.key(spec.id)
            val tested = if (provider == spec.id) model else app.dshProviders.modelsFor(spec).first()
            val result =
                if (fetchModels) {
                    discovery.fetch(spec, key)
                } else {
                    discovery.test(spec, tested, key)
                }
            val message =
                when (result) {
                    is ModelCheckResult.Fetched -> {
                        app.dshProviders.profiles.scanned(spec.id, result.profiles)
                        app.dshProviders.saveModels(spec.id, result.models, result.visionByModel)
                        if (result.models.isNotEmpty() && provider == spec.id && result.models.none { it == model }) {
                            app.settings.setDshModel(result.models.first())
                        }
                        context.resources.getQuantityString(R.plurals.models_found, result.models.size, result.models.size)
                    }
                    is ModelCheckResult.Tested -> context.getString(R.string.model_test_ok, result.latencyMs)
                    is ModelCheckResult.Failed -> modelFailureText(context, result)
                }
            providerStatus = providerStatus + (spec.id to message)
            if (!fetchModels) {
                app.modelOutcomes.record(
                    dev.clavent.engine.TurnOutcome(
                        "${spec.id}/$tested",
                        result is ModelCheckResult.Tested,
                        message.takeIf { result is ModelCheckResult.Failed },
                    ),
                )
            }
            busyProviders = busyProviders - spec.id
            if (result is ModelCheckResult.Fetched || result is ModelCheckResult.Tested) restartEngine()
        }
    }

    val noKeyText = stringResource(R.string.dsh_no_key)
    val busyText = stringResource(R.string.model_fetching)
    val accountName = stringResource(R.string.dsh_account)
    val customIds = custom.map { it.id }.toSet()
    val primary = DshRoute(provider, model)
    val shownBackups = cleanBackupRoutes(primary, backups)
    val subtitleOf = backupSubtitleOf(definitions, accountName)

    fun modelsText(count: Int): String = context.resources.getQuantityString(R.plurals.model_services_models_count, count, count)

    val usageByProvider =
        remember(budgets, definitions) {
            (definitions.map { it.id } + DshRoute.DEFAULT.provider + budgets.keys).distinct().associateWith { id ->
                app.usage.dayProvider(LocalDate.now(), id)
            }
        }

    fun limitOf(id: String): ProviderBudgetRowUi? {
        val budget = app.dshProviders.budget(id)
        val (requests, tokensUsed) = usageByProvider[id] ?: (0 to 0L)
        return dailyBudgetRow(budget.dailyTokens, budget.dailyRequests, tokensUsed, requests)
    }

    fun withLimit(row: ProviderRowUi): ProviderRowUi {
        val limit = limitOf(row.id) ?: return row
        return row.copy(limit = budgetUsageText(context.resources, limit), near = limit.tone != BudgetTone.OK)
    }

    fun providerRowFor(spec: ProviderSpec): ProviderRowUi {
        val needsKey = providerNeedsKey(spec.requiresKey, app.dshProviders.hasKey(spec.id))
        val status =
            when {
                needsKey -> noKeyText
                spec.id in busyProviders -> busyText
                else -> modelsText(app.dshProviders.modelsFor(spec).size)
            }
        return withLimit(ProviderRowUi(spec.id, spec.displayName, status, needsKey, limit = null))
    }

    val providerRows =
        listOf(withLimit(ProviderRowUi(DshRoute.DEFAULT.provider, accountName, modelsText(1), needsKey = false, limit = null))) +
            definitions.map(::providerRowFor)

    fun runRoleTest(route: DshRoute) {
        val key = routeKey(route)
        if (route.provider == DshRoute.DEFAULT.provider) {
            roleTestLines = roleTestLines + (key to context.getString(R.string.role_test_account))
            return
        }
        val spec = definitions.firstOrNull { it.id == route.provider } ?: return
        scope.launch {
            val result = RoleToolTest.test(spec, route.model, app.dshProviders.key(spec.id))
            val text = roleTestText(context, result)
            if (result is RoleTestResult.Passed) {
                app.dshProviders.profiles.update(spec.id, route.model) {
                    it.copy(probes = it.probes + mapOf(ModelFeature.CHAT to true, ModelFeature.TOOLS to true))
                }
            }
            roleTestLines = roleTestLines + (key to text)
            val failedText = text.takeIf { result is RoleTestResult.Failed }
            app.modelOutcomes.record(TurnOutcome(key, result is RoleTestResult.Passed, failedText))
        }
    }

    fun sheetGroups(target: PickerTarget): List<ModelPickerGroupUi> {
        val capability = (target as? PickerTarget.CapabilityKind)?.capability
        if (capability != null) {
            val local =
                ModelPickerGroupUi(
                    providerId = LOCAL_PROVIDER_CONST,
                    title = context.getString(R.string.capability_local),
                    visionCapable = false,
                    models = listOf(capability.defaultModel),
                )
            val remote =
                definitions.filter { spec ->
                    (spec.api == ProviderSpec.API_CHAT || !capability.needsChatApi()) && backupProviderAvailable(app, definitions, spec.id)
                }.map { spec ->
                    ModelPickerGroupUi(
                        providerId = spec.id,
                        title = spec.displayName,
                        visionCapable = spec.vision,
                        models = capabilityModels(app, capability, spec),
                    )
                }
            return listOf(local) + remote
        }
        return pickerGroups(
            definitions = definitions,
            accountLabel = accountName,
            accountModel = DshRoute.DEFAULT.model,
            include = { spec -> backupProviderAvailable(app, definitions, spec.id) },
            modelsOf = { spec -> app.dshProviders.modelsFor(spec) },
        )
    }

    fun initialPick(target: PickerTarget): Pair<String, String> {
        val route =
            when (target) {
                PickerTarget.Main -> primary
                PickerTarget.Light -> lightRoute ?: primary
                PickerTarget.Vision -> visionRoute ?: primary
                is PickerTarget.Backup ->
                    shownBackups.getOrNull(target.slot)
                        ?: firstPickerRoute(
                            sheetGroups(target),
                            setOf(routeKey(primary)) + shownBackups.map(::routeKey),
                        )
                        ?: primary
                is PickerTarget.CapabilityKind -> {
                    val pick = capabilityPicks.pick(target.capability)
                    return (pick?.provider ?: LOCAL_PROVIDER_CONST) to (pick?.model ?: target.capability.defaultModel)
                }
            }
        return route.provider to route.model
    }

    fun openSheet(target: PickerTarget) {
        val (initialProvider, initialModel) = initialPick(target)
        pendingProvider = initialProvider
        pendingModel = initialModel
        pickerTestLine = null
        pickerTesting = false
        sheetSession++
        sheetTarget = target
    }

    fun writeWith(route: DshRoute) {
        app.settings.setDshProvider(route.provider)
        app.settings.setDshModel(route.model)
        restartEngine()
    }

    fun applySheet() {
        val target = sheetTarget ?: return
        val candidate = DshRoute(pendingProvider, pendingModel)
        when (target) {
            PickerTarget.Main -> {
                if (nav.capabilities) runRoleTest(candidate)
                writeWith(candidate)
            }
            PickerTarget.Light -> {
                app.settings.setLightRoute(candidate)
                runRoleTest(candidate)
            }
            PickerTarget.Vision -> {
                app.settings.setVisionRoute(candidate)
                val spec = definitions.find { it.id == candidate.provider }
                val support = spec?.profileModel(candidate.model, profiles)?.finding(ModelFeature.VISION)
                if (support?.state == dev.clavent.engine.Support.UNKNOWN) {
                    app.probeProfile(scope, candidate, ModelFeature.VISION) { _, line ->
                        if (line != null) roleTestLines = roleTestLines + (routeKey(candidate) to line)
                    }
                }
            }
            is PickerTarget.Backup -> {
                backupAfterPick(primary, shownBackups, target.slot, candidate)?.let { next ->
                    app.settings.setBackupRoutes(next)
                }
            }
            is PickerTarget.CapabilityKind -> {
                val capability = target.capability
                if (pendingProvider == LOCAL_PROVIDER_CONST) {
                    app.settings.setCapabilityPick(capability, null)
                    capabilityTestLines =
                        capabilityTestLines + (capability to context.getString(R.string.capability_test_local))
                } else {
                    val pick = CapabilityPick(pendingProvider, pendingModel)
                    app.settings.setCapabilityPick(capability, pick)
                    testCapability(app, capability, pick, scope) { testing, line ->
                        capabilityTesting =
                            if (testing) capabilityTesting + capability else capabilityTesting - capability
                        capabilityTestLines = capabilityTestLines + (capability to line)
                    }
                }
            }
        }
        sheetTarget = null
    }

    fun clearSheet() {
        val target = sheetTarget ?: return
        when (target) {
            PickerTarget.Light -> app.settings.setLightRoute(null)
            PickerTarget.Vision -> app.settings.setVisionRoute(null)
            is PickerTarget.CapabilityKind -> {
                app.settings.setCapabilityPick(target.capability, null)
                capabilityTestLines = capabilityTestLines + (target.capability to null)
            }
            else -> Unit
        }
        sheetTarget = null
    }

    /** The sheet's Bağlantıyı dene for the main target: the discovery probe on the pending route. */
    fun testPendingMain(route: DshRoute) {
        val spec = definitions.firstOrNull { it.id == route.provider } ?: return
        pickerTesting = true
        pickerTestLine = null
        scope.launch {
            val result = discovery.test(spec, route.model, app.dshProviders.key(spec.id))
            val message =
                when (result) {
                    is ModelCheckResult.Tested -> context.getString(R.string.model_test_ok, result.latencyMs)
                    is ModelCheckResult.Failed -> modelFailureText(context, result)
                    is ModelCheckResult.Fetched ->
                        context.resources.getQuantityString(
                            R.plurals.models_found,
                            result.models.size,
                            result.models.size,
                        )
                }
            pickerTestLine = message
            pickerTesting = false
            app.modelOutcomes.record(
                TurnOutcome(
                    routeKey(route),
                    result is ModelCheckResult.Tested,
                    message.takeIf { result is ModelCheckResult.Failed },
                ),
            )
            if (result is ModelCheckResult.Tested) restartEngine()
        }
    }

    /** The sheet's Bağlantıyı dene for a role target: the role tool test on the pending route. */
    fun testPendingRole(route: DshRoute) {
        if (route.provider == DshRoute.DEFAULT.provider) {
            pickerTestLine = context.getString(R.string.role_test_account)
            return
        }
        val spec = definitions.firstOrNull { it.id == route.provider } ?: return
        pickerTesting = true
        pickerTestLine = null
        scope.launch {
            val result = RoleToolTest.test(spec, route.model, app.dshProviders.key(spec.id))
            val text = roleTestText(context, result)
            pickerTestLine = text
            pickerTesting = false
            roleTestLines = roleTestLines + (routeKey(route) to text)
            val failedText = text.takeIf { result is RoleTestResult.Failed }
            app.modelOutcomes.record(
                TurnOutcome(routeKey(route), result is RoleTestResult.Passed, failedText),
            )
        }
    }

    /** The sheet's Bağlantıyı dene for a capability target: the capability probe on the pending pick. */
    fun testPendingCapability(capability: Capability) {
        if (pendingProvider == LOCAL_PROVIDER_CONST) return
        testCapability(
            app,
            capability,
            CapabilityPick(pendingProvider, pendingModel),
            scope,
        ) { testing, line ->
            pickerTesting = testing
            if (!testing) pickerTestLine = line
        }
    }

    fun testSheetPending() {
        val target = sheetTarget ?: return
        val route = DshRoute(pendingProvider, pendingModel)
        when (target) {
            PickerTarget.Main -> testPendingMain(route)
            PickerTarget.Light, PickerTarget.Vision -> testPendingRole(route)
            is PickerTarget.CapabilityKind -> testPendingCapability(target.capability)
            is PickerTarget.Backup -> Unit
        }
    }

    fun usagesFor(providerId: String): List<ProviderUsageUi> =
        buildList {
            if (provider == providerId) {
                add(ProviderUsageUi(context.getString(R.string.role_primary_title), PickerTarget.Main))
            }
            if (lightRoute?.provider == providerId) {
                add(ProviderUsageUi(context.getString(R.string.role_light_title), PickerTarget.Light))
            }
            if (visionRoute?.provider == providerId) {
                add(ProviderUsageUi(context.getString(R.string.role_vision_title), PickerTarget.Vision))
            }
            shownBackups.forEachIndexed { index, route ->
                if (route.provider == providerId) {
                    add(
                        ProviderUsageUi(
                            context.getString(R.string.dsh_backup_position, index + 1),
                            PickerTarget.Backup(index),
                        ),
                    )
                }
            }
            Capability.entries.forEach { capability ->
                if (capabilityPicks.pick(capability)?.provider == providerId) {
                    add(
                        ProviderUsageUi(
                            context.getString(capabilityTitleRes(capability)),
                            PickerTarget.CapabilityKind(capability),
                        ),
                    )
                }
            }
        }

    val capabilityRows =
        listOf(
            Capability.IMAGE,
            Capability.VIDEO,
            Capability.SPEECH_TO_TEXT,
            Capability.TEXT_TO_SPEECH,
            Capability.EMBEDDING,
        ).map { capability ->
            val pick = capabilityPicks.pick(capability)
            val usable = pick != null && isCapabilityUsable(app, capability, pick)
            CapabilityRowUi(
                capability = capability,
                valueText =
                    when {
                        usable -> {
                            val name =
                                definitions.firstOrNull { it.id == pick.provider }?.displayName ?: pick.provider
                            "${pick.model} · $name"
                        }
                        pick != null -> stringResource(R.string.capability_local)
                        else -> stringResource(R.string.capability_unassigned)
                    },
                showAssign = pick == null,
                testLine = capabilityTestLines[capability],
                testing = capability in capabilityTesting,
            )
        }

    val backupSlots =
        backupChainEntries(
            primary = primary,
            backups = shownBackups,
            subtitle = subtitleOf,
            available = { route -> backupProviderAvailable(app, definitions, route.provider) },
        ).drop(1).map { entry ->
            BackupSlotUi(
                position = entry.position,
                model = entry.model,
                subtitle = entry.subtitle,
                available = entry.available,
            )
        }

    // Who can write the answers without a look at the whole list; a model of a service without a key is not offered.
    val writers =
        (listOf(primary) + shownBackups + work.orEmpty().map { DshRoute(it.provider, it.model) })
            .distinctBy(::routeKey)
            .filter { it == primary || backupProviderAvailable(app, definitions, it.provider) }
            .take(WRITERS_SHOWN)
            .map { route -> WriterUi(route.provider, route.model, work?.firstOrNull { it.provider == route.provider && it.model == route.model }, routeKey(route) == routeKey(primary)) }

    LaunchedEffect(detailId) { budgetExpanded = false }

    val detailSpec = detailId?.let { id -> definitions.firstOrNull { it.id == id } }
    if (detailId != null && detailId != DshRoute.DEFAULT.provider && detailSpec == null) {
        LaunchedEffect(detailId) { nav.back() }
        return
    }
    if (nav.capabilities) {
        val assigned =
            assignedRoutes(primary, visionRoute, capabilityPicks) { kind, pick -> isCapabilityUsable(app, kind, pick) }
        CapabilityHost41(app, definitions, profiles, assigned, ::openSheet)
    } else if (detailId == null) {
        val ui =
            ModelPageUi(
                main = model,
                writers = writers,
                vision = visionRoute?.model,
                light = lightRoute?.model,
                tests = listOfNotNull(lightRoute, visionRoute).mapNotNull { route -> roleTestLines[routeKey(route)]?.let { "${route.model}: $it" } }.distinct(),
                effort = effort,
                thinking = thinking.of(primary),
                backups = backupSlots,
                canAddBackup = shownBackups.size < MAX_BACKUP_ROUTES,
                switches = recentFailoversUi(app, primary, shownBackups),
                capabilities = capabilityRows,
                providers = providerRows,
            )
        val acts =
            ModelPageActs(
                pick = ::openSheet,
                writer = { writeWith(DshRoute(it.provider, it.model)) },
                effort = {
                    app.settings.setDshEffort(it)
                    restartEngine()
                },
                swapBackups = { app.settings.setBackupRoutes(shownBackups.moved(1, 0)) },
                removeBackup = { index -> app.settings.setBackupRoutes(shownBackups.filterIndexed { i, _ -> i != index }) },
                provider = nav::openProvider,
                addProvider = { addingProvider = true },
                compare = { nav.openCapabilities() },
                part = nav::openPart,
                siteKeys = { nav.open(SettingsPage.API_KEYS) }.takeUnless { inSetup },
                decisions = { nav.open(SettingsPage.DECISION) }.takeUnless { inSetup },
            )
        when (nav.part) {
            SettingsPart.MODEL_SERVICES -> ModelServicesPart(providerRows, acts)
            SettingsPart.MODEL_OTHER -> ModelOtherPart(ui, acts)
            else -> ModelPage(ui, acts, ready = { if (!inSetup) ModelReadinessStatus(app, resumed) }, offline = { OfflineNanoSwitchRow(app) })
        }
    } else {
        val isAccount = detailId == DshRoute.DEFAULT.provider
        val spec = detailSpec
        val needsKey = spec != null && providerNeedsKey(spec.requiresKey, app.dshProviders.hasKey(spec.id))
        val hasKey = spec != null && app.dshProviders.hasKey(spec.id)
        val busy = detailId in busyProviders
        val masked by produceState<String?>(null, detailId) {
            value =
                withContext(Dispatchers.IO) {
                    if (isAccount) null else maskedKey(app.dshProviders.key(detailId))
                }
        }
        var learned by remember(detailId, resumed) { mutableStateOf(MediaEndStoreHolder.store.all()) }
        val budget = app.dshProviders.budget(detailId)
        val (requestsUsed, tokensUsed) = usageByProvider[detailId] ?: (0 to 0L)
        ProviderPage(
            ProviderPageUi(
                name = if (isAccount) accountName else spec!!.displayName,
                stand =
                    when {
                        busy -> ProviderStand.BUSY
                        isAccount -> ProviderStand.ACCOUNT
                        needsKey -> ProviderStand.NO_KEY
                        hasKey -> ProviderStand.CONNECTED
                        else -> ProviderStand.OPEN
                    },
                isAccount = isAccount,
                maskedKey = masked,
                canTest = spec != null && !needsKey && app.dshProviders.modelsFor(spec).isNotEmpty(),
                lastLine = providerStatus[detailId],
                models = if (isAccount) listOf(DshRoute.DEFAULT.model) else app.dshProviders.modelsFor(spec!!),
                canFetch = spec != null && !needsKey,
                requestsUsed = requestsUsed.toLong(),
                requestsLimit = budget.dailyRequests.toLong(),
                tokensUsed = tokensUsed,
                tokensLimit = budget.dailyTokens,
                limitOpen = budgetExpanded,
                usages = usagesFor(detailId),
                canDelete = detailId in customIds,
                learned = learned.filter { it.provider == detailId },
            ),
            ProviderPageActs(
                onBack = { nav.back() },
                onKey = { spec?.let { editingKey = it } },
                onTest = { spec?.let { checkProvider(it, fetchModels = false) } },
                onFetch = { spec?.let { checkProvider(it, fetchModels = true) } },
                onLimit = { budgetExpanded = !budgetExpanded },
                onUsage = { target ->
                    nav.back()
                    openSheet(target)
                },
                onDelete = {
                    detailSpec?.let { deleted ->
                        app.dshProviders.delete(deleted.id)
                        learned.filter { it.provider == deleted.id }.forEach(::forgetEnd)
                        if (provider == deleted.id) {
                            app.settings.setDshProvider(DshRoute.DEFAULT.provider)
                            app.settings.setDshModel(DshRoute.DEFAULT.model)
                        }
                        restartEngine()
                        nav.back()
                    }
                },
                onForget = {
                    forgetEnd(it)
                    learned = MediaEndStoreHolder.store.all()
                },
            ),
            limitEditor = { ProviderBudgetEditor(detailId) },
            account = { DeepSeekAccount(app, resumed) },
        )
    }

    sheetTarget?.let { target ->
        val groups = remember(target, sheetSession, definitions, profiles) { sheetGroups(target) }
        val useProfile = nav.capabilities || target == PickerTarget.Vision || target is PickerTarget.CapabilityKind
        val feature = target.feature()?.takeIf { useProfile }
        val sorted =
            remember(feature, groups, definitions, profiles) {
                feature?.let { profilePicker(it, groups, definitions, profiles) }
            }

        fun probe(candidate: DshRoute) {
            val test = if (feature == ModelFeature.CHAT) ModelFeature.TOOLS else feature ?: return
            app.probeProfile(scope, candidate, test) { running, line ->
                pickerTesting = running
                pickerTestLine = line
            }
        }
        val pendingSpec = definitions.firstOrNull { it.id == pendingProvider }
        val roleTitle =
            when (target) {
                PickerTarget.Main -> stringResource(R.string.model_picker_main_role)
                PickerTarget.Light -> stringResource(R.string.role_light_title)
                PickerTarget.Vision -> stringResource(R.string.profile_vision_role)
                is PickerTarget.Backup -> stringResource(R.string.dsh_backup_position, target.slot + 1)
                is PickerTarget.CapabilityKind -> stringResource(capabilityTitleRes(target.capability))
            }
        val support = pendingSpec?.let { ModelVision.resolve(pendingModel, it.vision, it.visionByModel) }
        val visionWarning =
            if (target == PickerTarget.Vision && pendingSpec != null && support != true) {
                val known = support == false
                stringResource(if (known) R.string.role_vision_not_marked else R.string.role_vision_unknown)
            } else {
                null
            }
        val canTest =
            when (target) {
                PickerTarget.Main -> pendingSpec != null
                PickerTarget.Light, PickerTarget.Vision -> true
                is PickerTarget.CapabilityKind -> pendingProvider != LOCAL_PROVIDER_CONST && pendingSpec != null
                is PickerTarget.Backup -> false
            }
        val canApply =
            when (target) {
                is PickerTarget.Backup ->
                    backupAfterPick(primary, shownBackups, target.slot, DshRoute(pendingProvider, pendingModel)) != null
                is PickerTarget.CapabilityKind -> pendingModel.isNotBlank()
                else -> pendingProvider.isNotBlank() && pendingModel.isNotBlank()
            }
        val showClear =
            when (target) {
                PickerTarget.Light -> lightRoute != null
                PickerTarget.Vision -> visionRoute != null
                is PickerTarget.CapabilityKind -> capabilityPicks.pick(target.capability) != null
                else -> false
            }
        val recent =
            recentRoutes(primary, lightRoute, visionRoute, shownBackups, capabilityPicks).mapNotNull { route ->
                if (route.provider == DshRoute.DEFAULT.provider) {
                    ModelPickerRecentUi(route.provider, accountName, route.model, visionCapable = false)
                } else {
                    definitions.firstOrNull { it.id == route.provider }?.let { spec ->
                        val capable = ModelVision.resolve(route.model, spec.vision, spec.visionByModel) == true
                        ModelPickerRecentUi(route.provider, spec.displayName, route.model, capable)
                    }
                }
            }
        ModelPickerSheet(
            state =
                ModelPickerSheetState(
                    subtitle = if (feature == ModelFeature.TTS) stringResource(R.string.capability_tts_desc)
                        else stringResource(R.string.model_picker_role_line, roleTitle),
                    groups = groups,
                    recent = recent,
                    selectedProviderId = pendingProvider,
                    selectedModel = pendingModel,
                    visionWarning = visionWarning,
                    testLine = pickerTestLine,
                    testing = pickerTesting,
                    canTest = canTest,
                    canApply = canApply,
                    showClear = showClear,
                    profilePicker = sorted,
                ),
            actions =
                ModelPickerActions(
                    onDismiss = { sheetTarget = null },
                    onSelect = { providerId, modelId ->
                        pendingProvider = providerId
                        pendingModel = modelId
                        pickerTestLine = null
                    },
                    onApply = ::applySheet,
                    onTest = {
                        if (sorted == null) testSheetPending() else probe(DshRoute(pendingProvider, pendingModel))
                    },
                    onProfile = {
                        sheetTarget = null
                        nav.openCapabilities(it.route)
                    },
                    onProbe = { probe(it.route) },
                    onClear = ::clearSheet,
                ),
        )
    }

    editingKey?.let { spec ->
        ProviderKeyDialog(
            initialKey = "",
            onDismiss = { editingKey = null },
            onSave = { typed ->
                editingKey = null
                keyToSave(typed.orEmpty())?.let { clean ->
                    app.dshProviders.setKey(spec.id, clean)
                    restartEngine()
                }
            },
        )
    }
    if (addingProvider) {
        val listings = remember { mutableMapOf<Pair<String, String>, ModelCheckResult.Fetched>() }
        ProviderAddPage(
            takenIds = definitions.map { it.id }.toSet() + DshRoute.DEFAULT.provider,
            onDismiss = { addingProvider = false },
            fetchModels = { spec, key ->
                discovery.fetch(spec, key).also { result ->
                    if (result is ModelCheckResult.Fetched) listings[spec.baseUrl to spec.api] = result
                }
            },
            onSave = { spec, key ->
                val fetched = listings[spec.baseUrl to spec.api]
                app.dshProviders.upsert(spec)
                fetched?.let { app.dshProviders.profiles.scanned(spec.id, it.profiles) }
                app.dshProviders.setKey(spec.id, key)
                addingProvider = false
                restartEngine()
            },
        )
    }
}

/** How many models the question of the main one offers before the whole list. */
private const val WRITERS_SHOWN = 4

/** The Dene result as the card shows it: ✓/✗ plus the short reason (never a key). */
internal fun roleTestText(
    context: Context,
    result: RoleTestResult,
): String =
    when (result) {
        is RoleTestResult.Passed -> context.getString(R.string.role_test_ok, result.latencyMs)
        is RoleTestResult.Failed -> roleFailureText(context, result)
    }

private fun roleFailureText(
    context: Context,
    failed: RoleTestResult.Failed,
): String =
    when (failed.kind) {
        RoleTestFailure.NO_TOOL_SUPPORT -> context.getString(R.string.role_test_fail_no_tool)
        RoleTestFailure.AUTH -> context.getString(R.string.role_test_fail_auth)
        RoleTestFailure.QUOTA -> context.getString(R.string.role_test_fail_quota)
        RoleTestFailure.TIMEOUT -> context.getString(R.string.role_test_fail_timeout)
        RoleTestFailure.NETWORK -> context.getString(R.string.role_test_fail_network)
        RoleTestFailure.NO_TOOL_CALL -> context.getString(R.string.role_test_fail_no_call)
        RoleTestFailure.INVALID_RESPONSE -> context.getString(R.string.role_test_fail_invalid)
        RoleTestFailure.HTTP -> {
            val label = context.getString(R.string.role_test_fail_http)
            failed.code?.let { code -> context.getString(R.string.model_error_code, label, code) } ?: label
        }
    }

@Composable
private fun DeepSeekAccount(
    app: ClaventApp,
    resumed: Int,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(resumed) {
        error = false
        state = runCatching { app.dshEngine.client().accountState() }.getOrNull()
        if (state == null) error = true
    }
    val signedIn = state?.get("status")?.jsonPrimitive?.content == "credential-stored"
    Text(stringResource(R.string.dsh_account_desc), style = MaterialTheme.typography.bodySmall)
    Text(
        stringResource(if (signedIn) R.string.dsh_account_signed_in else R.string.dsh_account_signed_out),
        style = MaterialTheme.typography.bodySmall,
    )
    if (error) {
        Text(
            stringResource(R.string.dsh_account_error),
            color = Cp.colors.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CpButton(
            stringResource(R.string.dsh_sign_in),
            onClick = {
                scope.launch {
                    error = false
                    val next = runCatching { app.dshEngine.client().startAccountSignIn() }.getOrNull()
                    if (next == null) {
                        error = true
                    } else {
                        state = next
                        val url = next["attempt"]?.jsonObject?.get("authorizeUrl")?.jsonPrimitive?.content
                        if (url != null) context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                }
            },
        )
        if (signedIn) {
            TextButton(onClick = {
                scope.launch {
                    error = false
                    state = runCatching { app.dshEngine.client().signOutAccount() }.getOrNull()
                    if (state == null) error = true
                }
            }) { Text(stringResource(R.string.dsh_sign_out)) }
        }
    }
}

@Composable
private fun ProviderKeyDialog(
    initialKey: String,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    var key by remember { mutableStateOf(initialKey) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dsh_add_key)) },
        text = {
            OutlinedTextField(
                key,
                { key = it.trim() },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                placeholder = { Text(stringResource(R.string.dsh_provider_key_optional)) },
            )
        },
        confirmButton = {
            TextButton(onClick = { onSave(key.ifBlank { null }) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

private fun forgetEnd(end: MediaEnd) {
    MediaEndStoreHolder.store.remove(end.provider, end.kind, end.models.first())
}
