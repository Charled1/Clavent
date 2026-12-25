package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.proactive.AppChoice
import dev.clavent.proactive.ProactiveApps
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.tools.notify.NotificationStore
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import dev.clavent.proactive.R as PR

private const val WEEK_MS = 7 * 24 * 3600_000L
private const val SEARCH_FROM = 8

/**
 * E6 consent (spec 2026-11-28-proactive-consent-design): what is read, where it goes, the daily cap, and the app list with
 * our pre-tick estimate. [turningOn]: saving also switches Proactive on; cancelling leaves it as it was.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProactiveConsentSheet(
    app: ClaventApp,
    turningOn: Boolean,
    onDismiss: () -> Unit,
) {
    val s = app.settings
    val context = LocalContext.current
    val decision by s.decision.collectAsState()
    val cap by s.proactiveDailyRequests.collectAsState()
    val saved = s.proactiveApps.value
    var choices by remember { mutableStateOf<List<AppChoice>?>(null) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val list =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val entries =
                    NotificationStore.shared.recent(200) +
                        runCatching { app.notificationLog.recent(Instant.ofEpochMilli(now), 7 * 24) }.getOrDefault(emptyList())
                val labels = InstalledApps(context)
                val found = ProactiveApps.suggest(entries, now - WEEK_MS, context.packageName) { labels.label(it) }
                // Apps chosen earlier stay listed even if they have been quiet this week.
                val quiet = saved.orEmpty().filter { p -> found.none { it.pkg == p } }.map { AppChoice(it, labels.label(it) ?: it, true) }
                quiet + found
            }
        choices = list
        picked = saved ?: list.filter { it.suggested }.map { it.pkg }.toSet()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(PR.string.proactive_consent_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(PR.string.proactive_consent_reads))
            Text(stringResource(if (decision.enabled) PR.string.proactive_consent_where_model else PR.string.proactive_consent_where_local))
            Text(stringResource(PR.string.proactive_consent_cap, cap), color = Cp.colors.labelSecondary)
            val list = choices
            if (list != null && list.isEmpty()) Text(stringResource(PR.string.proactive_consent_empty), color = Cp.colors.labelTertiary)
            if (!list.isNullOrEmpty()) {
                Text(stringResource(PR.string.proactive_consent_estimate), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                if (list.size >= SEARCH_FROM) {
                    OutlinedTextField(
                        query,
                        { query = it },
                        Modifier.fillMaxWidth(),
                        label = { Text(stringResource(PR.string.proactive_consent_search)) },
                        singleLine = true,
                    )
                }
                val shown = list.filter { query.isBlank() || it.label.contains(query.trim(), ignoreCase = true) }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(shown, key = { it.pkg }) { c ->
                        val on = c.pkg in picked
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = Space.touch)
                                .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + c.pkg else picked - c.pkg },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null)
                            Text(c.label, Modifier.padding(start = 12.dp))
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text(stringResource(PR.string.proactive_consent_cancel)) }
                CpButton(
                    stringResource(if (turningOn) PR.string.proactive_consent_turn_on else PR.string.proactive_consent_save),
                    onClick = {
                        s.setProactiveApps(picked)
                        if (turningOn) s.setProactiveEnabled(true)
                        onDismiss()
                    },
                    enabled = choices != null,
                )
            }
        }
    }
}
