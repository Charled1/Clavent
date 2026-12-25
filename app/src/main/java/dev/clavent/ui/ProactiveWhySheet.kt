package dev.clavent.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneyText
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.ui.settings.AskSheet
import dev.clavent.ui.theme.Space
import java.text.DateFormat
import java.util.Date
import dev.clavent.proactive.R as PR

/** "Bu kart neden çıktı?": who found it, how it was told and why it stayed quiet, from the card's own facts. */
@Composable
internal fun ProactiveWhySheet(
    card: ProactiveCard,
    onMute: () -> Unit,
    onDismiss: () -> Unit,
) = AskSheet(stringResource(PR.string.proactive_why_title), onDismiss) {
    ProactiveWhyContent(card) {
        onMute()
        onDismiss()
    }
}

/** The sheet's body without its window, so a test can show it directly. */
@Composable
internal fun ProactiveWhyContent(
    card: ProactiveCard,
    onMute: () -> Unit,
) {
    val said =
        listOfNotNull(
            if (card.source == CardSource.TASK) PR.string.proactive_why_scheduled_task else PR.string.proactive_why_local_detector,
            when (card.route) {
                Route.NOTIFY -> PR.string.proactive_why_notified
                Route.FEED -> PR.string.proactive_why_feed_only
                Route.DROP -> null
            },
            quietReason(card.deliveryReason),
        ).map { stringResource(it) }
    val at = remember(card.createdAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(card.createdAt)) }
    MoneyText(said.joinToString(" "))
    MoneyNote(card.title + "\n" + at)
    MoneyGo(stringResource(PR.string.proactive_mute), Modifier.padding(top = Space.md), onClick = onMute)
}

/** Why it was not also a notification. */
private fun quietReason(reason: String?): Int? =
    when (reason) {
        "quiet" -> R.string.field_quiet
        "active" -> R.string.field_active
        "limit" -> R.string.field_limit
        "campaign_pause" -> R.string.campaign_pause_reason
        "recent" -> R.string.field_recent
        "unavailable" -> R.string.field_unavailable
        else -> null
    }
