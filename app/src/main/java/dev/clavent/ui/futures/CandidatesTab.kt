package dev.clavent.ui.futures

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.futures.Cockpit
import dev.clavent.futures.FeedItem
import dev.clavent.futures.ScanCoin
import dev.clavent.ui.theme.Space

/**
 * User 2026-12-06: the Vadeli cockpit is one screen with no scrolling. The scan radar and the candidate history
 * (proposals, hits, quiet scans) live here, on their own tab.
 */
@Composable
internal fun CandidatesTab(
    scans: List<FeedItem.Scan>,
    active: Set<String>,
    events: List<Cockpit.Event>,
    showEmpty: Boolean,
    onCoin: (ScanCoin) -> Unit,
    onAsk: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(bottom = Space.md)) {
        item(key = "radar") { RadarCard(scans, active, onCoin) }
        if (events.isNotEmpty()) {
            item(key = "history-title") { CockpitSection(stringResource(R.string.cockpit_history)) }
            items(events, key = { e -> "ev-${e.javaClass.simpleName}-${e.at}-${eventId(e)}" }) { e -> TimelineRow(e, onAsk) }
        } else if (showEmpty) {
            item(key = "empty") { FeedCaption(stringResource(R.string.futures_feed_empty)) }
        }
    }
}

internal fun eventId(e: Cockpit.Event): String =
    when (e) {
        is Cockpit.Event.Suggested -> e.proposal.id
        is Cockpit.Event.Opened -> e.position.id
        is Cockpit.Event.Closed -> e.position.id
        is Cockpit.Event.ScanHit -> e.scan.id
        is Cockpit.Event.Quiet -> e.count.toString()
    }
