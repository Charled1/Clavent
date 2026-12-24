package dev.clavent.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.NavPaths
import dev.clavent.navpaths.RouteState
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.launch

/** Settings → Models → Decision model → "Manage saved routes (N)" (İş 4b): opens the route list. */
@Composable
fun NavPathsRow(nav: NavPaths) {
    var routes by remember { mutableStateOf<List<NavPath>>(emptyList()) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { routes = runCatching { nav.list() }.getOrDefault(emptyList()) }
    MoneyGo(stringResource(R.string.nav_manage, routes.size), Modifier) { open = true }
    if (open) NavPathsDialog(nav, routes, { routes = it }) { open = false }
}

@Composable
private fun NavPathsDialog(
    nav: NavPaths,
    routes: List<NavPath>,
    onChange: (List<NavPath>) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    fun reload() = scope.launch { onChange(runCatching { nav.list() }.getOrDefault(emptyList())) }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.nav_routes)) },
        text = {
            if (routes.isEmpty()) {
                Text(stringResource(R.string.nav_empty), style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(routes, key = { it.id }) { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(nav.appName(r.pkg), style = MaterialTheme.typography.titleSmall)
                                Text(r.request, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                Text(
                                    r.labels().joinToString(" › "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Cp.colors.labelTertiary,
                                    maxLines = 2,
                                )
                                Text(
                                    DateUtils.getRelativeTimeSpanString(r.lastUsedAt).toString(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Cp.colors.labelTertiary,
                                )
                                // E9: trial until a full replay, suspended after a failed one (never offered then).
                                Text(
                                    stringResource(
                                        when (r.state) {
                                            RouteState.TRIAL -> R.string.nav_state_trial
                                            RouteState.ACTIVE -> R.string.nav_state_active
                                            RouteState.SUSPENDED -> R.string.nav_state_suspended
                                        },
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (r.state == RouteState.SUSPENDED) Cp.colors.error else Cp.colors.accentText,
                                )
                            }
                            val suspended = r.state == RouteState.SUSPENDED
                            TextButton(onClick = {
                                scope.launch {
                                    nav.setState(r.id, if (suspended) RouteState.ACTIVE else RouteState.SUSPENDED)
                                    reload()
                                }
                            }) { Text(stringResource(if (suspended) R.string.nav_activate else R.string.nav_suspend)) }
                            TextButton(onClick = {
                                scope.launch {
                                    nav.delete(r.id)
                                    reload()
                                }
                            }) { Text(stringResource(R.string.nav_delete)) }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_close)) } },
        dismissButton = {
            if (routes.isNotEmpty()) TextButton(onClick = { confirm = true }) { Text(stringResource(R.string.nav_delete_all)) }
        },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            text = { Text(stringResource(R.string.nav_delete_all_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = false
                    scope.launch {
                        nav.deleteAll()
                        reload()
                    }
                }) { Text(stringResource(R.string.nav_delete_all)) }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}
