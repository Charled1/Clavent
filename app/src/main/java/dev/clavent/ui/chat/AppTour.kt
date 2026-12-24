package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/**
 * Tasarım 5 · uygulama turu: four tips on the first empty chat, one tap each, "Turu atla" always there. Reopened from
 * Ayarlar › Hakkında. The approval tip shows a sample card that does nothing.
 */
object AppTour {
    enum class Tip { WRITE, DRAWER, APPROVAL, STOP }

    fun next(step: Int): Int? = (step + 1).takeIf { it < Tip.entries.size }

    fun show(
        tourDone: Boolean,
        chatEmpty: Boolean,
    ): Boolean = !tourDone && chatEmpty
}

@Composable
fun TourCard(
    step: Int,
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    val tip = AppTour.Tip.entries[step.coerceIn(0, AppTour.Tip.entries.lastIndex)]
    val (title, body) =
        when (tip) {
            AppTour.Tip.WRITE -> R.string.tour_write_title to R.string.tour_write_body
            AppTour.Tip.DRAWER -> R.string.tour_drawer_title to R.string.tour_drawer_body
            AppTour.Tip.APPROVAL -> R.string.tour_approval_title to R.string.tour_approval_body
            AppTour.Tip.STOP -> R.string.tour_stop_title to R.string.tour_stop_body
        }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs).clip(Radius.lg)
            .background(Cp.colors.bgModule).border(1.dp, Cp.colors.accent, Radius.lg).padding(Space.md)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        if (tip == AppTour.Tip.APPROVAL) SampleApproval()
        Text(
            stringResource(R.string.tour_step, step + 1, AppTour.Tip.entries.size, stringResource(title)),
            style = MaterialTheme.typography.titleSmall,
            color = Cp.colors.labelPrimary,
        )
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onSkip) { Text(stringResource(R.string.tour_skip)) }
            Spacer(Modifier.weight(1f))
            CpButton(stringResource(if (AppTour.next(step) == null) R.string.tour_done else R.string.tour_next), onClick = onNext)
        }
    }
}

/** What an approval looks like; its buttons do nothing (Tasarım 5b, tip 3). */
@Composable
private fun SampleApproval() {
    Column(
        Modifier.fillMaxWidth().padding(bottom = Space.xs).clip(Radius.md).background(Cp.colors.bgBase).padding(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Text(stringResource(R.string.tour_sample_title), style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelPrimary)
        Text(stringResource(R.string.tour_sample_body), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            CpButton(stringResource(R.string.tour_sample_deny), onClick = {}, enabled = false, primary = false)
            CpButton(stringResource(R.string.tour_sample_send), onClick = {}, enabled = false)
        }
    }
}
