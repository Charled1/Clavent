package dev.clavent.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.selfadb.SelfAdbGrantState
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.selfadb.SelfAdbState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * ADR-0063 fallback entry: shown beside the Shizuku steps so a phone without Shizuku can still
 * pair Clavent's own link.
 */
@Composable
internal fun selfAdbFallbackEntry() {
    val context = LocalContext.current
    val state by SelfAdbLink.state.collectAsState()
    val enabled by SelfAdbLink.enabled.collectAsState()
    val grantState by SelfAdbLink.grantState.collectAsState()
    val scope = rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(stringResource(R.string.setup_selfadb_title), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.setup_selfadb_desc),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                stringResource(R.string.setup_selfadb_enabled),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            CpSwitch(checked = enabled, onCheckedChange = { SelfAdbLink.setEnabled(it) })
        }
        if (!enabled) {
            Text(
                stringResource(R.string.setup_selfadb_status_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
        Text(
            stringResource(selfAdbStatusRes(state)),
            style = MaterialTheme.typography.bodySmall,
        )
        if (state != SelfAdbState.UNSUPPORTED) {
            CpButton(
                stringResource(R.string.setup_selfadb_pair),
                onClick = { SelfAdbPairingNotifier.show(context) },
                enabled = enabled,
            )
            CpButton(stringResource(R.string.setup_selfadb_open_wireless), onClick = { openWirelessDebugging(context) }, primary = false)
        }
        selfAdbGrantControls(state, enabled, grantState)
        if (state == SelfAdbState.PAIRED) {
            CpButton(
                stringResource(R.string.setup_selfadb_forget),
                onClick = { scope.launch(Dispatchers.IO) { SelfAdbLink.forget() } },
                primary = false,
                danger = true,
            )
        }
    }
}

/** Resource for the link-state line in the fallback entry. */
private fun selfAdbStatusRes(state: SelfAdbState): Int =
    when (state) {
        SelfAdbState.UNSUPPORTED -> R.string.setup_selfadb_status_unsupported
        SelfAdbState.UNPAIRED -> R.string.setup_selfadb_status_unpaired
        SelfAdbState.PAIRING -> R.string.setup_selfadb_status_pairing
        SelfAdbState.PAIRED -> R.string.setup_selfadb_status_paired
        SelfAdbState.FAILED -> R.string.setup_selfadb_status_failed
    }

/** Resource for the grant outcome line, or null while nothing has been attempted yet. */
private fun grantStatusRes(grantState: SelfAdbGrantState): Int? =
    when (grantState) {
        SelfAdbGrantState.GRANTED -> R.string.setup_selfadb_grant_granted
        SelfAdbGrantState.FAILED -> R.string.setup_selfadb_grant_failed
        SelfAdbGrantState.GRANTING -> R.string.setup_selfadb_grant_granting
        SelfAdbGrantState.UNKNOWN -> null
    }

/**
 * The one-time permission grant controls: the button is the user's explicit tap that starts the
 * grant (never a silent step after pairing, ADR-0063 item 7), and the line below it reports the
 * outcome the link recorded.
 */
@Composable
private fun selfAdbGrantControls(
    state: SelfAdbState,
    enabled: Boolean,
    grantState: SelfAdbGrantState,
) {
    val scope = rememberCoroutineScope()
    if (state == SelfAdbState.PAIRED && grantState != SelfAdbGrantState.GRANTED) {
        CpButton(
            stringResource(R.string.setup_selfadb_grant),
            onClick = { scope.launch { SelfAdbLink.grantWriteSecureSettings() } },
            enabled = enabled && grantState != SelfAdbGrantState.GRANTING,
        )
    }
    val grantStatus = grantStatusRes(grantState)
    if (grantStatus != null && state == SelfAdbState.PAIRED) {
        Text(
            stringResource(grantStatus),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
        )
    }
}
