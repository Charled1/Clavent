package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.R
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.DayLabel
import dev.clavent.proactive.HabitDrafts
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.SectionHeader
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import java.text.DateFormat
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import dev.clavent.proactive.R as PR

private const val MINUTE_MS = 60_000L
private const val HOUR_MS = 3_600_000L
private const val HOURS_PER_DAY = 24
private const val EXPAND_MIN_CHARS = 160
private const val EXPAND_MIN_LINES = 3
private const val COLLAPSED_LINES = 4

/** Where a card came from: its icon and label on the card (user 2026-11-30). */
enum class ProactiveTopic {
    BUDGET,
    FUTURES,
    MESSAGES,
    CAMPAIGN,
    TASK,
    OTHER,

    ;

    companion object {
        fun of(
            kind: String,
            task: Boolean,
        ): ProactiveTopic {
            if (task) return TASK
            val k = kind.lowercase()
            return when {
                listOf("saving", "bill", "budget", "spend").any { it in k } -> BUDGET
                listOf("paper", "real", "futures", "balance").any { it in k } -> FUTURES
                listOf("unread", "missed", "call", "message").any { it in k } -> MESSAGES
                "campaign" in k -> CAMPAIGN
                else -> OTHER
            }
        }
    }
}

private fun topicOf(card: ProactiveCard): Pair<ImageVector, Int> {
    val topic = ProactiveTopic.of(card.kind, card.source == CardSource.TASK)
    return when (topic) {
        ProactiveTopic.BUDGET -> CpIcons.Wallet to PR.string.proactive_source_budget
        ProactiveTopic.FUTURES -> CpIcons.Chart to R.string.nav_futures
        ProactiveTopic.MESSAGES -> CpIcons.Bell to PR.string.proactive_topic_messages
        ProactiveTopic.CAMPAIGN -> CpIcons.Globe to PR.string.proactive_source_campaigns
        ProactiveTopic.TASK -> CpIcons.Clock to PR.string.proactive_topic_task
        ProactiveTopic.OTHER -> CpIcons.Bell to PR.string.proactive_title
    }
}

@Composable
internal fun CardRow(
    card: ProactiveCard,
    now: Long,
    actions: ProactiveCardActions,
) {
    var expanded by remember(card.id) { mutableStateOf(false) }
    var whyOpen by remember(card.id) { mutableStateOf(false) }
    FeedCard {
        CardHeader(card, now)
        Text(card.title, style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        CardBody(card, expanded) { expanded = !expanded }
        CardActionsRow(card, actions) { whyOpen = true }
    }
    if (whyOpen) {
        ProactiveWhySheet(
            card,
            onMute = {
                actions.onMute(card)
                whyOpen = false
            },
            onDismiss = { whyOpen = false },
        )
    }
}

@Composable
private fun CardHeader(
    card: ProactiveCard,
    now: Long,
) {
    val c = Cp.colors
    val (icon, label) = topicOf(card)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(CircleShape).background(c.bgModule)
                .padding(horizontal = Space.md, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Icon(icon, null, Modifier.size(Space.md), tint = c.labelPrimary)
            Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = c.labelPrimary)
        }
        Box(Modifier.weight(1f))
        if (card.route == Route.NOTIFY) StateDot(c.accent)
        Text(
            proactiveRelativeText(card.createdAt, now),
            Modifier.padding(start = Space.sm),
            style = MaterialTheme.typography.labelMedium,
            color = c.labelTertiary,
        )
    }
}

@Composable
internal fun proactiveRelativeText(
    createdAt: Long,
    now: Long,
): String {
    val relative = proactiveRelative(createdAt, now)
    return when (relative.kind) {
        ProactiveRelativeKind.JUST_NOW -> stringResource(PR.string.proactive_relative_just_now)
        ProactiveRelativeKind.MINUTES -> stringResource(PR.string.proactive_relative_minutes, relative.amount)
        ProactiveRelativeKind.HOURS -> stringResource(PR.string.proactive_relative_hours, relative.amount)
        ProactiveRelativeKind.OLDER ->
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(createdAt))
    }
}

