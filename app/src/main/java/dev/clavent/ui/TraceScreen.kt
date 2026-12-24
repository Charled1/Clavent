package dev.clavent.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.trace.TraceRun
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.Motion
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.RowIcon
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** Durable, user-facing run traces for chats and automation tasks. */
@Composable
fun TraceScreen(
    app: ClaventApp,
    onClose: () -> Unit,
) {
    val runs by app.traces.runs.collectAsState()
    var opened by remember { mutableStateOf<String?>(null) }
    val selected = runs.firstOrNull { it.id == opened }
    var details by remember(selected) { mutableStateOf<TraceRun?>(null) }
    LaunchedEffect(selected) {
        details = selected?.id?.let { id -> withContext(Dispatchers.IO) { app.traces.get(id) } }
    }
    androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = Cp.colors.bgBase) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            dev.clavent.ui.theme.CpTopBar(
                stringResource(R.string.nav_traces),
                leading = {
                    dev.clavent.ui.theme.CpIconButton(
                        dev.clavent.ui.theme.CpIcons.ArrowBack,
                        stringResource(R.string.back),
                        onClose,
                        tint = Cp.colors.labelPrimary,
                    )
                },
            )
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = Space.lg, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                if (runs.isEmpty()) {
                    item { GroupCard { CardNote(stringResource(R.string.trace_empty)) } }
                }
                items(runs, key = { it.id }) { run ->
                    TraceCard(if (opened == run.id) details ?: run else run, opened == run.id) {
                        opened = if (opened == run.id) null else run.id
                    }
                }
            }
        }
    }
}

@Composable
private fun TraceCard(
    run: TraceRun,
    open: Boolean,
    onClick: () -> Unit,
) {
    val duration = ((run.endedAt ?: System.currentTimeMillis()) - run.startedAt).coerceAtLeast(0)
    val status = stringResource(dev.clavent.trace.traceStatus(run))
    val tokens = androidx.compose.ui.res.pluralStringResource(R.plurals.tokens, run.tokens.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), run.tokens)
    val cost = run.costUsd?.takeIf { it > 0 }?.let { " · $" + String.format(java.util.Locale.US, "%.2f", it) }.orEmpty()
    Group(null) {
        Column(Modifier.animateContentSize(Motion.move())) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = Space.lg, vertical = Space.md),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                val c = Cp.colors
                when {
                    run.endedAt == null -> RowIcon(CpIcons.Clock, c.accentText)
                    run.stopped -> RowIcon(CpIcons.Stop, c.labelSecondary)
                    run.isError -> RowIcon(CpIcons.Warning, c.error)
                    else -> RowIcon(CpIcons.Check, c.success)
                }
                RowText(run.title, "$status · ${duration / 1000}s · $tokens$cost", Modifier.weight(1f))
                Icon(if (open) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.size(18.dp), tint = c.labelTertiary)
            }
            if (open) {
                RowDivider()
                TraceDetails(run)
            }
        }
    }
}

@Composable
private fun TraceDetails(run: TraceRun) {
    run.steps.forEach { step ->
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm)) {
            Text(
                "${step.kind}${step.name?.let { " · $it" }.orEmpty()}" +
                    (step.durationMs?.let { " · ${it}ms" }.orEmpty()),
                style = MaterialTheme.typography.labelMedium,
                color = if (step.isError) Cp.colors.error else Cp.colors.labelSecondary,
            )
            step.detail?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                    maxLines = 8,
                )
            }
        }
    }
    Text(
        stringResource(
            R.string.trace_started,
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(run.startedAt)),
        ),
        Modifier.padding(horizontal = Space.lg, vertical = Space.md),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.labelTertiary,
    )
}
