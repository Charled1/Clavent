package dev.clavent.ui.futures

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.clavent.R
import dev.clavent.futures.Cockpit
import dev.clavent.futures.FeedItem
import dev.clavent.futures.Kind
import dev.clavent.futures.Proposal
import dev.clavent.futures.ScanCoin
import dev.clavent.futures.Side
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpSlider
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline

/*
 * Vadeli Kokpit (user pick 2026-11-29, reports/vadeli-kokpit2.html): the screen answers "what is happening to my
 * money", "is anything waiting for me" and "what does the robot see". Display only; approvals keep their gates.
 */

/** A small uppercase section title with an optional trailing note or action. */
@Composable
internal fun CockpitSection(
    title: String,
    trailing: String? = null,
    onTrailing: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title.uppercase(), Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
        trailing?.let {
            if (onTrailing != null) {
                Box(
                    Modifier.heightIn(min = Space.touch).clip(Radius.sm)
                        .clickable(role = Role.Button, onClickLabel = it, onClick = onTrailing)
                        .padding(horizontal = Space.xs),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = Cp.colors.accentText)
                }
            } else {
                Text(it, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
            }
        }
    }
}

@Composable
private fun CockpitCard(
    modifier: Modifier = Modifier,
    border: Color = Cp.colors.border,
    content: @Composable () -> Unit,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xs).clip(Radius.lg).background(Cp.colors.bgLayer2)
            .hairline(Radius.lg, border).padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) { content() }
}

/** Localized fragments of the MiniChart spoken summary; resolved at the call site so its formatter stays pure. */
internal data class MiniChartLabels(
    val levels: String,
    val withTrend: String,
    val trendUp: String,
    val trendDown: String,
    val trendFlat: String,
)

/** "BTCUSDT · candidate · open position" for one radar cell. */
internal fun radarCellDescription(
    symbol: String,
    stageWord: String,
    active: Boolean,
    activeWord: String,
    template: String,
): String {
    val base = String.format(template, symbol, stageWord)
    return if (active) "$base · $activeWord" else base
}

/**
 * A clock that ticks only inside the composable reading it (G1/D7), so a waiting
 * proposal's countdown recomposes its own card instead of the whole screen root.
 */
@Composable
internal fun TickClock(
    clock: () -> Long,
    active: Boolean,
    intervalMs: Long = 1_000L,
): Long {
    val currentClock by rememberUpdatedState(clock)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(initialValue = clock(), active, intervalMs, lifecycle) {
        if (!active) {
            value = currentClock()
            return@produceState
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = currentClock()
                kotlinx.coroutines.delay(intervalMs)
            }
        }
    }
    return now
}

/** The scan, the real (or demo) account and the virtual one, each on its own line: no counter wraps into the next. */
@Composable
internal fun CockpitStatus(
    scanning: Boolean,
    lastScanAt: Long?,
    scanIntervalMin: Int,
    clock: () -> Long,
    status: dev.clavent.futures.FuturesStatus?,
    paused: dev.clavent.futures.ScanPause? = null,
) {
    val c = Cp.colors
    val nextScanMin =
        dev.clavent.futures.Cockpit.nextScanMinutes(
            lastScanAt,
            scanIntervalMin,
            TickClock(clock, active = scanning, intervalMs = 60_000L),
        )
    val parts =
        buildList {
            add(
                when {
                    !scanning -> stringResource(R.string.cockpit_scan_paused)
                    paused == dev.clavent.futures.ScanPause.QUIET_HOURS -> stringResource(R.string.cockpit_scan_wait_quiet)
                    paused == dev.clavent.futures.ScanPause.KEY_REFUSED -> stringResource(R.string.cockpit_scan_wait_key)
                    paused == dev.clavent.futures.ScanPause.IP_UNRESTRICTED -> stringResource(R.string.cockpit_scan_wait_ip)
                    nextScanMin == null -> stringResource(R.string.cockpit_scanning)
                    nextScanMin == 0 -> stringResource(R.string.cockpit_scan_due)
                    else -> pluralStringResource(R.plurals.cockpit_next_scan, nextScanMin, nextScanMin)
                },
            )
            status?.let {
                val trades = it.tradesToday?.toString() ?: "–"
                add(stringResource(if (it.demo) R.string.futures_status_demo else R.string.futures_status_real, trades, it.limit))
                add(stringResource(R.string.futures_status_paper, it.paperOpen))
            }
        }
    Column(Modifier.padding(horizontal = Space.page, vertical = Space.xs)) {
        val dot =
            when {
                !scanning -> c.labelTertiary
                paused != null -> c.warn
                else -> c.success
            }
        parts.forEachIndexed { i, part ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (i == 0) dot else Color.Transparent))
                Text(
                    part,
                    Modifier.padding(start = Space.sm),
                    style = MaterialTheme.typography.labelMedium,
                    color = c.labelSecondary,
                )
            }
        }
    }
}

