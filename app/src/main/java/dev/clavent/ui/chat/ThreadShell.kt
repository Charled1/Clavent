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
import dev.clavent.ui.theme.pageGround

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

private const val MIN_OPACITY = 0.4f
private const val PULSE_MS = 900
