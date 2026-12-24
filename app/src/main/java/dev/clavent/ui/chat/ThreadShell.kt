package dev.clavent.ui.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.SettingsRow
import dev.clavent.ui.theme.Space

@Composable
internal fun ThreadPulse(green: Boolean) {
    val motion = rememberInfiniteTransition(label = "activity")
    val opacity by motion.animateFloat(
        initialValue = MIN_OPACITY,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(PULSE_MS), RepeatMode.Reverse),
        label = "pulse",
    )
    Box(Modifier.size(8.dp).alpha(opacity).background(if (green) Cp.colors.success else Cp.colors.accent, CircleShape))
}

@Composable
internal fun ThreadBar(
    count: Int,
    calm: Boolean,
    onNavigate: (Destination) -> Unit,
    onHome: () -> Unit,
    /** Shown as "Durdur" while the agent works; null = nothing to stop. */
    onStop: (() -> Unit)? = null,
    menu: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().background(Cp.colors.bgBase.copy(alpha = BAR_ALPHA)).padding(start = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Image(
            painterResource(R.drawable.ic_clavent),
            null,
            Modifier.size(40.dp).background(Cp.colors.bgLayer1, RoundedCornerShape(12.dp)).padding(1.dp),
        )
        // The logo stands for the name when the count and the stop share the row.
        if (onStop != null && count > 0) {
            Spacer(Modifier.weight(1f))
        } else {
            Text(
                stringResource(R.string.app_name),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (count > 0) {
            TextButton(onClick = { onNavigate(Destination.AUTOMATION) }) {
                ThreadPulse(calm)
                Spacer(Modifier.width(Space.sm))
                Text(stringResource(if (calm) R.string.thread_quiet_count else R.string.thread_count, count), maxLines = 1)
            }
        }
        if (onStop != null) TaskRunningStopPill(onStop)
        CpIconButton(CpIcons.Grid, stringResource(R.string.thread_home), onHome)
        CpIconButton(CpIcons.Menu, stringResource(R.string.thread_areas), menu)
    }
}

@Composable
internal fun AreasDrawer(
    open: Boolean,
    navigate: (Destination) -> Unit,
    onHome: () -> Unit,
    /** Hedefler has its own row; the user may keep it under Proaktif instead. */
    goals: Boolean = true,
    onNotebook: () -> Unit = {},
    history: @Composable () -> Unit,
) {
    var showHistory by remember(open) { mutableStateOf(false) }
    if (showHistory) {
        history()
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(Space.lg)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ModalNavigationDrawer keeps its content composed even when it is off screen.
            LiveCompanion(Modifier.size(56.dp), dev.clavent.assistant.VoiceOrbState.IDLE, animate = open)
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        }
        DrawerLink(R.string.thread_home, CpIcons.Grid) { onHome() }
        DrawerLink(R.string.thread_personal_agent, CpIcons.Chat) { navigate(Destination.CHAT) }
        val context = androidx.compose.ui.platform.LocalContext.current
        DrawerLink(R.string.clavent_live, CpIcons.Mic) {
            context.startActivity(dev.clavent.assistant.VoiceModeActivity.live(context))
        }
        DrawerLink(R.string.thread_history, CpIcons.Clock) { showHistory = true }
        DrawerLink(R.string.jobs_background, CpIcons.Check) { navigate(Destination.AUTOMATION) }
        if (goals) DrawerLink(R.string.goals_title, CpIcons.ListChecks) { navigate(Destination.GOALS) }
        DrawerGroup(R.string.thread_areas)
        DrawerLink(R.string.thread_budget, CpIcons.Wallet) { navigate(Destination.BUDGET) }
        DrawerLink(R.string.nav_futures, CpIcons.Chart) { navigate(Destination.FUTURES) }
        DrawerLink(R.string.thread_health, CpIcons.Heart) { navigate(Destination.HEALTH) }
        DrawerLink(R.string.thread_sports, CpIcons.Ball) { navigate(Destination.SPORTS) }
        DrawerLink(R.string.opp_title, CpIcons.Bulb) { navigate(Destination.OPPORTUNITY) }
        DrawerLink(R.string.apps_title, CpIcons.Layers) { navigate(Destination.APPS) }
        DrawerGroup(R.string.cl_personal)
        DrawerLink(R.string.page_notes, CpIcons.Notebook, onNotebook)
        DrawerLink(R.string.thread_settings, CpIcons.Sliders) { navigate(Destination.SETTINGS) }
    }
}

@Composable
private fun DrawerGroup(label: Int) {
    Text(
        stringResource(label),
        Modifier.padding(top = Space.lg, bottom = Space.xs),
        style = MaterialTheme.typography.labelLarge,
        color = Cp.colors.accentText,
    )
}

@Composable
private fun DrawerLink(
    label: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    click: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = click),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint = Cp.colors.labelSecondary)
        Spacer(Modifier.width(Space.md))
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
internal fun CalmLine(
    card: BackgroundCard,
    pending: List<BackgroundCard>,
    navigate: (Destination) -> Unit,
    dismiss: () -> Unit,
) {
    val open = rememberCardOpener(navigate)
    // It floats over the conversation, so it needs the border the cards under it have.
    GroupCard(Modifier.clickable(onClick = dismiss)) {
        RowText(
            card.title,
            displayResultText(card.body).lineSequence().firstOrNull { it.isNotBlank() },
            Modifier.padding(horizontal = Space.lg, vertical = Space.md),
            summaryLines = 2,
        )
        pending.filter { it.id != card.id }.take(2).forEach { item ->
            RowDivider()
            SettingsRow(item.title, divider = false) { open(item) }
        }
        if (pending.isNotEmpty()) {
            RowDivider()
            ActionRow(stringResource(R.string.thread_later), CpIcons.Clock, onClick = dismiss)
        }
    }
}

private const val BAR_ALPHA = 0.9f
private const val MIN_OPACITY = 0.4f
private const val PULSE_MS = 900
