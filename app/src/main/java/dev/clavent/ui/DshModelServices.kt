package dev.clavent.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.engine.Capability
import dev.clavent.engine.DshRoute
import dev.clavent.engine.MAX_BACKUP_ROUTES
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelDiscovery
import dev.clavent.engine.ProviderSpec
import dev.clavent.engine.RoleTestFailure
import dev.clavent.engine.RoleTestResult
import dev.clavent.engine.cleanBackupRoutes
import dev.clavent.engine.of
import dev.clavent.engine.routeKey
import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.ModelRow
import dev.clavent.tools.media.MediaEnd
import dev.clavent.tools.media.MediaEndStoreHolder
import dev.clavent.ui.settings.LocalSettingsNav
import dev.clavent.ui.settings.ModelReadinessStatus
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.SettingsPart
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The model pages on the real settings: [ModelPage] says who does what, [ProviderPage] how one service stands,
 * [ModelChoicePage] asks who does a kind of work and [ModelAbout] tells what one model can do. [ModelDesk] makes every
 * change. [inSetup] leaves out the ways to pages the first setup does not have.
 */
@Composable
fun DshModelServices(
    app: ClaventApp,
    resumed: Int,
    inSetup: Boolean = false,
) {
    val nav = LocalSettingsNav.current
    val scope = rememberCoroutineScope()
    val desk = remember { ModelDesk(app, scope) }
    val now = modelsNow(app)
    var addingProvider by remember { mutableStateOf(false) }

    // A deleted service has no page any more.
    val id = nav.providerId
    val spec = id?.let(now::spec)
    when {
        id == null -> WhoDoesWhat(app, desk, now, resumed, inSetup) { addingProvider = true }
        spec == null && id != DshRoute.DEFAULT.provider -> LaunchedEffect(id) { nav.back() }
        else -> OneService(app, desk, now, spec, resumed)
    }

    desk.choice(now)?.let { ui ->
        FormWindow(desk::close) {
            ModelChoicePage(
                ui,
                ModelChoiceActs(back = desk::close, open = desk::lookAt, use = { desk.use(now) }, nobody = desk::nobody, test = desk::test, about = { desk.about = it }),
            )
        }
    }
    desk.about?.let(now::profileOf)?.let { model -> OneModel(app, desk, now, model) }
    if (addingProvider) AddService(app, now, desk) { addingProvider = false }
}

@Composable
private fun modelsNow(app: ClaventApp): ModelsNow {
    val custom by app.dshProviders.custom.collectAsState()
    val overrides by app.dshProviders.modelOverrides.collectAsState()
    val sight by app.dshProviders.vision.collectAsState()
    val profiles by app.dshProviders.profiles.all.collectAsState()
    val definitions = remember(custom, overrides, sight, profiles) { app.dshProviders.catalog().definitions() }
    val provider by app.settings.dshProvider.collectAsState()
    val model by app.settings.dshModel.collectAsState()
    val light by app.settings.lightRoute.collectAsState()
    val vision by app.settings.visionRoute.collectAsState()
    val backups by app.settings.backupRoutes.collectAsState()
    val picks by app.settings.capabilityPicks.collectAsState()
    val main = DshRoute(provider, model)
    return ModelsNow(definitions, profiles, main, light, vision, cleanBackupRoutes(main, backups), picks)
}

