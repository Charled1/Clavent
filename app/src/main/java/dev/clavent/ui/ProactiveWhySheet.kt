package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.ProactiveWhy
import dev.clavent.proactive.WhyFact
import dev.clavent.proactive.WhyLine
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.text.DateFormat
import java.util.Date
import dev.clavent.proactive.R as PR

/** Stitch 34 ("Bu kart neden çıktı"): the card's own facts in a bottom sheet; muting reuses the card's mute action. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProactiveWhySheet(
    card: ProactiveCard,
    onMute: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Cp.colors.bgLayer1,
    ) {
        ProactiveWhyContent(card) {
            onMute()
            onDismiss()
        }
    }
}

/** The sheet body without the sheet chrome, so screenshot tests can show it directly. */
@Composable
internal fun ProactiveWhyContent(
    card: ProactiveCard,
    onMute: () -> Unit,
) {
    val c = Cp.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Text(
            stringResource(PR.string.proactive_why_title),
            style = MaterialTheme.typography.titleLarge,
            color = c.labelPrimary,
        )
        Text(
            card.title,
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelSecondary,
        )
        ProactiveWhy.lines(card).forEach { line -> WhyLineRow(line) }
        val reason = when (card.deliveryReason) {
            "quiet" -> dev.clavent.R.string.field_quiet
            "active" -> dev.clavent.R.string.field_active
            "limit" -> dev.clavent.R.string.field_limit
            "campaign_pause" -> dev.clavent.R.string.campaign_pause_reason
            "recent" -> dev.clavent.R.string.field_recent
            "unavailable" -> dev.clavent.R.string.field_unavailable
            else -> null
        }
        if (reason != null) Text(stringResource(reason), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        CpButton(
            stringResource(PR.string.proactive_mute),
            onMute,
            Modifier.fillMaxWidth(),
            primary = false,
        )
    }
}

@Composable
private fun WhyLineRow(line: WhyLine) {
    val c = Cp.colors
    val (icon, text) = whyLineContent(line)
    Row(
        Modifier.fillMaxWidth().clip(Radius.xl).background(c.bgModule).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        Icon(icon, null, Modifier.size(Space.xl), tint = c.accentText)
        Text(
            text,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
        )
    }
}

@Composable
private fun whyLineContent(line: WhyLine): Pair<ImageVector, String> =
    when (line.fact) {
        WhyFact.LOCAL_DETECTOR -> CpIcons.Search to stringResource(PR.string.proactive_why_local_detector)
        WhyFact.SCHEDULED_TASK -> CpIcons.Clock to stringResource(PR.string.proactive_why_scheduled_task)
        WhyFact.NOTIFIED -> CpIcons.Bell to stringResource(PR.string.proactive_why_notified)
        WhyFact.FEED_ONLY -> CpIcons.List to stringResource(PR.string.proactive_why_feed_only)
        WhyFact.CREATED -> CpIcons.Calendar to createdText(line.createdAtMs)
    }

@Composable
private fun createdText(createdAtMs: Long): String {
    val formatted =
        remember(createdAtMs) {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(createdAtMs))
        }
    return stringResource(PR.string.proactive_why_created, formatted)
}
