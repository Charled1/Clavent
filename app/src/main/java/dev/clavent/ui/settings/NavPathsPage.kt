package dev.clavent.ui.settings

import android.text.format.DateUtils
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.NavPaths
import dev.clavent.navpaths.RouteState
import dev.clavent.ui.FormPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch

/** Settings → Models → Decision model → "Manage saved routes (N)" (İş 4b): opens the route list. */
@Composable
fun NavPathsRow(nav: NavPaths) {
    var routes by remember { mutableStateOf<List<NavPath>>(emptyList()) }
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(open) { routes = runCatching { nav.list() }.getOrDefault(emptyList()) }
    MoneyGo(stringResource(R.string.nav_manage, routes.size), Modifier) { open = true }
    if (open) NavPathsPage(nav, routes, { routes = it }) { open = false }
}

@Composable
private fun NavPathsPage(
    nav: NavPaths,
    routes: List<NavPath>,
    onChange: (List<NavPath>) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var teaching by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.DisposableEffect(nav) {
        onDispose { nav.demonstration.stop() }
    }

    fun reload() = scope.launch { onChange(runCatching { nav.list() }.getOrDefault(emptyList())) }

    FormPage(stringResource(R.string.nav_routes), onClose) {
        routes.flatMap { route -> route.steps.mapNotNull { it.pkg } }.distinct().forEach { pkg ->
            if (teaching == pkg) {
                MoneyText(stringResource(R.string.demo_explain, nav.appName(pkg)))
                MoneyGo(stringResource(R.string.demo_stop), Modifier) {
                    val steps = nav.demonstration.stop()
                    teaching = null
                    val saved =
                        steps.isNotEmpty() && dev.clavent.chat.SkillDrafts(context.filesDir).save(
                            "demo-" + java.util.UUID.randomUUID().toString().take(12),
                            "User demonstration in $pkg", steps.joinToString("\n"),
                        ) == dev.clavent.chat.SkillDrafts.Saved
                    android.widget.Toast.makeText(context, if (saved) R.string.demo_saved else R.string.demo_empty, android.widget.Toast.LENGTH_LONG).show()
                }
            } else if (teaching == null && nav.canDemonstrate(pkg)) {
                MoneyGo(stringResource(R.string.demo_begin, nav.appName(pkg)), Modifier) {
                    nav.demonstration.begin(pkg)
                    teaching = pkg
                }
            }
            val map = dev.clavent.navpaths.screenMap(routes, pkg)
            if (map.screens.isNotEmpty()) {
                MoneyText(stringResource(R.string.nav_map_stats, nav.appName(pkg), map.screens.size, map.edges.size))
                MoneyGo(stringResource(R.string.nav_map_delete), Modifier) {
                    scope.launch {
                        nav.deleteMap(pkg)
                        reload()
                    }
                }
            }
        }
        NavPathLines(
            routes,
            nav::appName,
            onState = { route, state ->
                scope.launch {
                    nav.setState(route.id, state)
                    reload()
                }
            },
            onDelete = { route ->
                scope.launch {
                    nav.delete(route.id)
                    reload()
                }
            },
            onDeleteAll = { confirm = true },
        )
    }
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

/** Each way: what it does, where it goes, how it stands (E9: a stopped one is never offered), and what can be done with it. */
@Composable
internal fun NavPathLines(
    routes: List<NavPath>,
    appName: (String) -> String,
    onState: (NavPath, RouteState) -> Unit,
    onDelete: (NavPath) -> Unit,
    onDeleteAll: () -> Unit,
) {
    if (routes.isEmpty()) MoneyText(stringResource(R.string.nav_empty))
    routes.forEach { route ->
        val stopped = route.state == RouteState.SUSPENDED
        MoneySection(route.request + if (route.state == RouteState.ACTIVE) "  /route ${route.id}" else "", route.labels().joinToString(" › ")) {
            Text(
                stringResource(
                    R.string.nav_stands,
                    appName(route.pkg),
                    stringResource(
                        when (route.state) {
                            RouteState.TRIAL -> R.string.nav_state_trial
                            RouteState.ACTIVE -> R.string.nav_state_active
                            RouteState.SUSPENDED -> R.string.nav_state_suspended
                        },
                    ),
                    DateUtils.getRelativeTimeSpanString(route.lastUsedAt).toString(),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (stopped) Cp.colors.warn else Cp.colors.labelSecondary,
            )
            PlainActs {
                MoneyGo(stringResource(if (stopped) R.string.nav_activate else R.string.nav_suspend), Modifier) {
                    onState(route, if (stopped) RouteState.ACTIVE else RouteState.SUSPENDED)
                }
                MoneyGo(stringResource(R.string.nav_delete), Modifier, Cp.colors.error) { onDelete(route) }
            }
        }
    }
    if (routes.isNotEmpty()) MoneyGo(stringResource(R.string.nav_delete_all), Modifier.padding(top = Space.lg), Cp.colors.error, onDeleteAll)
}
