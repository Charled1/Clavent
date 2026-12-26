package dev.clavent.ui.setup

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.engine.credentialReady
import dev.clavent.engine.usesAccount
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.setup.SetupAction
import dev.clavent.setup.SetupInputs
import dev.clavent.setup.SetupLinks
import dev.clavent.setup.SetupStep
import dev.clavent.setup.ShizukuSetup
import dev.clavent.setup.setupView
import dev.clavent.setup.shizukuChecklist
import dev.clavent.setup.shizukuSetup
import dev.clavent.setup.shouldEnableAccessibility
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.screen.AccessibilityState
import dev.clavent.tools.screen.PhoneAccessibilityService
import dev.clavent.tools.screen.accessibilityState
import dev.clavent.ui.DshModelServices
import dev.clavent.ui.rememberResumeCount
import dev.clavent.ui.settings.LocalSettingsNav
import dev.clavent.ui.settings.SettingsNav
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.settings.probeEngine
import dev.clavent.ui.settings.rememberHealthInputs
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.PageScaffold
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page

/**
 * First-run setup (spec 2026-11-27-setup-wizard-design): one list of the five required steps with the next missing
 * one open. State is re-read every time the user returns from a system screen or Shizuku.
 */
@Composable
fun SetupScreen(
    app: ClaventApp,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val resumed = rememberResumeCount()
    var showModels by rememberSaveable { mutableStateOf(false) }
    // Declared before the model sub-view branch so skips, focus and scroll survive a visit to it.
    var skippedNames by rememberSaveable { mutableStateOf(listOf<String>()) }
    var focusName by rememberSaveable { mutableStateOf<String?>(null) }
    var modelProviderName by rememberSaveable { mutableStateOf<String?>(null) }
    val listScroll = rememberScrollState()
    if (showModels) {
        SetupModels(app, resumed) { showModels = false }
        return
    }

    val health = rememberHealthInputs(resumed)
    val shizukuState by ShizukuShell.state.collectAsState()
    val selfAdbState by SelfAdbLink.state.collectAsState()
    // Event-driven re-read (P0-01): refresh once when the wizard resumes (the user comes back from
    // Settings/Shizuku); the ticks are re-read on resume and on the manual "Check again" tap below.
    var recheck by remember { mutableStateOf(0) }
    LaunchedEffect(resumed) { ShizukuShell.refresh() }
    val installed =
        remember(resumed, recheck) {
            SetupLinks.isShizukuInstalled { context.packageManager.getLaunchIntentForPackage(it) != null }
        }
    val devOptions =
        remember(resumed, recheck) {
            globalOn(context, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        }
    val wirelessDebug = remember(resumed, recheck) { globalOn(context, "adb_wifi_enabled") }
    // Screen reading is asked for in the wizard and switched on through Shizuku only after consent (P0-01).
    var a11yConsent by rememberSaveable { mutableStateOf(false) }
    val boundNow by PhoneAccessibilityService.boundFlow.collectAsState()
    val a11yBound =
        remember(resumed, recheck, a11yConsent, boundNow) {
            PhoneAccessibilityService.instance != null
        }
    val a11yStateNow =
        remember(resumed, boundNow) {
            accessibilityState(
                PhoneAccessibilityService.enabledInSettings(),
                boundNow,
            )
        }
    LaunchedEffect(a11yConsent, shizukuState, resumed) {
        if (
            shouldEnableAccessibility(
                consent = a11yConsent,
                shizukuReady = shizukuState == ShizukuState.READY,
                serviceBound = a11yBound,
            )
        ) {
            runCatching {
                ShizukuShell.ensureAccessibility(
                    context.packageName + "/" + PhoneAccessibilityService::class.java.name,
                )
            }
            recheck++
        }
    }
    // A signed-in DeepSeek account counts as much as a key (OpenCode audit P0.5); the key check needs no engine.
    val model by produceState(false, resumed) {
        val provider = app.settings.dshProvider.value
        val hasKey = app.dshProviders.hasKey(provider)
        val account = usesAccount(provider, hasKey)
        val definition = app.dshProviders.catalog().definitions().firstOrNull { it.id == provider }
        val needsKey = definition?.requiresKey ?: true
        modelProviderName = definition?.displayName
        value = credentialReady(account, null, needsKey, hasKey)
        if (account) {
            val signedIn = probeEngine(app).signedIn
            value = credentialReady(true, signedIn, needsKey, hasKey)
        }
    }
    val inputs =
        SetupInputs(
            model = model,
            shizuku = shizukuSetup(installed, shizukuState),
            background = health.batteryUnrestricted,
            accessibility = a11yBound,
        )
    val view = setupView(inputs, skippedNames.map(SetupStep::valueOf).toSet(), focusName?.let(SetupStep::valueOf))

    Column(Modifier.fillMaxSize().page()) {
        CpTopBar(
            stringResource(R.string.setup_title),
            actions = { MoneyGo(stringResource(R.string.setup_say_after), Modifier.padding(horizontal = Space.md), Cp.colors.labelSecondary, onExit) },
        )
        Column(Modifier.weight(1f).verticalScroll(listScroll).padding(horizontal = Space.page)) {
            SetupPageView(
                view,
                modelProviderName,
                onStep = { focusName = it.name },
                onPrimary = {
                    when (view.primary) {
                        SetupAction.START_CHAT, SetupAction.FINISH -> onExit()
                        SetupAction.CONTINUE -> {
                            view.open?.let { skippedNames = (skippedNames + it.name).distinct() }
                            focusName = null
                        }
                    }
                },
            ) { step ->
                if (step == SetupStep.SHIZUKU) {
                    shizukuChecklist(installed, devOptions, wirelessDebug, inputs.shizuku).forEach { (check, ok) -> SetupCheckLine(check, ok) }
                }
                StepActions(
                    step,
                    inputs.shizuku,
                    onModels = { showModels = true },
                    onRecheck = {
                        ShizukuShell.refresh()
                        recheck++
                    },
                )
                if (step == SetupStep.SHIZUKU) {
                    ScreenConsent(
                        checked = a11yBound || a11yConsent,
                        ready = inputs.shizuku == ShizukuSetup.READY,
                        bound = a11yBound,
                        held = a11yStateNow == AccessibilityState.ENABLED_NOT_BOUND,
                    ) { a11yConsent = it }
                    if (inputs.shizuku != ShizukuSetup.READY || selfAdbState == SelfAdbState.PAIRED) SetupSelfAdbSection()
                }
            }
        }
    }
}

/** The model page as the setup shows it; the back arrow leaves it from its first page. */
@Composable
internal fun SetupModels(
    app: ClaventApp,
    resumed: Int,
    onBack: () -> Unit,
) {
    val nav = remember { SettingsNav().apply { open(SettingsPage.MODELS) } }
    val back: () -> Unit = { if (nav.deep) nav.back() else onBack() }
    BackHandler(onBack = back)
    Column(Modifier.fillMaxSize()) {
        if (nav.providerId == null) {
            CpTopBar(
                stringResource(nav.part?.title ?: R.string.setup_step_model),
                leading = { CpIconButton(CpIcons.ArrowBack, stringResource(R.string.setup_title), onClick = back) },
            )
        }
        CompositionLocalProvider(LocalSettingsNav provides nav) {
            PageScaffold(scrollable = nav.providerId == null) {
                DshModelServices(app, resumed, inSetup = true)
            }
        }
    }
}

/** The user's word that screen reading may be switched on, and how it stands once Shizuku can do it. */
@Composable
private fun ScreenConsent(
    checked: Boolean,
    ready: Boolean,
    bound: Boolean,
    held: Boolean,
    onChange: (Boolean) -> Unit,
) {
    SetupConsentCard(checked, onChange)
    if (!ready) return
    Text(
        stringResource(
            when {
                bound -> R.string.setup_a11y_on
                held -> R.string.a11y_suspended
                else -> R.string.setup_a11y_off
            },
        ),
        style = MaterialTheme.typography.bodySmall,
        color = if (bound) Cp.colors.success else Cp.colors.labelSecondary,
    )
}

internal fun titleRes(step: SetupStep): Int =
    when (step) {
        SetupStep.MODEL -> R.string.setup_step_model
        SetupStep.SHIZUKU -> R.string.setup_step_shizuku
        SetupStep.BACKGROUND -> R.string.setup_step_background
    }

internal fun descRes(step: SetupStep): Int =
    when (step) {
        SetupStep.MODEL -> R.string.setup_desc_model
        SetupStep.SHIZUKU -> R.string.setup_desc_shizuku
        SetupStep.BACKGROUND -> R.string.setup_desc_background
    }

private fun globalOn(
    context: Context,
    key: String,
): Boolean = runCatching { android.provider.Settings.Global.getInt(context.contentResolver, key, 0) == 1 }.getOrDefault(false)

internal fun openUrl(
    context: Context,
    url: String,
) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
}

internal fun openWirelessDebugging(context: Context) {
    val developerOptions = Intent(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    val opened = runCatching { context.startActivity(developerOptions) }.isSuccess
    if (!opened) {
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) }
    }
}
