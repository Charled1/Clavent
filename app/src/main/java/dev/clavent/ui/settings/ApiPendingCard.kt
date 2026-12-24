package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R

/** One service the helper proposed: what it would call, and the way to its definition. */
@Composable
internal fun ApiPendingLine(
    pending: ApiPendingUiState,
    onView: () -> Unit,
) = PlainLine(
    pending.name,
    stringResource(R.string.api_keys_pending_summary, pending.endpointMethod, pending.endpointHostPath, pending.responseFieldCount) +
        " · " + stringResource(R.string.api_keys_pending),
    stringResource(R.string.api_keys_view_definition),
    onClick = onView,
)
