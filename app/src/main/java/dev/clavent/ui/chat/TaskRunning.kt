package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.RESULT_WITHHELD
import dev.clavent.chat.Receipt
import dev.clavent.chat.receipt
import dev.clavent.mcp.PauseGate
import dev.clavent.quick.StopAllActivity
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline

private const val STEP_DETAIL_MAX = 2500
private const val EXPANDED_ROTATION = 180f

/** Stitch 22: the "Durdur" pill at the chat header's top right while a task runs. */
@Composable
internal fun TaskRunningStopPill(onStop: () -> Unit) {
    val c = Cp.colors
    val label = stringResource(R.string.chat_stop)
    Box(
        Modifier.heightIn(min = Space.touch).testTag("task-running-stop")
            .clip(Radius.xl).background(c.accentSoft)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onStop)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = c.accentText, maxLines = 1)
    }
}

/** What the personal agent's stop does: nothing runs, only this chat does (stop at once), or tasks run too (ask first). */
internal enum class AgentStop { NONE, NOW, ASK }

internal fun agentStop(
    busy: Boolean,
    jobs: Int,
    tasks: Int,
): AgentStop =
    when {
        tasks > 0 -> AgentStop.ASK
        busy || jobs > 0 -> AgentStop.NOW
        else -> AgentStop.NONE
    }

/** The personal agent's full stop: its turn and background jobs at once; with tasks running it asks, as those stop too. */
internal fun personalAgentStop(
    app: ClaventApp,
    stop: AgentStop,
): (() -> Unit)? =
    when (stop) {
        AgentStop.NONE -> null
        AgentStop.NOW -> app::stopEverything
        AgentStop.ASK -> ({ app.startActivity(StopAllActivity.intent(app)) })
    }

/** The header stop, with the composer's old stop rule: a paused run stops everything, else the chat turn. */
@Composable
internal fun chatStop(app: ClaventApp): () -> Unit {
    val paused by PauseGate.shared.paused.collectAsState()
    return { if (paused) app.stopEverything() else app.chat.stop() }
}

/**
 * Stitch 22: one live step — status mark, the step in plain words, the tool name as a monospace
 * chip and an "Ayrıntı" expander for the step's result.
 */
@Composable
internal fun TaskStepRow(t: ChatItem.Tool) {
    val c = Cp.colors
    var open by remember(t.key) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            TaskStepStatus(t)
            Text(
                spoken(StepVoice.of(t.name, t.summary), now = !t.done),
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color =
                    when (t.receipt()) {
                        Receipt.FAILED -> c.error
                        Receipt.UNKNOWN -> if (t.done) c.warn else c.labelPrimary
                        Receipt.RETURNED -> c.labelPrimary
                    },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TaskStepMetaRow(t, open) { open = !open }
        ToolFilePreview(t.image, t.filePath, t.fileMime)
        if (open) TaskStepDetail(t)
    }
}

/** Green circled check, red circled cross, or the violet dot of the step under way. */
@Composable
private fun TaskStepStatus(t: ChatItem.Tool) {
    val c = Cp.colors
    Box(Modifier.size(Space.xl), contentAlignment = Alignment.Center) {
        when {
            t.receipt() == Receipt.FAILED -> TaskStepMark(CpIcons.Close, c.error)
            !t.done && t.receipt() == Receipt.UNKNOWN -> StateDot(c.accent, 9.dp)
            t.receipt() == Receipt.UNKNOWN -> StateDot(c.warn, 9.dp)
            else -> TaskStepMark(CpIcons.Check, c.success)
        }
    }
}

@Composable
private fun TaskStepMark(
    icon: ImageVector,
    tint: Color,
) {
    Box(
        Modifier.size(18.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(12.dp), tint = tint)
    }
}

/** The monospace tool chip and, below right, the step's "Ayrıntı" expander. */
@Composable
private fun TaskStepMetaRow(
    t: ChatItem.Tool,
    open: Boolean,
    onToggleDetails: () -> Unit,
) {
    val c = Cp.colors
    val withheld = t.result == RESULT_WITHHELD
    val hasDetail = !withheld && (!t.result.isNullOrBlank() || t.summary.isNotBlank()) || t.image != null || t.filePath != null
    Row(
        Modifier.fillMaxWidth().padding(start = Space.xl + Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            t.name.substringAfterLast("__"),
            Modifier.clip(Radius.sm).background(c.bgModule).hairline(Radius.sm, c.border)
                .padding(horizontal = Space.sm, vertical = Space.xxs),
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = c.labelSecondary,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        if (hasDetail) {
            val detailsLabel = stringResource(R.string.task_step_details)
            Row(
                Modifier.heightIn(min = Space.xxl).testTag("task-step-details-${t.key}")
                    .clip(Radius.sm)
                    .clickable(role = Role.Button, onClickLabel = detailsLabel, onClick = onToggleDetails)
                    .padding(horizontal = Space.xs, vertical = Space.xxs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xxs),
            ) {
                Text(detailsLabel, style = MaterialTheme.typography.labelMedium, color = c.labelTertiary, maxLines = 1)
                Icon(
                    CpIcons.ChevronDown,
                    null,
                    Modifier.size(14.dp).rotate(if (open) EXPANDED_ROTATION else 0f),
                    tint = c.labelTertiary,
                )
            }
        }
    }
}

/** The expanded step: its result (or input summary) in the code block. */
@Composable
private fun TaskStepDetail(t: ChatItem.Tool) {
    val c = Cp.colors
    Text(
        (t.result ?: t.summary).take(STEP_DETAIL_MAX),
        Modifier.fillMaxWidth().padding(start = Space.xl + Space.xs).clip(Radius.md)
            .background(c.codeBlock).hairline(Radius.md, c.border).padding(Space.md),
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = c.labelSecondary,
    )
}