/** The page itself and the two parts behind it. */
@Composable
private fun WhoDoesWhat(
    app: ClaventApp,
    desk: ModelDesk,
    now: ModelsNow,
    resumed: Int,
    inSetup: Boolean,
    onAdd: () -> Unit,
) {
    val nav = LocalSettingsNav.current
    val effort by app.settings.dshEffort.collectAsState()
    val thinking by app.thinkLevels.all.collectAsState()
    val work by produceState<List<ModelRow>?>(null, resumed) {
        value = withContext(Dispatchers.IO) { AgentReport.of(app.agentPerformance.work(), System.currentTimeMillis()).models }
    }
    val providers = providerRows(app, desk, now)
    val ui =
        ModelPageUi(
            main = now.main.model,
            writers = writers(app, now, work),
            vision = now.vision?.model,
            light = now.light?.model,
            tests = listOfNotNull(now.light, now.vision).mapNotNull { route -> desk.roleLines[routeKey(route)]?.let { "${route.model}: $it" } }.distinct(),
            effort = effort,
            thinking = thinking.of(now.main),
            backups = backupSlots(app, now),
            canAddBackup = now.backups.size < MAX_BACKUP_ROUTES,
            switches = recentFailoversUi(app, now.main, now.backups),
            capabilities = capabilityRows(app, desk, now),
            providers = providers,
            scanning = desk.scanning,
            scanLine = desk.scanLine,
        )
    var advice by remember { mutableStateOf<Map<PickerTarget, DshRoute>?>(null) }
    val acts =
        ModelPageActs(
            pick = desk::ask,
            writer = { desk.write(DshRoute(it.provider, it.model)) },
            effort = {
                app.settings.setDshEffort(it)
                desk.restart()
            },
            swapBackups = { app.settings.setBackupRoutes(now.backups.moved(1, 0)) },
            removeBackup = { index -> app.settings.setBackupRoutes(now.backups.filterIndexed { i, _ -> i != index }) },
            provider = nav::openProvider,
            addProvider = onAdd,
            advice = { advice = desk.advice(now) },
            scan = { desk.scan(now) },
            part = nav::openPart,
            siteKeys = { nav.open(SettingsPage.API_KEYS) }.takeUnless { inSetup },
            decisions = { nav.open(SettingsPage.DECISION) }.takeUnless { inSetup },
        )
    when (nav.part) {
        SettingsPart.MODEL_SERVICES -> ModelServicesPart(providers, acts)
        SettingsPart.MODEL_OTHER -> ModelOtherPart(ui, acts)
        else -> ModelPage(ui, acts, ready = { if (!inSetup) ModelReadinessStatus(app, resumed) }, offline = { OfflineNanoSwitchRow(app) })
    }
    advice?.let { said ->
        AdviceSheet(said, onClose = { advice = null }) {
            desk.follow(said)
            advice = null
        }
    }
}

/** Who can write the answers without a look at the whole list; a model of a service without a key is not offered. */
private fun writers(
    app: ClaventApp,
    now: ModelsNow,
    work: List<ModelRow>?,
): List<WriterUi> =
    (listOf(now.main) + now.backups + work.orEmpty().map { DshRoute(it.provider, it.model) })
        .distinctBy(::routeKey)
        .filter { it == now.main || backupProviderAvailable(app, now.definitions, it.provider) }
        .take(WRITERS_SHOWN)
        .map { route -> WriterUi(route.provider, route.model, work?.firstOrNull { it.provider == route.provider && it.model == route.model }, route == now.main) }

private fun backupSlots(
    app: ClaventApp,
    now: ModelsNow,
): List<BackupSlotUi> =
    backupChainEntries(
        primary = now.main,
        backups = now.backups,
        subtitle = backupSubtitleOf(now.definitions, app.getString(R.string.dsh_account)),
        available = { route -> backupProviderAvailable(app, now.definitions, route.provider) },
    ).drop(1).map { BackupSlotUi(it.position, it.model, it.subtitle, it.available) }

@Composable
private fun capabilityRows(
    app: ClaventApp,
    desk: ModelDesk,
    now: ModelsNow,
): List<CapabilityRowUi> =
    listOf(Capability.IMAGE, Capability.VIDEO, Capability.SPEECH_TO_TEXT, Capability.TEXT_TO_SPEECH, Capability.EMBEDDING).map { kind ->
        val pick = now.picks.pick(kind)
        CapabilityRowUi(
            capability = kind,
            valueText =
                when {
                    pick == null -> stringResource(R.string.capability_unassigned)
                    isCapabilityUsable(app, kind, pick) -> pick.model + ", " + (now.spec(pick.provider)?.displayName ?: pick.provider)
                    else -> stringResource(R.string.capability_local)
                },
            showAssign = pick == null,
            testLine = desk.capabilityLines[kind],
            testing = kind in desk.capabilityTesting,
        )
    }

