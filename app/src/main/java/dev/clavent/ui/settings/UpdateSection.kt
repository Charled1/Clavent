package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.BuildConfig
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.settings.AppSettings.UpdateMode
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import dev.clavent.update.InstallPreparation
import dev.clavent.update.ReleaseCandidate
import dev.clavent.update.UpdateFailure
import dev.clavent.update.UpdateInstaller
import dev.clavent.update.UpdateUiState
import kotlinx.coroutines.launch

/**
 * Settings → About: the update check (ADR-0077) and what the app does about new versions by itself (ADR-0126). While the channel constant is empty the line only
 * says so and nothing touches the network; once a newer release exists the user downloads it here, the
 * controller verifies it, PolicyEngine confirms the install, and only then the system installer opens.
 */
@Composable
internal fun UpdateCheckSection(app: ClaventApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = app.updates
    val state by controller.state.collectAsState()
    val mode by app.settings.updateMode.collectAsState()
    LaunchedEffect(Unit) { app.updateWatch.resume(BuildConfig.VERSION_NAME) }
    UpdateView(
        state = state,
        onCheck = { scope.launch { controller.checkForUpdate() } },
        onDownload = { candidate -> scope.launch { controller.downloadAndVerify(candidate) } },
        onInstall = {
            scope.launch {
                when (val preparation = controller.prepareInstall()) {
                    is InstallPreparation.OpenInstaller ->
                        context.startActivity(UpdateInstaller.installIntent(context, preparation.file))
                    InstallPreparation.OpenUnknownAppsSettings ->
                        context.startActivity(UpdateInstaller.unknownAppsIntent(context))
                    InstallPreparation.Denied -> Unit
                }
            }
        },
        onAllow = { context.startActivity(UpdateInstaller.unknownAppsIntent(context)) },
    )
    if (state != UpdateUiState.ChannelClosed) UpdateModePick(mode, app.settings::setUpdateMode)
}

/** What happens by itself when a new version is out; the install itself is always the user's. */
@Composable
internal fun UpdateModePick(
    mode: UpdateMode,
    onPick: (UpdateMode) -> Unit,
) {
    val words = listOf(R.string.update_mode_off, R.string.update_mode_tell, R.string.update_mode_download)
    val detail =
        when (mode) {
            UpdateMode.OFF -> R.string.update_mode_off_detail
            UpdateMode.TELL -> R.string.update_mode_tell_detail
            UpdateMode.DOWNLOAD -> R.string.update_mode_download_detail
        }
    PlainPick(stringResource(R.string.update_mode_title), words.map { stringResource(it) }, mode.ordinal, stringResource(detail)) {
        onPick(UpdateMode.entries[it])
    }
}

/** The part of a release's notes in [language], as plain lines; a release carries them in English and Turkish, each under its own heading. */
internal fun notesIn(
    notes: String,
    language: String,
): String {
    val parts = notes.split(Regex("(?m)^## ")).map { it.trim() }.filter { it.isNotEmpty() }
    val heading = if (language == "tr") "Türkçe" else "English"
    val chosen = parts.firstOrNull { it.startsWith(heading) }?.removePrefix(heading) ?: notes
    return chosen.trim().replace(Regex("(?m)^- "), "• ")
}

/** Where the update stands, in one line, and the one thing that can be done about it now. */
@Composable
internal fun UpdateView(
    state: UpdateUiState,
    onCheck: () -> Unit,
    onDownload: (ReleaseCandidate) -> Unit,
    onInstall: () -> Unit,
    onAllow: () -> Unit,
) {
    val check = stringResource(R.string.about_update_check)
    Column(Modifier.padding(top = Space.md)) {
        when (state) {
            UpdateUiState.ChannelClosed -> PlainLine(check, stringResource(R.string.about_update_channel_closed))
            UpdateUiState.Idle ->
                PlainLine(check, stringResource(R.string.about_update_idle_summary), stringResource(R.string.abt_check), onClick = onCheck)
            UpdateUiState.Checking -> PlainLine(check, stringResource(R.string.about_update_checking))
            UpdateUiState.UpToDate ->
                PlainLine(check, stringResource(R.string.about_update_up_to_date), stringResource(R.string.abt_check), onClick = onCheck)
            is UpdateUiState.Available ->
                UpdateTold(
                    stringResource(R.string.about_update_available, state.candidate.tag),
                    notesIn(state.candidate.notes, LocalConfiguration.current.locales[0].language),
                    stringResource(R.string.about_update_install),
                ) { onDownload(state.candidate) }
            is UpdateUiState.Downloading -> UpdateDownloading(state)
            is UpdateUiState.Ready ->
                UpdateTold(stringResource(R.string.about_update_ready), "", stringResource(R.string.about_update_install_now), onInstall)
            is UpdateUiState.NeedsInstallPermission ->
                UpdateTold(
                    stringResource(R.string.about_update_need_permission),
                    "",
                    stringResource(R.string.about_update_open_settings),
                    onAllow,
                )
            is UpdateUiState.Failed ->
                PlainLine(check, stringResource(state.reason.summaryRes()), stringResource(R.string.abt_again), onClick = onCheck)
        }
    }
}

/** What is new or missing in full, and its action under it. */
@Composable
private fun UpdateTold(
    title: String,
    notes: String,
    action: String,
    onAction: () -> Unit,
) {
    val c = Cp.colors
    Text(title, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodyLarge, color = c.labelPrimary)
    if (notes.isNotBlank()) {
        Text(notes, Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
    }
    MoneyGo(action, Modifier, onClick = onAction)
    HorizontalDivider(color = c.border)
}

@Composable
private fun UpdateDownloading(state: UpdateUiState.Downloading) {
    val c = Cp.colors
    Text(
        if (state.percent >= 0) {
            stringResource(R.string.about_update_downloading, state.percent)
        } else {
            stringResource(R.string.about_update_downloading_unknown)
        },
        Modifier.padding(vertical = Space.sm),
        style = MaterialTheme.typography.bodyLarge,
        color = c.labelPrimary,
    )
    if (state.percent >= 0) {
        LinearProgressIndicator(
            progress = { (state.percent / 100f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = c.accent,
            trackColor = c.border,
        )
    } else {
        LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.border)
    }
}

private fun UpdateFailure.summaryRes(): Int =
    when (this) {
        UpdateFailure.NETWORK -> R.string.about_update_failed_network
        UpdateFailure.MALFORMED_RELEASE -> R.string.about_update_failed_malformed
        UpdateFailure.MISSING_APK -> R.string.about_update_failed_missing_apk
        UpdateFailure.MISSING_SHA256 -> R.string.about_update_failed_missing_sha
        UpdateFailure.TOO_LARGE -> R.string.about_update_failed_too_large
        UpdateFailure.MALFORMED_SHA256_FILE -> R.string.about_update_failed_sha_file
        UpdateFailure.WRONG_PACKAGE -> R.string.about_update_failed_wrong_package
        UpdateFailure.NOT_NEWER -> R.string.about_update_failed_not_newer
        UpdateFailure.SHA256_MISMATCH -> R.string.about_update_failed_sha_mismatch
        UpdateFailure.SIGNING_MISMATCH -> R.string.about_update_failed_signing
        UpdateFailure.UNREADABLE_APK -> R.string.about_update_failed_unreadable
        UpdateFailure.POLICY_DENIED -> R.string.about_update_failed_policy
    }