@Composable
private fun CardBody(
    card: ProactiveCard,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    if (card.body.isBlank()) return
    val codeBg = Cp.colors.codeBlock
    val link = Cp.colors.accent
    if (expanded) {
        MarkdownText(card.body)
    } else {
        Text(
            remember(card.body, codeBg, link) { Markdown.inline(card.body.trim(), codeBg, link) },
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelSecondary,
            maxLines = COLLAPSED_LINES,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (card.body.length > EXPAND_MIN_CHARS || card.body.count { it == '\n' } > EXPAND_MIN_LINES) {
        Text(
            stringResource(if (expanded) PR.string.proactive_less else PR.string.proactive_expand),
            Modifier.clip(Radius.sm).clickable(role = Role.Button, onClick = onToggleExpand).padding(vertical = Space.sm),
            style = MaterialTheme.typography.labelLarge,
            color = Cp.colors.accentText,
        )
    }
}

@Composable
private fun CardActionsRow(
    card: ProactiveCard,
    actions: ProactiveCardActions,
    onWhy: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(top = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        val habit =
            card.kind.startsWith(Kinds.HABIT_PREFIX) && card.action?.startsWith(HabitDrafts.ACTION_PREFIX) == true
        if (habit) {
            HabitActionsRow(card, actions)
        } else {
            if (card.prompt != null) {
                CpButton(
                    stringResource(PR.string.proactive_open_chat),
                    { actions.onOpen(card) },
                    Modifier.weight(1f),
                )
            }
            // U4: missed-call call-back opens the dialer with the number (the user still presses call).
            card.action?.let {
                CpButton(
                    stringResource(PR.string.proactive_call_back),
                    { actions.onCallBack(card) },
                    primary = false,
                )
            }
        }
        // A habit card says "not now" instead of "skip"; its rarer choices wait in the menu so the row fits one line.
        if (!habit) {
            CpButton(stringResource(PR.string.proactive_skip), { actions.onDismiss(card) }, primary = false)
            TextButton(onClick = onWhy) { Text(stringResource(PR.string.proactive_why_action)) }
            if (card.prompt == null) Spacer(Modifier.weight(1f))
        }
        Box {
            CpIconButton(
                CpIcons.MoreVertical,
                stringResource(PR.string.proactive_more),
                { menu = true },
                tint = Cp.colors.labelTertiary,
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (habit) {
                    DropdownMenuItem(text = { Text(stringResource(PR.string.proactive_why_action)) }, onClick = {
                        menu = false
                        onWhy()
                    })
                    DropdownMenuItem(text = { Text(stringResource(PR.string.proactive_habit_never)) }, onClick = {
                        menu = false
                        actions.onNeverHabit(card)
                    })
                }
                DropdownMenuItem(text = { Text(stringResource(PR.string.proactive_mute)) }, onClick = {
                    menu = false
                    actions.onMute(card)
                })
            }
        }
    }
}

/** How long ago a card arrived, bucketed for the relative label on its header. */
internal enum class ProactiveRelativeKind { JUST_NOW, MINUTES, HOURS, OLDER }

internal data class ProactiveRelative(
    val kind: ProactiveRelativeKind,
    val amount: Int,
)

internal fun proactiveRelative(
    createdAt: Long,
    now: Long,
): ProactiveRelative {
    val diff = now - createdAt
    return when {
        diff < MINUTE_MS -> ProactiveRelative(ProactiveRelativeKind.JUST_NOW, 0)
        diff < HOUR_MS -> ProactiveRelative(ProactiveRelativeKind.MINUTES, (diff / MINUTE_MS).toInt())
        diff < HOUR_MS * HOURS_PER_DAY -> ProactiveRelative(ProactiveRelativeKind.HOURS, (diff / HOUR_MS).toInt())
        else -> ProactiveRelative(ProactiveRelativeKind.OLDER, 0)
    }
}

@Composable
internal fun HistoryDayHeader(label: DayLabel) {
    val text =
        when (label) {
            DayLabel.Today -> stringResource(PR.string.proactive_today)
            DayLabel.Yesterday -> stringResource(PR.string.proactive_yesterday)
            is DayLabel.Date -> label.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
    SectionHeader(text)
}

/** Kur / Şimdi değil for a habit card (the draft opens in the editor; nothing is created). */
@Composable
private fun RowScope.HabitActionsRow(
    card: ProactiveCard,
    actions: ProactiveCardActions,
) {
    CpButton(
        stringResource(PR.string.proactive_habit_setup),
        { actions.onSetupHabit(card) },
        Modifier.weight(1f),
    )
    CpButton(
        stringResource(PR.string.proactive_habit_not_now),
        { actions.onSnoozeHabit(card) },
        primary = false,
    )
}