@Composable
private fun providerRows(
    app: ClaventApp,
    desk: ModelDesk,
    now: ModelsNow,
): List<ProviderRowUi> {
    val res = LocalContext.current.resources
    val limits by app.dshProviders.budgets.collectAsState()
    val used =
        remember(limits, now.definitions) {
            (now.definitions.map { it.id } + DshRoute.DEFAULT.provider).distinct().associateWith { app.usage.dayProvider(LocalDate.now(), it) }
        }

    fun row(
        id: String,
        name: String,
        status: String,
        needsKey: Boolean,
    ): ProviderRowUi {
        val budget = app.dshProviders.budget(id)
        val (requests, tokens) = used[id] ?: (0 to 0L)
        val limit = dailyBudgetRow(budget.dailyTokens, budget.dailyRequests, tokens, requests)
        return ProviderRowUi(id, name, status, needsKey, limit?.let { budgetUsageText(res, it) }, near = limit != null && limit.tone != BudgetTone.OK)
    }

    fun models(count: Int) = res.getQuantityString(R.plurals.model_services_models_count, count, count)
    return listOf(row(DshRoute.DEFAULT.provider, stringResource(R.string.dsh_account), models(1), needsKey = false)) +
        now.definitions.map { spec ->
            val needsKey = providerNeedsKey(spec.requiresKey, app.dshProviders.hasKey(spec.id))
            val status =
                when {
                    needsKey -> stringResource(R.string.dsh_no_key)
                    spec.id in desk.busyProviders -> stringResource(R.string.model_fetching)
                    else -> models(app.dshProviders.modelsFor(spec).size)
                }
            row(spec.id, spec.displayName, status, needsKey)
        }
}

/** Where a service is used, each with the question that changes it. */
private fun usagesOf(
    app: ClaventApp,
    now: ModelsNow,
    id: String,
): List<ProviderUsageUi> =
    buildList {
        if (now.main.provider == id) add(ProviderUsageUi(app.getString(R.string.role_primary_title), PickerTarget.Main))
        if (now.light?.provider == id) add(ProviderUsageUi(app.getString(R.string.role_light_title), PickerTarget.Light))
        if (now.vision?.provider == id) add(ProviderUsageUi(app.getString(R.string.role_vision_title), PickerTarget.Vision))
        now.backups.forEachIndexed { i, route ->
            if (route.provider == id) add(ProviderUsageUi(app.getString(R.string.dsh_backup_position, i + 1), PickerTarget.Backup(i)))
        }
        Capability.entries.forEach { kind ->
            if (now.picks.pick(kind)?.provider == id) add(ProviderUsageUi(app.getString(capabilityTitleRes(kind)), PickerTarget.CapabilityKind(kind)))
        }
    }

/** One service's page; [spec] null is the DeepSeek account. */
@Composable
private fun OneService(
    app: ClaventApp,
    desk: ModelDesk,
    now: ModelsNow,
    spec: ProviderSpec?,
    resumed: Int,
) {
    val nav = LocalSettingsNav.current
    val id = spec?.id ?: DshRoute.DEFAULT.provider
    val custom by app.dshProviders.custom.collectAsState()
    var keyChange by remember(id) { mutableStateOf(0) }
    var editingKey by remember(id) { mutableStateOf(false) }
    var limitOpen by remember(id) { mutableStateOf(false) }
    var learned by remember(id, resumed) { mutableStateOf(MediaEndStoreHolder.store.all()) }
    val masked by produceState<String?>(null, id, keyChange) {
        value = if (spec == null) null else withContext(Dispatchers.IO) { maskedKey(app.dshProviders.key(id)) }
    }
    val hasKey = spec != null && app.dshProviders.hasKey(id)
    val needsKey = spec != null && providerNeedsKey(spec.requiresKey, hasKey)
    val models = spec?.let { app.dshProviders.modelsFor(it) } ?: listOf(DshRoute.DEFAULT.model)
    val budgets by app.dshProviders.budgets.collectAsState()
    val limit = remember(budgets, id) { app.dshProviders.budget(id) }
    val (requests, tokens) = remember(budgets, id) { app.usage.dayProvider(LocalDate.now(), id) }
    ProviderPage(
        ProviderPageUi(
            name = spec?.displayName ?: stringResource(R.string.dsh_account),
            stand =
                when {
                    id in desk.busyProviders -> ProviderStand.BUSY
                    spec == null -> ProviderStand.ACCOUNT
                    needsKey -> ProviderStand.NO_KEY
                    hasKey -> ProviderStand.CONNECTED
                    else -> ProviderStand.OPEN
                },
            isAccount = spec == null,
            maskedKey = masked,
            canTest = spec != null && !needsKey && models.isNotEmpty(),
            lastLine = desk.providerLines[id],
            models = models,
            canFetch = spec != null && !needsKey,
            requestsUsed = requests.toLong(),
            requestsLimit = limit.dailyRequests.toLong(),
            tokensUsed = tokens,
            tokensLimit = limit.dailyTokens,
            limitOpen = limitOpen,
            usages = usagesOf(app, now, id),
            canDelete = custom.any { it.id == id },
            learned = learned.filter { it.provider == id },
        ),
        ProviderPageActs(
            onBack = { nav.back() },
            onKey = { editingKey = true },
            onTest = { spec?.let { desk.check(it, fetchModels = false) } },
            onFetch = { spec?.let { desk.check(it, fetchModels = true) } },
            onLimit = { limitOpen = !limitOpen },
            onUsage = { target ->
                nav.back()
                desk.ask(target)
            },
            onModel = { model: String -> desk.about = DshRoute(id, model) }.takeIf { spec != null },
            onDelete = {
                app.dshProviders.delete(id)
                learned.filter { it.provider == id }.forEach(::forgetEnd)
                if (now.main.provider == id) desk.write(DshRoute.DEFAULT) else desk.restart()
                nav.back()
            },
            onForget = {
                forgetEnd(it)
                learned = MediaEndStoreHolder.store.all()
            },
        ),
        limitEditor = { ProviderBudgetEditor(id) },
        account = { DeepSeekAccount(app, resumed) },
    )
    if (editingKey) {
        ProviderKeyDialog(onDismiss = { editingKey = false }) { typed ->
            editingKey = false
            keyToSave(typed)?.let { clean ->
                app.dshProviders.setKey(id, clean)
                keyChange++
                desk.restart()
            }
        }
    }
}

