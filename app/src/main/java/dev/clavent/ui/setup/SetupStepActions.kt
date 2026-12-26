package dev.clavent.ui.setup

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.setup.SetupLinks
import dev.clavent.setup.SetupStep
import dev.clavent.setup.ShizukuSetup
import dev.clavent.setup.hasWirelessDebugging
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.ui.settings.AutostartButton
import dev.clavent.ui.settings.BatteryRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space

@Composable
internal fun StepActions(
    step: SetupStep,
    shizuku: ShizukuSetup,
    onModels: () -> Unit,
    onRecheck: () -> Unit,
) {
    when (step) {
        SetupStep.MODEL ->
            CpButton(
                stringResource(R.string.setup_add_model),
                onModels,
                Modifier.fillMaxWidth(),
            )
        SetupStep.SHIZUKU -> ShizukuActions(shizuku, onRecheck)
        SetupStep.BACKGROUND -> {
            BatteryRow(false)
            AutostartButton()
        }
    }
}

@Composable
private fun ShizukuActions(
    shizuku: ShizukuSetup,
    onRecheck: () -> Unit,
) {
    val context = LocalContext.current
    when (shizuku) {
        ShizukuSetup.NOT_INSTALLED, ShizukuSetup.UNSUPPORTED -> ShizukuInstallActions(shizuku, onRecheck, context)
        ShizukuSetup.NOT_RUNNING -> ShizukuStartActions(onRecheck, context)
        ShizukuSetup.NO_PERMISSION ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpButton(
                    stringResource(R.string.shizuku_request),
                    { ShizukuShell.requestPermission() },
                    Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onRecheck) { Text(stringResource(R.string.setup_recheck)) }
            }
        ShizukuSetup.READY -> TextButton(onClick = onRecheck) { Text(stringResource(R.string.setup_recheck)) }
    }
}

@Composable
private fun ShizukuInstallActions(
    shizuku: ShizukuSetup,
    onRecheck: () -> Unit,
    context: Context,
) {
    val colors = Cp.colors
    Text(
        stringResource(
            if (shizuku == ShizukuSetup.UNSUPPORTED) {
                R.string.shizuku_unsupported
            } else {
                R.string.setup_shizuku_not_installed
            },
        ),
        style = MaterialTheme.typography.bodySmall,
        color = colors.labelPrimary,
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        CpButton(
            stringResource(R.string.setup_shizuku_download),
            { openUrl(context, SetupLinks.SHIZUKU_NEXT_RELEASES) },
            Modifier.weight(1f),
        )
        CpButton(
            stringResource(R.string.setup_shizuku_play),
            { openUrl(context, SetupLinks.SHIZUKU_PLAY) },
            Modifier.weight(1f),
            primary = false,
        )
    }
    TextButton(onClick = onRecheck) { Text(stringResource(R.string.setup_recheck)) }
}

@Composable
private fun ShizukuStartActions(
    onRecheck: () -> Unit,
    context: Context,
) {
    val colors = Cp.colors
    Text(
        stringResource(if (hasWirelessDebugging()) R.string.setup_shizuku_start_steps else R.string.setup_shizuku_cable_steps),
        style = MaterialTheme.typography.bodySmall,
        color = colors.labelSecondary,
    )
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        CpButton(
            stringResource(R.string.setup_shizuku_open),
            {
                SetupLinks.SHIZUKU_PACKAGES
                    .firstNotNullOfOrNull { context.packageManager.getLaunchIntentForPackage(it) }
                    ?.let(context::startActivity)
            },
            Modifier.weight(1f),
        )
        CpButton(
            stringResource(R.string.setup_recheck),
            onRecheck,
            Modifier.weight(1f),
            primary = false,
        )
    }
}
