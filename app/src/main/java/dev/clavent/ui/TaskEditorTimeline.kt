package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.captionCase
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill

private const val WEEKDAY_FIRST = 1
private const val WEEKDAY_LAST = 7

/** One station on the editor timeline (stitch 23): rail dot and line on the left, caption and card on the right. */
@Composable
internal fun TimelineSection(
    title: String,
    last: Boolean,
    content: @Composable () -> Unit,
) {
    val c = Cp.colors
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max)) {
        Column(
            Modifier.width(Space.xl).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.padding(top = Space.md).size(Space.sm).clip(CircleShape).background(c.accent),
            )
            if (!last) {
                Box(Modifier.width(Space.xxs).weight(1f).background(c.accentSoft))
            }
        }
        Column(
            Modifier.weight(1f).padding(bottom = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Text(
                captionCase(title, locale),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.labelMedium,
                color = c.labelTertiary,
            )
            content()
        }
    }
}

/** A timeline station's card: layer surface, hairline edge, generous padding. */
@Composable
internal fun EditorCard(content: @Composable ColumnScope.() -> Unit) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().clip(Radius.xl).panelFill().hairline(Radius.xl, c.border)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
        content = content,
    )
}

/** Tetikleyici: the trigger read back as one sentence, then the type tiles and that type's fields. */
@Composable
internal fun TriggerSection(
    state: TaskEditorState,
    last: Boolean,
) {
    TimelineSection(stringResource(R.string.task_section_trigger), last) {
        EditorCard {
            TriggerSummary(state)
            if (!state.remindOnly) TriggerTiles(state)
            TriggerFields(state)
            TriggerError(state.error)
            if (state.timed) {
                Text(
                    stringResource(R.string.task_time_zone, java.time.ZoneId.systemDefault().id),
                    style = MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
        }
    }
}

@Composable
private fun TriggerSummary(state: TaskEditorState) {
    val c = Cp.colors
    val context = LocalContext.current
    val summary =
        state.trigger.describe { id, a ->
            when (a.size) {
                0 -> context.getString(id)
                1 -> context.getString(id, a[0])
                else -> context.getString(id, a[0], a[1])
            }
        }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Box(
            Modifier.size(Space.xxl + Space.md).clip(CircleShape).background(c.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(triggerIcon(state.trigger), null, Modifier.size(Space.xl), tint = c.accentText)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(summary, style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
            if (state.type == "notification") {
                Row(
                    Modifier.clip(CircleShape).background(c.bgModule)
                        .padding(horizontal = Space.md, vertical = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    StateDot(c.warn)
                    Text(
                        stringResource(R.string.task_untrusted_text),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun TriggerTiles(state: TaskEditorState) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        listOf(
            Triple("once", R.string.trig_once, CpIcons.Clock),
            Triple("interval", R.string.trig_interval, CpIcons.Refresh),
            Triple("daily", R.string.trig_daily, CpIcons.Clock),
            Triple("weekly", R.string.trig_weekly, CpIcons.Clock),
            Triple("notification", R.string.trig_notification, CpIcons.Bell),
            Triple("event", R.string.trig_event, CpIcons.Bell),
            Triple("manual", R.string.trig_manual, CpIcons.Play),
        ).forEach { (value, label, icon) ->
            TriggerTile(stringResource(label), icon, state.type == value) { state.type = value }
        }
    }
}

@Composable
private fun TriggerFields(state: TaskEditorState) {
    when (state.type) {
        "once" -> {
            PickRow(stringResource(R.string.task_date), state.date.toString()) { state.picker = "date" }
            PickRow(stringResource(R.string.task_time), state.onceTime) { state.picker = "onceTime" }
        }
        "interval" -> {
            Text(stringResource(R.string.task_interval), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                dev.clavent.automation.Schedule.intervalChoices(state.minutes).forEach { m ->
                    CpFilterChip(
                        selected = state.minutes == m,
                        onClick = { state.minutes = m },
                        label = intervalLabel(m),
                    )
                }
            }
        }
        "daily" -> PickRow(stringResource(R.string.task_time), state.time) { state.picker = "time" }
        "weekly" -> {
            val weekdayNames =
                (WEEKDAY_FIRST..WEEKDAY_LAST).map {
                    val day = java.time.DayOfWeek.of(it)
                    day.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
                }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                for ((index, weekdayName) in weekdayNames.withIndex()) {
                    val d = WEEKDAY_FIRST + index
                    val on = d in state.days
                    CpFilterChip(
                        selected = on,
                        onClick = { state.days = if (on) state.days - d else state.days + d },
                        label = weekdayName,
                        multi = true,
                    )
                }
            }
            PickRow(stringResource(R.string.task_time), state.time) { state.picker = "time" }
        }
        "notification" -> NotificationFields(state)
        "event" -> {
            EventKindChips(state)
            // Notification and foreground kinds filter by app; only notification also by text.
            val filtered =
                state.eventKind == dev.clavent.automation.EventKinds.NOTIFICATION ||
                    state.eventKind == dev.clavent.automation.EventKinds.APP_FOREGROUND
            if (filtered) {
                val notif = dev.clavent.automation.EventKinds.NOTIFICATION
                NotificationFields(state, showContains = state.eventKind == notif)
            }
        }
    }
}

/** B6: the device-edge kinds an `event` trigger can wait for. */
@Composable
private fun EventKindChips(state: TaskEditorState) {
    val kinds =
        listOf(
            dev.clavent.automation.EventKinds.NOTIFICATION to R.string.trig_event_notification,
            dev.clavent.automation.EventKinds.APP_FOREGROUND to R.string.trig_event_app,
            dev.clavent.automation.EventKinds.CHARGING to R.string.trig_event_charging,
            dev.clavent.automation.EventKinds.SCREEN_ON to R.string.trig_event_screen_on,
            dev.clavent.automation.EventKinds.SCREEN_OFF to R.string.trig_event_screen_off,
            dev.clavent.automation.EventKinds.NETWORK to R.string.trig_event_network,
        )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        kinds.forEach { (kind, label) ->
            CpFilterChip(
                selected = state.eventKind == kind,
                onClick = { state.eventKind = kind },
                label = stringResource(label),
            )
        }
    }
}

@Composable
private fun NotificationFields(
    state: TaskEditorState,
    showContains: Boolean = true,
) {
    val context = LocalContext.current
    val appLabel =
        remember(state.pkg) {
            state.pkg?.let { dev.clavent.tools.apps.InstalledApps(context).label(it) ?: it }
        }
    PickRow(stringResource(R.string.task_pick_app), appLabel ?: stringResource(R.string.task_any_app)) {
        state.picker = "app"
    }
    if (showContains) {
        OutlinedTextField(
            state.contains,
            { state.contains = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.trig_contains)) },
            singleLine = true,
        )
    }
}