@Composable
private fun OneModel(
    app: ClaventApp,
    desk: ModelDesk,
    now: ModelsNow,
    model: ProfileModel,
) {
    val scope = rememberCoroutineScope()
    val route = model.route
    var trying by remember(route) { mutableStateOf(false) }
    var line by remember(route) { mutableStateOf<String?>(null) }
    val close = { desk.about = null }
    FormWindow(close) {
        ModelAbout(
            model,
            ModelAboutActs(
                back = close,
                probe = { feature ->
                    app.probeProfile(scope, route, feature) { running, said ->
                        trying = running
                        line = said
                    }
                },
                told = { feature, word ->
                    app.dshProviders.profiles.update(route.provider, route.model) {
                        it.copy(overrides = if (word == null) it.overrides - feature else it.overrides + (feature to word))
                    }
                },
                scan = {
                    line = null
                    desk.scan(now, route)
                },
            ),
            busy = trying || desk.scanning,
            message = line ?: desk.scanLine,
        )
    }
}

@Composable
private fun AddService(
    app: ClaventApp,
    now: ModelsNow,
    desk: ModelDesk,
    onClose: () -> Unit,
) {
    val discovery = remember { ModelDiscovery() }
    val listings = remember { mutableMapOf<Pair<String, String>, ModelCheckResult.Fetched>() }
    ProviderAddPage(
        takenIds = now.definitions.map { it.id }.toSet() + DshRoute.DEFAULT.provider,
        onDismiss = onClose,
        fetchModels = { spec, key ->
            discovery.fetch(spec, key).also { result -> if (result is ModelCheckResult.Fetched) listings[spec.baseUrl to spec.api] = result }
        },
        onSave = { spec, key ->
            app.dshProviders.upsert(spec)
            listings[spec.baseUrl to spec.api]?.let { app.dshProviders.profiles.scanned(spec.id, it.profiles) }
            app.dshProviders.setKey(spec.id, key)
            onClose()
            desk.restart()
        },
    )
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
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var key by remember { mutableStateOf("") }
    FormPage(stringResource(R.string.dsh_add_key), onDismiss) {
        FormField(stringResource(R.string.dsh_provider_key_optional), key, { key = it.trim() }, secret = true)
        FormDone(stringResource(R.string.save)) { onSave(key) }
    }
}

private fun forgetEnd(end: MediaEnd) {
    MediaEndStoreHolder.store.remove(end.provider, end.kind, end.models.first())
}