/** Radar colour for a stage: grey (no data) to the accent (proposed). */
@Composable
private fun stageColors(stage: Int): Pair<Color, Color> {
    val c = Cp.colors
    return when (stage) {
        0 -> c.bgModule to c.labelTertiary
        1 -> c.bgLayer1 to c.labelSecondary
        2 -> c.accentSoft.copy(alpha = 0.45f) to c.labelSecondary
        3 -> c.accentSoft to c.accentText
        else -> c.accent to c.onAccent
    }
}

/**
 * The radar: the last scans as a funnel line, opening into a grid of the scanned coins coloured by how far each got
 * through the filter, with a slider to look at an earlier scan of the day. Closed by default (user 2026-11-29).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RadarCard(
    scans: List<FeedItem.Scan>,
    active: Set<String>,
    onCoin: (ScanCoin) -> Unit,
) {
    val c = Cp.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val withDetails = remember(scans) { scans.filter { it.details.isNotEmpty() }.sortedBy { it.at } }
    if (withDetails.isEmpty()) {
        CockpitSection(stringResource(R.string.cockpit_radar))
        CockpitCard {
            Text(
                stringResource(R.string.cockpit_radar_empty),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        return
    }
    var index by remember(withDetails.size) { mutableStateOf(withDetails.lastIndex) }
    val scan = withDetails[index.coerceIn(0, withDetails.lastIndex)]
    val funnel = remember(scan) { Cockpit.funnel(scan.details) }
    val grid = remember(scan) { Cockpit.grid(scan.details) }
    CockpitSection(
        stringResource(R.string.cockpit_radar_at, clock(scan.at)),
        stringResource(if (open) R.string.cockpit_close else R.string.cockpit_open),
    ) { open = !open }
    CockpitCard(
        Modifier.clickable(
            onClickLabel = stringResource(if (open) R.string.cockpit_close else R.string.cockpit_open),
            onClick = { open = !open },
        ),
    ) {
        Text(
            stringResource(R.string.cockpit_funnel, funnel.total, funnel.trend, funnel.candidates, funnel.proposals),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
        )
        val nearest = grid.filter { Cockpit.stage(it.outcome) >= 3 }.take(3).map { it.symbol.removeSuffix("USDT") }
        if (nearest.isNotEmpty() && !open) {
            Text(
                stringResource(R.string.cockpit_nearest, nearest.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = c.labelSecondary,
            )
        }
        if (open) {
            grid.chunked(GRID_COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    row.forEach { coin ->
                        val (bg, fg) = stageColors(Cockpit.stage(coin.outcome))
                        val stageWords =
                            listOf(
                                stringResource(R.string.cockpit_stage_nodata),
                                stringResource(R.string.cockpit_stage_trend),
                                stringResource(R.string.cockpit_stage_ema),
                                stringResource(R.string.cockpit_stage_candidate),
                                stringResource(R.string.cockpit_stage_proposal),
                            )
                        val stageWord = stageWords[Cockpit.stage(coin.outcome).coerceIn(0, stageWords.lastIndex)]
                        val cellLabel =
                            radarCellDescription(
                                coin.symbol,
                                stageWord,
                                coin.symbol in active,
                                stringResource(R.string.cockpit_coin_active),
                                stringResource(R.string.cockpit_coin_stage),
                            )
                        Box(
                            Modifier.weight(1f).heightIn(min = 32.dp).clip(Radius.sm).background(bg)
                                .combinedClickable(onClickLabel = cellLabel, onLongClick = { onCoin(coin) }, onClick = { onCoin(coin) }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                coin.symbol.removeSuffix("USDT") + if (coin.symbol in active) " •" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = fg,
                                maxLines = 1,
                            )
                        }
                    }
                    repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            Text(stringResource(R.string.cockpit_radar_legend), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
            if (withDetails.size > 1) {
                CpSlider(index, 0..withDetails.lastIndex) { index = it }
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        clock(withDetails.first().at),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.labelTertiary,
                    )
                    val hits = withDetails.count { it.candidates > 0 }
                    Text(
                        pluralStringResource(R.plurals.cockpit_scan_hits, hits, hits),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = c.accentText,
                    )
                    Text(stringResource(R.string.cockpit_now), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                }
            }
        }
    }
}

/** One coin of the radar: why it stopped where it did, its chart, or a question to Clavent. */
@Composable
internal fun CoinDialog(
    coin: ScanCoin,
    onChart: () -> Unit,
    onAsk: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val symbol = coin.symbol.removeSuffix("USDT")
    val askWhy = stringResource(R.string.cockpit_ask_coin_why, symbol)
    val askWatch = stringResource(R.string.cockpit_ask_coin_watch, symbol)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(coin.symbol) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(scanCoinText(context, coin), style = MaterialTheme.typography.bodyMedium)
                coin.ranking?.let { Text(rankText(context, it), style = MaterialTheme.typography.bodySmall) }
                coin.reading?.let { row ->
                    fun number(value: Double?, suffix: String = "") =
                        value?.let { "%.2f".format(it) + suffix } ?: "—"
                    Text(
                        stringResource(
                            R.string.market_snapshot, row.timeframe.name, number(row.interestChange1hPct, "%"),
                            number(row.fundingBps8h), number(row.imbalance10), number(row.cvd20),
                            number(row.global?.btcDominancePct, "%"), number(row.global?.marketCapChange24hPct, "%"),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    row.liquidations15m?.let {
                        Text(
                            stringResource(R.string.market_liquidations, it.observedMs / 1000, number(it.longUsdt), number(it.shortUsdt)),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                TextButton(onClick = { onAsk(askWhy) }) { Text(askWhy) }
                TextButton(onClick = { onAsk(askWatch) }) { Text(askWatch) }
            }
        },
        confirmButton = { TextButton(onClick = onChart) { Text(stringResource(R.string.cockpit_open_chart)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cockpit_dismiss)) } },
    )
}

/** Real events newest first; quiet scans fold into one line. A long press asks Clavent about the event. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TimelineRow(
    event: Cockpit.Event,
    onAsk: (String) -> Unit,
) {
    val c = Cp.colors
    if (event is Cockpit.Event.Quiet) {
        Text(
            pluralStringResource(R.plurals.cockpit_quiet_scans, event.count, event.count),
            Modifier.padding(start = Space.page + 46.dp, top = Space.xxs, bottom = Space.xs).clip(CircleShape)
                .hairline(CircleShape, c.border).padding(horizontal = Space.sm, vertical = Space.xxs),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
        return
    }
    val (dot, text) =
        when (event) {
            is Cockpit.Event.Suggested ->
                c.accent to
                    stringResource(
                        R.string.cockpit_ev_proposal,
                        event.proposal.symbol,
                        sideText(event.proposal.side),
                        statusText(event.proposal),
                    )
            is Cockpit.Event.Opened ->
                (if (event.position.pendingUntil != null) c.warn else c.success) to
                    stringResource(
                        when {
                            event.position.pendingUntil != null -> R.string.cl_entry
                            event.position.kind == Kind.REAL -> R.string.cockpit_ev_opened_real
                            else -> R.string.cockpit_ev_opened_paper
                        },
                        event.position.symbol,
                        sideText(event.position.side),
                        fmtValue(event.position.entry),
                    )
            is Cockpit.Event.Closed -> {
                val pnl = event.position.pnl ?: event.position.realizedPnl
                (if (pnl < 0) c.error else c.success) to stringResource(R.string.cockpit_ev_closed, event.position.symbol, signedCents(pnl))
            }
            is Cockpit.Event.ScanHit ->
                c.warn to pluralStringResource(R.plurals.cockpit_ev_scan_hit, event.scan.candidates, event.scan.candidates)
            is Cockpit.Event.Quiet -> c.labelTertiary to ""
        }
    val ask = stringResource(R.string.cockpit_ask_event, text)
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClickLabel = ask, onLongClick = { onAsk(ask) }, onClick = {})
            .padding(horizontal = Space.page, vertical = Space.xs),
        verticalAlignment = Alignment.Top,
    ) {
        Text(clock(event.at), Modifier.width(42.dp), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
        Box(Modifier.padding(top = 5.dp).size(8.dp).clip(CircleShape).background(dot))
        Text(text, Modifier.padding(start = Space.sm).weight(1f), style = MaterialTheme.typography.bodySmall, color = c.labelPrimary)
    }
}

@Composable
internal fun sideText(side: Side) = stringResource(if (side == Side.LONG) R.string.futures_long else R.string.futures_short)

@Composable
private fun statusText(p: Proposal): String =
    stringResource(
        when (p.status) {
            dev.clavent.futures.ProposalStatus.OPEN -> R.string.cockpit_p_open
            dev.clavent.futures.ProposalStatus.PENDING -> R.string.futures_limit_waiting
            dev.clavent.futures.ProposalStatus.APPROVED -> R.string.cockpit_p_approved
            dev.clavent.futures.ProposalStatus.SKIPPED -> R.string.cockpit_p_skipped
            dev.clavent.futures.ProposalStatus.EXPIRED -> R.string.cockpit_p_expired
            dev.clavent.futures.ProposalStatus.BLOCKED -> R.string.cockpit_p_blocked
            dev.clavent.futures.ProposalStatus.FAILED -> R.string.cockpit_p_failed
        },
    )

internal fun minutesUntilEntryDeadline(
    until: Long,
    now: Long,
): Long = if (until <= now) 0L else 1L + (until - now - 1L) / 60_000L

@Composable
internal fun EntryDeadline(
    until: Long?,
    now: Long,
) {
    val remaining = until?.let { minutesUntilEntryDeadline(it, now) }
    val label =
        when (remaining) {
            null -> stringResource(R.string.review_unknown_deadline)
            0L -> stringResource(R.string.review_sync)
            else -> stringResource(R.string.futures_limit_left, remaining / 60, remaining % 60)
        }
    Text(label, style = MaterialTheme.typography.labelMedium, color = if (remaining == 0L) Cp.colors.warn else Cp.colors.labelSecondary)
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Level(
    label: String,
    value: Double,
) {
    Column(
        Modifier.weight(1f).clip(Radius.sm).background(Cp.colors.bgModule).padding(vertical = Space.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = Cp.colors.labelTertiary)
        Text(fmtValue(value), style = MaterialTheme.typography.labelLarge, color = Cp.colors.labelPrimary)
    }
}

private fun clock(at: Long): String =
    java.time.Instant.ofEpochMilli(at).atZone(dev.clavent.futures.TradingDay.ZONE)
        .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

private const val GRID_COLUMNS = 5
